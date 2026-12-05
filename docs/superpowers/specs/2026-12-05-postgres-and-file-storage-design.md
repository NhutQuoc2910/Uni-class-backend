# Kế hoạch tổng thể chuyển PostgreSQL và lưu tệp của Uni-Class lên VPS

**Trạng thái** — Đã chốt phạm vi và quy tắc truy cập theo góp ý review. VPS đã được kiểm tra qua SSH.

> [!DECISION]
> Đã chốt **khởi tạo dữ liệu mẫu** trên PostgreSQL 16 và volume tệp mới, đồng thời **phát hành APK và Web Admin mới cùng đợt bật quyền tải tệp riêng tư**. Đích theo thiết kế là VPS Azure `70.153.85.133` đang chạy Spring Boot.
> Bản demo Android dùng HTTPS qua tên miền hiện có của Web Admin. Chọn máy ảo hoặc điện thoại nối USB rồi bấm **Run** trong Android Studio. Proxy chuyển tiếp cả API và WebSocket điểm danh.

## Quyết định đã duyệt

> [!DECISION]
> Áp dụng ba quy tắc dưới đây cho bản demo.

1. **Lớp đã lưu trữ (`ARCHIVED`).** Sinh viên còn trong lớp, giảng viên phụ trách và admin có quyền học vụ tiếp tục đọc tệp theo quyền hiện có của từng vai trò.
2. **Sinh viên đã rời lớp.** Sau khi đồng bộ với máy chủ, lớp biến mất khỏi danh sách lớp và các màn hình liên quan. Kiểm tra tư cách thành viên ở backend để từ chối thao tác từ màn hình cũ hoặc URL đã lưu, gồm cả tải bài nộp của chính mình. Bài nộp đã có vẫn lưu phục vụ giảng viên phụ trách và admin học vụ.
3. **Tệp mồ côi.** Báo cáo tệp không còn tham chiếu và dọn thủ công trong bản đầu.

## Mục tiêu, phạm vi và phương án

Đặt PostgreSQL và lưu tệp nghiệp vụ trên **VPS Azure đang chạy backend và Web Admin**, địa chỉ IPv4 công khai **`70.153.85.133`**. Android hiện gọi Spring Boot ở cổng `8080`. Web Admin dùng HTTPS tại `uniclass.indonesiacentral.cloudapp.azure.com` và proxy `/api/v1` về Spring Boot. Bản triển khai mới phải chạy được khi bỏ cấu hình Supabase. Module thông báo và FCM nằm ngoài đợt này. [API Spring Boot](http://70.153.85.133:8080/v3/api-docs) · [Web Admin](https://uniclass.indonesiacentral.cloudapp.azure.com/academics)

Ngày 06/12/2026, API OpenAPI tại `70.153.85.133:8080` trả HTTP `200` với tên `UniClass Backend API`. DNS của Web Admin trả cùng IPv4, và API HTTPS `/api/v1/home/summary` trả HTTP `401` khi gọi thiếu JWT. Phiên SSH đã xác nhận đây là VM Azure `Uni-class` ở `IndonesiaCentral`.

| Hạng mục | Phương án | Trạng thái | Ưu điểm | Đánh đổi |
| --- | --- | --- | --- | --- |
| Dữ liệu demo | Khởi tạo dữ liệu mẫu | Đã chốt | Dựng mới bằng Flyway rồi tạo tài khoản, lớp, bài và tệp mẫu. | Bản demo dùng tài khoản và dữ liệu mới. |
| Dữ liệu demo | Giữ dữ liệu hiện có | Đã cân nhắc | Dùng lại tài khoản và dữ liệu cũ. | Cần nhập DB, chép tệp và đối chiếu tham chiếu. |
| Client khi bật quyền tải riêng tư | Phát hành APK và Web Admin mới cùng đợt chuyển | Đã chốt | Tệp riêng tư được tải qua client có JWT ngay khi phát hành. | Cài APK mới và cập nhật Web Admin cùng đợt vì bản cũ mở link trực tiếp mà thiếu JWT. |
| Client khi bật quyền tải riêng tư | Tương thích ngược cho APK cũ đã cài | Đã cân nhắc | Người dùng có thêm thời gian cập nhật APK. | Cần thêm luồng truy cập tệp trong giai đoạn chuyển tiếp và kiểm thử riêng. |

## Hiện trạng đã kiểm tra

- Spring Boot truy cập PostgreSQL qua JPA/JDBC, nhận cấu hình qua `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` và đang đặt `ddl-auto: update`. Compose backend hiện có volume upload, còn DB nhận từ cấu hình môi trường. [Cấu hình Spring](../../../src/main/resources/application.yml) · [Docker Compose](../../../docker-compose.yml)
- `POST /api/v1/storage/upload` nhận multipart với `file` và `folder`. Backend hiện chọn Supabase nếu được cấu hình, nếu không thì ghi xuống đĩa và trả URL `/api/v1/storage/files/{folder}/{fileName}`. Route tải hiện được cho phép công khai. [API lưu tệp](../../../src/main/java/vn/edu/uit/edulens/controller/StorageController.java) · [Spring Security](../../../src/main/java/vn/edu/uit/edulens/config/SecurityConfig.java)
- Android dùng thư mục `assignments` cho cả đề bài lẫn bài nộp. Các luồng upload tài liệu, đề bài, bài nộp và avatar đưa URL tuyệt đối vào request lưu bản ghi. `AdminUrlValidator` phân loại đường dẫn tương đối của Storage là nội bộ. [AdminUrlValidator](../../../src/main/java/vn/edu/uit/edulens/service/AdminUrlValidator.java)
- Backend có `DemoDataSeeder` bật theo cấu hình môi trường. Tài liệu mẫu hiện dùng URL ngoài. Tái sử dụng seed cho dữ liệu nghiệp vụ và tải tệp qua API mới để demo đi qua volume VPS. [DemoDataSeeder](../../../src/main/java/vn/edu/uit/edulens/config/DemoDataSeeder.java)

### Kết quả kiểm tra VPS qua SSH

Các số liệu dưới đây được ghi tại thời điểm kiểm tra ngày 06/12/2026.

| Hạng mục | Kết quả quan sát |
| --- | --- |
| VM Azure | `Uni-class`, `Standard_B2als_v2`, khu vực `IndonesiaCentral`, Ubuntu 24.04, 2 vCPU. |
| Bộ nhớ | 3.906 MiB RAM tổng, 2.676 MiB khả dụng, swap 0. Spring Boot đang dùng khoảng 358 MiB với giới hạn 768 MiB. |
| Đĩa | 18 GiB còn trống trên ổ hệ thống 29 GiB. Docker báo khoảng 7,2 GB build cache. |
| Docker và mạng | Docker 29.9.2, Compose 5.6.1. Spring Boot và Nginx Web Admin chạy ở hai dự án Compose và dùng chung mạng `uniclass-edge`. |
| PostgreSQL và tệp | Spring Boot kết nối Supabase qua pooler. Backend không có cấu hình Supabase Storage và đã gắn volume `uni-class-backend_edulens-uploads` ở `/app/uploads`. |
| Proxy và endpoint | HTTPS do Nginx trong container Web Admin phục vụ. Proxy hiện có route `/api/v1` và chưa đặt `client_max_body_size` cho upload. Spring Boot trả OpenAPI HTTP `200` từ VPS. |

Máy hiện tại phù hợp để dựng bản demo với dữ liệu mẫu và ít người dùng. Kết luận dựa trên số liệu SSH khi Spring Boot và Web Admin đang chạy. Sau khi thêm PostgreSQL, đo lại CPU, RAM và đĩa khi chạy các luồng demo, giữ các lượt build Docker tuần tự và kiểm tra lại ngay trước khi phát hành. CPU của dòng Basv2 dùng credit khi chạy vượt mức cơ sở, nên một lượt build kéo dài có thể chạy chậm hơn khi hết credit. Dùng volume DB và tệp mới cho bản demo. Giữ bộ cấu hình và volume hiện tại để có thể quay lui. [Thông số dòng Basv2 của Azure](https://learn.microsoft.com/en-us/azure/virtual-machines/sizes/general-purpose/basv2-series)

## Thiết kế đề xuất

### PostgreSQL trên VPS

Thêm PostgreSQL 16 vào Docker Compose với volume riêng, mạng nội bộ và health check. Dùng bản vá trong dòng 16. Compose không publish cổng `5432` ra VPS. Kiểm kê RAM, swap, dung lượng đĩa và mức dùng khi Docker build cùng backend và Web Admin. Dùng kết quả để đặt giới hạn tài nguyên và số kết nối, đối chiếu pool JDBC với `max_connections`. Xem xét `shared_buffers`, `work_mem` và timeout của role app sau khi đo tải trên VPS. Khi JDBC nối thẳng PostgreSQL, gỡ cấu hình `prepareThreshold: 0` dành cho pooler Supabase và kiểm tra lại qua bộ tích hợp. [Thứ tự khởi động trong Docker Compose](https://docs.docker.com/compose/how-tos/startup-order/) · [pgJDBC server-prepared statements](https://jdbc.postgresql.org/documentation/server-prepare/)

Dùng Flyway để dựng schema từ checkout mới và đặt Hibernate ở chế độ `validate`. Chạy migration riêng bằng role có quyền DDL với `spring.flyway.url`, `spring.flyway.user`, `spring.flyway.password` khi dùng cấu hình Spring. Backend thường chạy bằng role ứng dụng qua `spring.datasource.*`, với Flyway tắt trong tiến trình phục vụ request. Migration cấp quyền DML cho role app trên các bảng nghiệp vụ và quyền sequence khi cần. Role app không có quyền sửa schema hoặc lịch sử Flyway. Cấu hình bí mật lấy từ môi trường. [Khởi tạo database trong Spring Boot 3.3](https://docs.spring.io/spring-boot/3.3/how-to/data-initialization.html)

Đối chiếu entity và các truy vấn nghiệp vụ với schema đang dùng để phát hiện ràng buộc, index, trigger hoặc extension cần giữ. Đồng bộ kiểu `materials.file_url` giữa Flyway và entity theo độ dài mà API cần hỗ trợ, kể cả nội dung của `ANNOUNCEMENT` và `URGENT_ANNOUNCEMENT`. Khóa lưu trữ của metadata có ràng buộc duy nhất. Rà index theo truy vấn quyền tải thực tế, ưu tiên khóa ngoại và khóa tệp đã chuẩn hóa. Nếu tra theo `materials.file_url`, giới hạn index vào các bản ghi tệp để loại nội dung thông báo. [Material](../../../src/main/java/vn/edu/uit/edulens/entity/Material.java) · [Cách Web Admin đọc thông báo](../../../src/main/java/vn/edu/uit/edulens/service/AdminAcademicsService.java)

Khởi tạo DB và volume tệp trống. Sau khi chạy Flyway, cấp tài khoản admin, giảng viên và sinh viên demo. Tận dụng seed nghiệp vụ hiện có, rồi tải ít nhất một tài liệu, một tệp đề bài và một tệp bài nộp qua API lưu tệp mới. Lấy thông tin đăng nhập dùng trên VPS từ cấu hình riêng. Khi khởi động lại hoặc chạy lại bước seed, tránh tạo bản ghi mẫu trùng. Dữ liệu và tệp cũ tiếp tục nằm ở môi trường hiện tại để quay lui nếu cần. [DemoDataSeeder](../../../src/main/java/vn/edu/uit/edulens/config/DemoDataSeeder.java)

### Lưu tệp trong Spring Boot

Dùng nhánh ghi đĩa hiện có làm nền. Giữ route upload, cấu trúc `FileUploadResponse` và URL nội bộ. Backend tạo tên tệp, kiểm tra giới hạn `25MB` mỗi tệp và `30MB` mỗi request, rồi ghi tệp tạm trong cùng filesystem của `/app/uploads` trước khi đổi tên nguyên tử. Khi request lỗi hoặc hết đĩa, dọn tệp tạm và trả lỗi. Khi phục hồi volume, xác minh UID/GID và quyền đọc/ghi của user `edulens` trong container. [Dockerfile](../../../Dockerfile) · [Cấu hình multipart](../../../src/main/resources/application.yml)

Lưu metadata để biết người upload. Khi gắn tệp, kiểm tra cả quyền dùng tệp và quyền thao tác trên bản ghi đích. Lấy người dùng từ Spring Security. Chỉ giảng viên phụ trách mới được đăng tài liệu hoặc tạo bài tập cho lớp, và sinh viên phải thuộc lớp khi nộp hay nộp lại bài. Khi đổi sang avatar do Uni-Class lưu, kiểm tra tệp do chính người dùng upload. Khi tải, tra phạm vi quyền từ bản ghi nghiệp vụ. Tệp chưa gắn chỉ chủ upload được truy cập. [API lớp](../../../src/main/java/vn/edu/uit/edulens/controller/ClassController.java) · [Xử lý nộp bài](../../../src/main/java/vn/edu/uit/edulens/service/AssignmentService.java)

Chuẩn hóa folder về chữ thường và kiểm tra đúng danh sách `materials`, `assignments`, `submissions`, `avatars`. Giữ `materials` làm mặc định khi thiếu tham số. Từ chối folder ngoài danh sách. `avatars` chỉ nhận định dạng ảnh được hỗ trợ và kiểm tra nội dung ảnh trước khi có thể phục vụ công khai. Trả `X-Content-Type-Options: nosniff` khi phục vụ tệp. Với tệp riêng tư, dùng `401` khi thiếu hoặc sai thông tin xác thực, `403` khi thiếu quyền và `404` khi tệp cần tải không tồn tại.

Backend lưu URL tệp nội bộ theo đường dẫn tương đối `/api/v1/storage/files/{folder}/{fileName}` ở cả bốn luồng. Nếu request gửi URL tuyệt đối, chỉ chuẩn hóa khi scheme, host, port và đường dẫn khớp cấu hình tin cậy. Android giữ giá trị `fileUrl` trong phản hồi upload để submit và chỉ resolve khi hiển thị hoặc tải. Bỏ phụ thuộc `storage.supabase.*` khỏi cả `StorageService` và `AdminUrlValidator` trong bản mới. Link ngoài hợp lệ giữ hành vi hiện tại. [AdminUrlValidator](../../../src/main/java/vn/edu/uit/edulens/service/AdminUrlValidator.java)

| Tệp được gắn vào | Quyền tải đề xuất |
| --- | --- |
| Tài liệu lớp và đề bài | Sinh viên đang là thành viên, giảng viên phụ trách lớp và admin có quyền xem học vụ. |
| Bài nộp | Sinh viên đã nộp bài và còn thuộc lớp, giảng viên phụ trách lớp và admin có quyền xem học vụ. |
| Ảnh đại diện | Ảnh đã gắn vào hồ sơ được hiển thị công khai qua route ảnh. |

Giữ quyền đọc theo bảng trên khi lớp đã lưu trữ (`ARCHIVED`). Khi hủy form, nộp lại bài, đổi avatar hoặc xóa bản ghi, tệp không còn liên kết không được phục vụ theo quyền của bản ghi cũ. Bản đầu giữ các tệp mồ côi trên volume, báo cáo tệp không còn tham chiếu và theo dõi dung lượng để nhóm có thể duyệt việc dọn thủ công.

Quyền theo bảng áp dụng cho tệp do Uni-Class lưu. Android dùng OkHttp với JWT để stream tệp riêng tư vào thư mục tải tạm trong cache. Khai báo `FileProvider` và đường dẫn cho riêng thư mục này, cấp quyền đọc tạm cho ứng dụng mở tệp và dọn cache định kỳ theo lần mở app. Kiểm tra hai nút ở `StudentAssignmentDetailFragment` và các điểm mở tệp ở `ClassMaterialsTabFragment`, `LecturerClassDetailFragment`, `LecturerGradingFragment`. Web Admin tải bằng client có xác thực ở `AcademicsPage.tsx` và `AssignmentDetailDrawer.tsx`. Chỉ gửi JWT tới origin API đã cấu hình. Cài APK và cập nhật Web Admin cùng đợt chuyển vì bản cũ mở link trực tiếp mà thiếu JWT. [Android FileProvider](https://developer.android.com/reference/androidx/core/content/FileProvider)

Tận dụng container Nginx đang phục vụ Web Admin, chứng chỉ HTTPS hiện có và proxy `/api/v1` trên mạng Docker. Bổ sung proxy `/ws` cho WebSocket và đặt `client_max_body_size 30m` cho upload trong `Uni-class-admin/nginx/uniclass.conf`. Đo đường upload với tệp hợp lệ gần `25MB`, tệp vượt giới hạn và kết nối chậm trước khi điều chỉnh timeout. [WebSocket qua Nginx](https://nginx.org/en/docs/http/websocket.html) · [Giới hạn request body](https://nginx.org/en/docs/http/ngx_http_core_module.html#client_max_body_size)

> [!RISK]
> - **Môi trường đang phục vụ** — Dùng volume và cấu hình riêng cho bản demo mới. Kiểm tra RAM và dung lượng còn trống trước khi chạy thêm PostgreSQL hoặc build Docker trên cùng VPS.
> - **Seed và tài khoản demo** — Cấp cấu hình riêng trước khi đưa client mới vào sử dụng. Tạo tệp mẫu qua API để xác minh quyền tải và volume mới.
> - **Quyền volume và giới hạn proxy** — Container chạy bằng user `edulens` phải đọc và ghi được trong volume mới. Proxy áp dụng giới hạn request `30m` cho upload.
> - **CI/CD tự chạy khi cập nhật `main`** — Chuẩn bị `.env` trước khi merge và điều phối deploy trong cửa sổ phát hành.

## Các task theo thứ tự

- [x] **1. Kiểm tra VPS và cấu hình hiện hành.** Đã xác minh VM qua SSH, đo RAM và dung lượng, kiểm tra Docker Compose, proxy, nơi chạy PostgreSQL và volume lưu tệp. Dùng kết quả này để chọn cấu hình DB và đặt điều kiện phát hành ở các task sau.
- [ ] **2. Dựng PostgreSQL và schema.** Thêm service Compose, mạng nội bộ, volume, health check và Flyway. Backend khởi động được sau khi migrate DB trống. Chạy lại migration và tạo lại container vẫn dùng được DB đã có.
- [ ] **3. Hoàn thiện lưu tệp tự quản.** Nối volume mới, triển khai quyền gắn và tải theo bản ghi, cập nhật Android, Web Admin và proxy. Kiểm tra được quyền truy cập, URL tương đối và giới hạn upload.
- [ ] **4. Diễn tập dựng bản demo mới.** Từ DB và volume trống, chạy Flyway, tạo dữ liệu mẫu và upload tệp qua API. Xác minh luồng học vụ, quyền tải, khả năng chạy lại và thử phục hồi cả DB lẫn volume từ một bản backup đồng bộ.
- [ ] **5. Phát hành trên VPS hiện tại.** Chuyển Spring Boot sang DB và volume demo mới. Cập nhật Web Admin, cài APK mới và kiểm thử qua địa chỉ triển khai. Bản demo chạy khi đã bỏ cấu hình Supabase, và tạo lại container vẫn còn dữ liệu và tệp.

Task 2 và 3 có thể bắt đầu cùng lúc sau khi chốt cấu hình môi trường thử. Phần metadata và kiểm tra truy cập tệp dùng schema thử của task 2.

## Kiểm tra, chuyển đổi và quay lui

Luồng diễn tập và phát hành chính thức

```review-flow
1. Dựng môi trường demo | Gắn các volume mới, kiểm tra UID/GID edulens và chạy Flyway trên DB trống
2. Khởi động backend | Dùng role ứng dụng để chạy Spring Boot với Hibernate validate
3. Tạo dữ liệu mẫu | Cấp tài khoản demo, khởi tạo lớp và upload tệp mẫu qua API vào volume mới
4. Cập nhật client | Triển khai Web Admin mới và cài APK mới trong cùng đợt phát hành
5. Nghiệm thu | Kiểm tra API, quyền tải tệp, avatar, Android và Web Admin trước khi mở cho người dùng demo
```

- Chạy Maven unit test và các `*PostgresIT` trên DB thử riêng khởi tạo qua Flyway và Hibernate `validate`. Chạy Gradle unit test và build APK, cùng test và build Web Admin khi sửa các repo client. Mở lớp bằng tài khoản sinh viên, xóa tư cách thành viên rồi làm mới để xác nhận lớp biến mất, màn chi tiết đang mở xử lý lỗi quyền và các URL tệp đã lưu bị từ chối. Kiểm tra thêm quyền đọc lớp đã lưu trữ, avatar công khai, file giả ảnh và phiên đăng nhập hết hạn.
- Kiểm tra nội dung `ANNOUNCEMENT` và `URGENT_ANNOUNCEMENT` được hiển thị như văn bản khi lưu ở `materials.file_url`, kể cả nội dung giống URL. Kiểm tra `graded-by-lecturer` vẫn biểu thị chấm trực tiếp ở `submissions.file_url`. Kiểm tra riêng URL tệp trong tài liệu, đề bài, bài nộp và avatar.
- Chuẩn bị `.env` và kiểm tra Compose trên VPS trước khi merge thay đổi ảnh hưởng deploy. Workflow chạy deploy khi cập nhật `main`, nên điều phối deploy tự động trong cửa sổ phát hành. Giữ cấu hình, phiên bản ứng dụng và volume hiện tại để có thể quay lui. [Workflow CI/CD](../../../.github/workflows/ci-cd.yml)

> [!RISK]
> **Ranh giới quay lui** — Nếu kiểm tra thất bại trước khi mở bản demo, khôi phục backend và Web Admin về bản và cấu hình cũ. Nếu đã mở ghi trên DB demo, sao lưu riêng DB và volume mới trước khi quay lui, rồi xác định dữ liệu phát sinh cần giữ. Giữ DB, bucket và volume cũ qua đợt nghiệm thu.
