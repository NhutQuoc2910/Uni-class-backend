# Implementation plan PostgreSQL và lưu tệp Uni-Class trên VPS

> **Khi thực thi** — Dùng `superpowers:executing-plans` khi làm trực tiếp hoặc `superpowers:subagent-driven-development` khi đã chọn cách chia task. Duyệt plan trước khi sửa mã và triển khai.

**Mục tiêu** — Chạy bản demo Uni-Class với dữ liệu mẫu trên PostgreSQL và volume do nhóm quản lý ở VM Azure `Uni-class`.

**Kiến trúc** — Spring Boot quản lý nghiệp vụ và tệp. Docker Compose chạy PostgreSQL riêng trong mạng nội bộ và dùng Flyway trước khi boot ứng dụng. Android và Web Admin dùng cùng API, gửi JWT để lấy tệp riêng tư.

**Công nghệ** — Java 17, Spring Boot 3.3.4, PostgreSQL 16, Flyway 10.10.0 theo BOM, Docker Compose, Nginx, Android Java/XML/Retrofit/OkHttp và React/Vite.

**Đặc tả** — [Thiết kế đã duyệt](../specs/2026-12-05-postgres-and-file-storage-design.md).

## Điều kiện chung

- Đích là VM Azure `Uni-class` (`70.153.85.133`). Tạo DB và volume tệp mới cho dữ liệu mẫu. Giữ bản hiện hành để quay lui. Phát hành APK và Web Admin cùng đợt bật quyền tải riêng tư.
- Bản demo Android dùng hostname HTTPS hiện tại để bảo vệ JWT. Kiểm tra cả `/api/v1` và STOMP `/ws` qua hostname đó, giữ endpoint công khai hiện tại trong thời gian chuyển đổi. Nghiệm thu khi bấm **Run** từ Android Studio trên máy ảo và điện thoại USB. Module thông báo và FCM nằm ngoài đợt này.
- Lớp `ARCHIVED` vẫn đọc được theo quyền từng vai trò. Khi mất tư cách thành viên, sinh viên không còn thấy lớp sau lần đồng bộ, không dùng màn đang mở hoặc link cũ để tải tệp, kể cả bài nộp cũ của mình. Giảng viên phụ trách và admin học vụ vẫn có thể đọc bài đã nộp.
- Giữ hợp đồng upload multipart `file` + `folder`, JSON `FileUploadResponse` và `GET /api/v1/storage/files/{folder}/{fileName}`. Giới hạn `25MB` mỗi tệp và `30MB` mỗi request. Đường dẫn file do hệ thống quản lý lưu tương đối. Mật khẩu và khóa lấy từ cấu hình riêng.
- Đường dẫn ghi `backend`, `android`, `admin` trong từng task tương ứng với repo `Uni-class-backend`, `Uni-class-android`, `Uni-class-admin`. Trước khi sửa, chạy `git status --short --branch` tại ba repo, giữ thay đổi đang có trong Android và chốt cách tạo nhánh/worktree. Giữ các nhánh triển khai ngoài `main` tới khi sẵn sàng phối hợp CI/CD.

## Điểm kiểm tra khi review

1. **Quyền đã bị thu hồi.** Link lớp, đề bài và bài nộp từng dùng được phải bị từ chối với cùng tài khoản sau khi xóa thành viên. Cache Android cũng phải được cập nhật. Task 2 và 5.
2. **Tệp upload chưa hoàn tất.** Lỗi đĩa hoặc lỗi lưu metadata trả lỗi, dọn phần ghi dở và không trả URL dùng được. Task 3.
3. **Tệp thuộc sai người hoặc sai loại.** Sinh viên không thể gắn tệp của người khác, một tệp lớp không thể chuyển sang avatar công khai, và nội dung thông báo giống URL vẫn là văn bản. Task 3 và 4.
4. **Môi trường chạy lại.** Tạo lại container giữ hàng dữ liệu và tệp. Role runtime bị từ chối DDL. Restore DB và volume vào môi trường thử vẫn mở được tệp qua quyền nghiệp vụ. Task 1 và 7.
5. **Đường dẫn qua proxy.** APK xác thực qua HTTPS, STOMP còn hoạt động, tệp gần 25 MB qua được Nginx, link ngoài mở bình thường mà không kèm JWT. Task 5 và 6.

## Trình tự thực hiện

```review-flow
1. PostgreSQL | Dựng DB thử và xác minh Flyway, role và volume
2. Quyền thành viên | Khóa truy cập lớp và bài tập khi mất tư cách thành viên
3. Lưu tệp | Hoàn thiện ghi đĩa, metadata và phân quyền gắn/tải
4. Cập nhật client | Android và Web Admin tải tệp có xác thực, qua HTTPS
5. Phát hành | Tạo dữ liệu mẫu, diễn tập phục hồi, triển khai cùng đợt
```

### Task 1 — Dựng PostgreSQL và Flyway

**Files** — Backend `docker-compose.yml`, `compose.self-hosted.yml` (mới), `docker/postgres/10-roles.sh` (mới), `src/main/resources/db/migration/V1__uniclass_schema.sql` (mới), `src/main/resources/application-self-hosted.yml` (mới), `src/main/java/vn/edu/uit/edulens/entity/Material.java`, `src/test/java/vn/edu/uit/edulens/service/*PostgresIT.java` và `docs/deploy/self-hosted-demo.md` (mới).

**Interfaces** — Overlay Compose cung cấp `postgres` và job `migrate` dùng `redgate/flyway:10.10.0`. Service `edulens-backend` nhận `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. Job dùng `DB_MIGRATION_USERNAME` và `DB_MIGRATION_PASSWORD`. Profile `self-hosted` chạy Hibernate `validate` và ngắt cấu hình pooler. Role runtime có quyền DML trên bảng nghiệp vụ. Role migration sở hữu schema và lịch sử Flyway. Kiểm thử local và VPS dùng cùng migration.

- [ ] Thêm test tích hợp `SchemaBootstrapPostgresIT` dùng DB thử tách biệt. Xác minh bảng nghiệp vụ được tạo, ORM `validate` chạy, dữ liệu mẫu thông báo dài hơn 255 ký tự lưu được, và tài khoản app thực hiện được DML nhưng bị từ chối khi tạo bảng.
- [ ] Chạy `./mvnw -B -Dtest=SchemaBootstrapPostgresIT test` với DB thử trống. Xác nhận lỗi vì DB chưa có schema tương ứng.
- [ ] Dựng Compose overlay dùng `postgres:16-bookworm` và volume DB mới, mạng nội bộ, `pg_isready`, role bootstrap và job `migrate`. Khởi điểm trên VPS đặt `mem_limit: 512m` cho PostgreSQL, `shared_buffers=128MB`, `max_connections=25` và pool JDBC tối đa 8. Chỉ bind cổng DB loopback trong môi trường test khi chạy các test JDBC từ host.
- [ ] Viết V1 từ entity và các ràng buộc nghiệp vụ cần giữ. Đồng bộ `Material.fileUrl` với PostgreSQL `TEXT`. Cấp quyền riêng trên bảng nghiệp vụ và giữ `flyway_schema_history` ngoài quyền DML của app. Kiểm tra cả khóa ngoại tự tham chiếu của `schedule_exceptions`.
- [ ] Hướng dẫn chạy `docker compose -f docker-compose.yml -f compose.self-hosted.yml config --quiet`, `up -d postgres`, rồi `run --rm migrate` với cùng hai tệp Compose. Ghi rõ biến môi trường và cách chỉ định `.env` riêng bằng `--env-file` cùng `UNICLASS_ENV_FILE`. Chạy migrate hai lần và xác minh lần hai báo schema đã cập nhật.
- [ ] Đổi các `*PostgresIT` hiện có sang schema dựng bằng Flyway và Hibernate `validate`. Dùng kết nối local theo guard `ADMIN_TEST_DB_URL`, `ADMIN_TEST_DB_USERNAME`, `ADMIN_TEST_DB_PASSWORD` của repo. Chạy `./mvnw -B '-Dtest=*PostgresIT' test`, xác nhận tất cả pass và DB còn dữ liệu kiểm thử sau khi tạo lại container.

### Task 2 — Thu hồi quyền khi sinh viên rời lớp

**Files** — Backend `service/ClassAccessService.java` (mới) và các file `service/{ClassService,AssignmentService,ScheduleService}.java`, `controller/{ClassController,AssignmentController}.java` dưới `src/main/java/vn/edu/uit/edulens`. Test hiện có `ClassServiceTest`, `AssignmentAndAttendanceServiceTest`, `AuthContractAndRbacSecurityTest`.

**Interfaces** — `ClassAccessService.requireClassRead(CourseClass course, UUID userId, Role role)` kiểm tra giảng viên phụ trách hoặc thành viên hiện tại. `requireCurrentStudent(UUID classId, UUID studentId)` dùng `ClassMemberRepository.existsByCourseClassIdAndStudentId`. Luồng admin đọc bằng API admin hiện có. Các route và DTO public giữ nguyên.

- [ ] Viết ca `removedStudentCannotReadClassOrItsAssignment` và `archivedClassCanStillBeReadByCurrentMember`. Tạo thành viên và bài nộp, kiểm tra quyền đọc, xóa thành viên rồi kiểm tra `GET /classes`, `GET /classes/{id}`, `GET /classes/{id}/grades`, `GET /assignments/{id}` và `POST /assignments/{id}/submit`. Danh sách bỏ lớp, các route đã mất quyền trả `403`, bản ghi bài nộp vẫn tồn tại.
- [ ] Chạy `./mvnw -B -Dtest=ClassServiceTest,AssignmentAndAttendanceServiceTest,AuthContractAndRbacSecurityTest test`. Xác nhận ca mới fail do các đường truy cập thiếu kiểm tra thành viên.
- [ ] Áp dụng cùng kiểm tra trước khi tạo DTO ở chi tiết lớp, điểm, chi tiết bài và nộp bài. Giữ kiểm tra theo lớp đã có ở lịch và ngoại lệ lịch. Với nộp bài, chủ thể phải là sinh viên, còn là thành viên, và lớp phải cho phép ghi. Luồng giảng viên đăng tài liệu, tạo bài và xem bài nộp kiểm tra lớp do mình phụ trách. Quyền đọc vẫn chấp nhận `ARCHIVED`.
- [ ] Chạy lại ba test class và kiểm tra giảng viên lớp khác bị từ chối, giảng viên đúng lớp đọc được bài nộp cũ. Kiểm tra API lớp và Retrofit có nguyên method, route và shape.

### Task 3 — Lưu tệp trên volume và tạo metadata

**Files** — Backend `service/StorageService.java`, `controller/StorageController.java`, `exception/ErrorCode.java`, `entity/StoredFile.java` (mới), `repository/StoredFileRepository.java` (mới), `src/main/resources/db/migration/V2__stored_files.sql` (mới), `application.yml`, `docker-compose.yml` và `compose.self-hosted.yml`. Test `StorageServiceTest`, `StorageControllerTest`.

**Interfaces** — Giữ `StorageService.uploadFile(MultipartFile file, String folder, UUID uploaderId)` và `FileUploadResponse`. `StoredFile` có khóa lưu trữ duy nhất `folder/fileName`, `uploadedBy`, loại nội dung, kích thước, thời điểm tạo và dấu lần đầu đã gắn bản ghi. URL trả về là `/api/v1/storage/files/{folder}/{fileName}`. Overlay gắn volume demo mới tại `/app/uploads`, tách khỏi volume cũ.

- [ ] Viết test `uploadReturnsRelativeUrlAndPersistsOwner`, `rejectsNonImageAvatarAndUnknownFolder` và `failedUploadLeavesNoReadableFile`. Cover folder thiếu, chữ hoa, folder ngoài danh sách, tệp rỗng, tệp vượt giới hạn và PDF đổi đuôi ảnh. Mô phỏng lỗi metadata và xác nhận không còn tệp hoàn tất có thể đọc.
- [ ] Chạy `./mvnw -B -Dtest=StorageServiceTest,StorageControllerTest test` và xác nhận test mới fail theo hành vi hiện hành.
- [ ] Chuyển `StorageService` sang ghi cục bộ. Chuẩn hóa folder với `Locale.ROOT` và allowlist `materials`, `assignments`, `submissions`, `avatars`. Kiểm tra định dạng ảnh theo nội dung ở `avatars`. Tạo tệp tạm trong volume, chuyển tên nguyên tử, lưu metadata và dọn khi transaction thất bại. Giữ đường dẫn an toàn trong volume, bỏ nhánh Supabase và bổ sung lỗi HTTP `404` cho file thiếu.
- [ ] Dùng profile demo với volume mới. Bảo đảm user `edulens` ghi được và đẩy lỗi đĩa về client theo hợp đồng. Chạy lại test đích, rồi chạy `*PostgresIT` để xác nhận V2 hoạt động trên DB đã qua V1.

### Task 4 — Gắn và tải tệp theo bản ghi nghiệp vụ

**Files** — Backend `service/FileAccessService.java` (mới), `config/SecurityConfig.java`, `controller/StorageController.java`, `service/{ClassService,AssignmentService,UserService,AdminUrlValidator}.java`, `repository/{MaterialRepository,AssignmentRepository,SubmissionRepository,UserRepository,StoredFileRepository}.java`. Test `StorageControllerTest`, `AdminUrlValidatorTest`, `StorageAccessPostgresIT` (mới).

**Interfaces** — `FileAccessService.attachManagedFile(String fileUrl, UUID actorId, Set<String> allowedFolders)` trả đường dẫn canonical sau khi xác minh chủ upload và loại tệp. `requireDownload(String folder, String fileName, CustomUserDetails actor)` phân quyền trước khi đọc disk. Service nghiệp vụ kiểm tra quyền trên lớp/bài nộp/hồ sơ và gọi `attachManagedFile` trong cùng giao dịch lưu bản ghi. Tra URL chính xác từ các cột nghiệp vụ. Bài nộp chấp nhận cả folder `assignments` và `submissions` theo luồng client.

- [ ] Thêm `cannotAttachFileOwnedByAnotherUser`, `cannotReadAnotherStudentsSubmission`, `revokesPreviouslyReadableSubmissionOnRemoval`, `onlyLinkedAvatarIsPublic` và `announcementTextIsNotParsedAsFileUrl`. Xác minh `401` khi thiếu token cho tài liệu, `403` khi sai quyền, `404` khi tệp thiếu, và header `X-Content-Type-Options: nosniff` khi phục vụ file.
- [ ] Chạy `./mvnw -B -Dtest=StorageControllerTest,AdminUrlValidatorTest,StorageAccessPostgresIT test` trên DB thử. Xác nhận ca mới fail vì chưa kiểm tra đầy đủ quyền theo bản ghi.
- [ ] Chuẩn hóa URL tuyệt đối về đường dẫn tương đối khi khớp origin tin cậy và đúng mẫu route. Chỉ áp dụng cho trường chứa tệp, giữ nguyên nội dung thông báo, giá trị `graded-by-lecturer`, URL ngoài hợp lệ và trường rỗng được phép. Bỏ cấu hình Supabase còn lại trong `AdminUrlValidator`.
- [ ] Khi gắn tệp, khóa metadata đang cập nhật, kiểm tra chủ upload, mục đích sử dụng và tham chiếu đã có. Nếu bản ghi giữ nguyên URL thì giữ liên kết cũ. Chủ upload được đọc tệp mới chưa từng gắn. Tệp từng được gắn rồi mất liên kết được đưa vào báo cáo mồ côi và dừng phục vụ. Khi cần index lookup theo `materials.file_url`, giới hạn predicate vào đường dẫn tệp nội bộ và dùng cùng predicate trong truy vấn.
- [ ] Kiểm tra quyền theo bảng trong spec cho mọi GET. Trả tệp riêng tư với `Cache-Control: private, no-store`. Chạy lại các test đích và kiểm tra lớp `ARCHIVED`, link cũ sau khi rời lớp, người học đúng/sai lớp và admin trên PostgreSQL thử.

### Task 5 — Android tải có JWT và cập nhật danh sách lớp

**Files** — Android `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/storage_file_paths.xml` (mới), `app/src/main/res/values/strings.xml`, `app/src/main/java/com/ppquang06/uniclassapp/data/repository/ClassRepository.java`, `data/local/dao/ClassDao.java`, `data/api/ApiClient.java`, `utils/StoredFileDownloader.java` (mới) và các màn nhắc dưới đây cùng gốc Java. Test `ClassDetailFlowTest`, `AssignmentDetailFlowTest`, `UriFileMultipartHelperTest` và `StoredFileDownloaderTest` (mới).

**Interfaces** — `StoredFileDownloader.fetch(Context context, String fileUrl)` tải tệp nội bộ vào cache và trả URI `content://` qua `FileProvider`. Chạy ngoài UI thread. Link ngoài vẫn mở theo hành vi hiện có. Gradle dùng mặc định `https://uniclass.indonesiacentral.cloudapp.azure.com/api/v1/` cho bản demo chạy từ Android Studio. Có thể ghi đè địa chỉ bằng Gradle property `UNICLASS_API_BASE_URL` khi kiểm thử ở môi trường khác.

- [ ] Viết `forbiddenClassClearsCachedDetails`, `missingMembershipDropsClassOnRefresh` và `externalUrlNeverUsesAuthenticatedDownloader`. Test response danh sách thành công nhưng lớp đã biến mất, detail trả `403` sau khi có cache, và đường dẫn ngoài origin không đi qua client có JWT.
- [ ] Chạy `./gradlew :app:testDebugUnitTest` từ repo Android và xác nhận test mới fail theo hành vi cache hoặc tải hiện có.
- [ ] Khi đồng bộ danh sách thành công, loại lớp và bài tập cache đã mất quyền. Khi chi tiết trả `403` hoặc `404`, xóa cache của lớp và phát UI state lỗi không mang dữ liệu cũ. `StudentClassDetailFragment` hiển thị thông báo tiếng Việt và đưa người dùng về danh sách. Giữ fallback khi mất kết nối cho dữ liệu chưa bị server từ chối.
- [ ] Dùng client có JWT chỉ cho route tệp nội bộ cùng origin. Tắt redirect trong luồng tải riêng tư, bỏ logging body và stream sang thư mục con trong cache. Cấp URI qua `FileProvider` với quyền đọc tạm. Dọn tệp tạm khi lỗi và cache cũ khi mở lại app.
- [ ] Dùng luồng tải ở `ClassMaterialsTabFragment`, `StudentAssignmentDetailFragment` (đề và bài nộp), `LecturerClassDetailFragment`, `LecturerGradingFragment`. Giữ URL tương đối khi ghi tệp từ `UploadMaterialBottomSheetDialogFragment`, `LecturerCreateAssignmentFragment`, `StudentAssignmentDetailFragment`, `StudentProfileFragment` và `LecturerProfileFragment`, resolve riêng lúc hiển thị.
- [ ] Chạy `./gradlew :app:testDebugUnitTest :app:assembleDebug`. Trong môi trường thử, cài app bằng Android Studio và dùng tài khoản đang mở lớp, xóa thành viên rồi đồng bộ. Xác nhận lớp biến mất, các nút thao tác cũ không mở được nội dung và tài khoản còn thuộc lớp tải tệp bình thường.

### Task 6 — Web Admin và proxy triển khai

**Files** — Admin `src/services/api.ts` hoặc `src/services/storage.ts` (mới cho tải blob), `src/pages/AcademicsPage.tsx`, `src/components/academics/AssignmentDetailDrawer.tsx`, các test liên quan và `nginx/uniclass.conf`.

**Interfaces** — `downloadAcademicFile(path: string, fallbackName: string): Promise<void>` dùng Axios có JWT cho URL nội bộ, trả `Blob` để tải trên trình duyệt. Link ngoài mở trực tiếp. Nginx phục vụ `/api/v1` và proxy nâng cấp WebSocket cho `/ws` tới `edulens-backend:8080` trên `uniclass-edge`.

- [ ] Viết test tài liệu lớp, đề và bài nộp gọi client tải blob cho URL nội bộ, link ngoài không đi qua Axios có JWT, lỗi `401`/`403`/`404` có trạng thái trên màn hình.
- [ ] Chạy `npm test -- --run` và xác nhận các ca mới fail vì đang mở URL trực tiếp.
- [ ] Chuyển ba điểm mở tệp nội bộ sang helper. Kiểm tra origin/path trước khi gửi JWT, dùng object URL tồn tại đủ lâu để tải rồi thu hồi. Giữ thao tác mở liên kết ngoài hiện có.
- [ ] Khai báo `client_max_body_size 30m` ở proxy `/api/v1`. Proxy `/ws` qua HTTP/1.1 với header nâng cấp kết nối. Chạy `npm test -- --run`, `npm run build` và `nginx -t` trên cấu hình demo. Qua HTTPS, thử upload tệp gần 25 MB, tệp vượt giới hạn và xác minh STOMP kết nối `/ws` với APK cấu hình hostname demo.

### Task 7 — Dữ liệu mẫu, diễn tập và phát hành

**Files** — Backend `config/{DataInitializer,DemoDataSeeder}.java` dưới `src/main/java/vn/edu/uit/edulens`, `docs/deploy/self-hosted-demo.md` và hướng dẫn build APK/cấu hình Web Admin trong README repo tương ứng. Test backend `DemoSeedPostgresIT` (mới).

**Interfaces** — Giữ biến bật seed `SEED_DEMO_DATA`. Tên biến riêng cho mật khẩu admin và user demo là `DEMO_ADMIN_PASSWORD` và `DEMO_ACCOUNT_PASSWORD`. Dùng lệnh deploy hiện tại cùng overlay cho bản tự quản. Tạo mẫu file qua route upload rồi gắn vào bản ghi qua API bình thường.

- [ ] Viết test chạy seed hai lần, xác nhận một bộ tài khoản/lớp, mật khẩu lấy từ cấu hình demo và quyền tải hoạt động khi dữ liệu trên cùng schema mới. Chạy `./mvnw -B -Dtest=DemoSeedPostgresIT test` để xác nhận hành vi cũ không đáp ứng đủ tiêu chí.
- [ ] Điều chỉnh seed và tài khoản môi trường demo. Chạy lại test đích. Ghi kịch bản tạo tài liệu, đề bài, bài nộp và avatar qua API, hai sinh viên thuộc cùng lớp, một sinh viên khác lớp, một lớp lưu trữ, một lần xóa thành viên và một thông báo thuần text.
- [ ] Dựng DB và volume demo cục bộ, tạo dữ liệu mẫu rồi chạy `./mvnw -B test`, `./mvnw -B '-Dtest=*PostgresIT' test`, Android `./gradlew :app:testDebugUnitTest :app:assembleDebug` và Web Admin `npm test -- --run` + `npm run build`. Ghi kết quả từng repo.
- [ ] Sao lưu một cặp PostgreSQL và volume cùng mốc lúc tạm dừng ghi. Dùng `pg_dump` định dạng custom cho DB mới và lưu bản sao volume với quyền truy cập giới hạn. Khôi phục vào DB và volume thử, đối chiếu số bản ghi và hash một tệp mẫu. Kiểm tra tệp đã xóa tham chiếu có mặt trong báo cáo mồ côi và chỉ dọn sau khi xác minh lại tham chiếu.
- [ ] Trước cửa sổ phát hành, lưu commit, Compose, cấu hình môi trường và tên volume của backend/Web Admin hiện tại. Chuẩn bị cấu hình riêng cho PostgreSQL và volume demo. Điều phối hai workflow tự deploy khi merge `main` để chúng không thay phiên bản trong lúc kiểm tra. Kiểm tra RAM/đĩa, build các image tuần tự và chạy từng bước theo sơ đồ.
- [ ] Trên VPS, dựng PostgreSQL và job migration riêng trước khi chuyển Spring Boot sang DB demo. Chạy seed và upload tệp mẫu. Cập nhật Web Admin và cài bản Android mới trong cùng đợt. Từ Android Studio, bấm **Run** trên máy ảo và điện thoại nối USB, xác nhận app dùng địa chỉ HTTPS mặc định. Kiểm tra OpenAPI qua backend, login, STOMP, tải tài liệu và bài nộp, avatar, trường hợp rời lớp và một lần tạo lại container giữ dữ liệu. Đo RAM/đĩa và ghi kết quả trên thiết bị thật.
- [ ] Nếu kiểm tra thất bại trước khi đưa demo vào dùng, khôi phục phiên bản backend/Web Admin và cấu hình cũ, gắn lại volume cũ, rồi xác minh API và luồng đăng nhập. Nếu DB demo đã có ghi, sao lưu riêng DB và volume demo trước khi quay lui và đối chiếu dữ liệu phát sinh cần giữ. Giữ các môi trường cũ qua nghiệm thu.

## Kết quả triển khai ngày 06/12/2026

- [x] Dựng PostgreSQL 16.16 trên VPS Azure hiện tại, chạy Flyway tới V2 và khởi tạo dữ liệu mẫu. Spring Boot chạy Java 17 với role ứng dụng. PostgreSQL dùng mạng Docker nội bộ.
- [x] Phát hành backend và Web Admin sau khi bản ứng viên vượt qua kiểm tra tại VPS. Qua HTTPS công khai đã kiểm tra đăng nhập, tải đúng byte, avatar, lớp lưu trữ và quyền bị thu hồi. STOMP trả `CONNECTED` trên `/ws`.
- [x] Upload qua Nginx thành công ở 24,5 MiB. Spring Boot từ chối tệp 26 MiB với HTTP 400, Nginx từ chối request 31 MiB với HTTP 413.
- [x] Xác minh 190 ca backend và PostgreSQL, 247 ca Android, 69 ca Web Admin. Cả APK debug và bản build Web Admin đã được tạo.
- [x] Sao lưu cặp database và volume trước khi chuyển tải tại `~/uniclass-releases/self-hosted-dded395/backup-pre-cutover.1syOdr`. Diễn tập khôi phục vào môi trường tách biệt, đọc lại tệp qua API và khớp SHA-256. Báo cáo mồ côi trên VPS có cả tệp đã mất liên kết và tệp chưa từng gắn.
- [x] Lưu image, Compose và cấu hình cũ cùng script quay lui. Kiểm tra cấu hình Compose quay lui và giữ cả hai bộ volume.
- [x] Cài APK debug trên máy ảo Android 7.0, đăng nhập qua HTTPS và đọc đúng byte tài liệu. Mở lại tệp sau khi sinh viên bị xóa khỏi lớp thì ứng dụng quay về danh sách đã bỏ lớp đó. APK bổ sung CA công khai ISRG Root X1 cho hostname demo trên Android 7 để xác minh chuỗi chứng chỉ. [Tương thích chứng chỉ Let’s Encrypt](https://letsencrypt.org/docs/certificate-compatibility/)
- [ ] Bấm **Run** từ Android Studio trên điện thoại nối USB và xác minh đăng nhập, danh sách lớp và tải tài liệu. Trong phiên triển khai chưa có thiết bị USB được kết nối.

> [!RISK]
> Các nhánh triển khai vẫn ở worktree cục bộ. Lượt tự deploy từ `main` cũ có thể thay phiên bản trên VPS cho tới khi các thay đổi CI/CD được đưa vào `main`.

## Điều kiện để bắt đầu thực hiện

> [!DECISION]
> Đã chốt PostgreSQL 16 cho DB demo và HTTPS cho Android khi chạy từ Android Studio. Task 1 dùng bản vá trong dòng PostgreSQL 16. Task 5–6 tận dụng Nginx và chứng chỉ trên VPS để cấu hình API, upload và WebSocket. Kế hoạch dùng Java 17 để giữ cùng cấu hình build và runtime với bản đang chạy. [Vòng đời hỗ trợ PostgreSQL](https://www.postgresql.org/support/versioning/)

Ghi góp ý tại task liên quan rồi chọn **Sao chép** hoặc **Tải Markdown**. Sau khi duyệt, dùng chính bản Markdown để triển khai và đánh dấu bước đã hoàn thành sau khi có kết quả kiểm tra.
