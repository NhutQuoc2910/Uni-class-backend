# Kế hoạch triển khai xóa dữ liệu trên Web Admin

> Thực thi từng nhiệm vụ theo skill `superpowers:executing-plans`. Mỗi nhóm thay đổi hành vi có một vòng kiểm thử thất bại trước khi sửa và chạy lại sau khi sửa.

**Mục tiêu** Cho admin xóa các tài nguyên đã chốt. Khi xóa giảng viên, giữ lớp và toàn bộ dữ liệu của lớp ở trạng thái **Chưa phân công**.

**Kiến trúc** PostgreSQL xóa dây chuyền các bản ghi phụ thuộc thuộc cùng một tài nguyên. Dịch vụ Spring xử lý phân công, quyền truy cập và thông báo trong giao dịch xóa. React dùng hộp xác nhận và cơ chế làm mới dữ liệu hiện có.

**Công nghệ** JDK 21, Spring Boot, PostgreSQL 16, Flyway, React, TypeScript, TanStack Query và Vitest.

**Căn cứ** [Đặc tả xóa dữ liệu Web Admin](../specs/2026-12-14-web-admin-delete-design.md)

---

> [!DECISION]
> Bắt đầu bằng hợp đồng lớp chưa phân công, rồi triển khai API xóa và cuối cùng nối các thao tác Web Admin. Dùng chỉ dấu gốc trong nhật ký và thông báo để xóa đúng phạm vi.

| Nhóm | Kết quả có thể kiểm tra |
|---|---|
| Dữ liệu và lớp chưa phân công | Cho phép `lecturer_id = NULL`, giữ lớp trong các truy vấn và cho phân công lại. |
| Xóa lớp, học kỳ và nội dung học vụ | API xóa cả khi có thành viên, bài nộp hoặc phiên điểm danh đang mở. |
| Xóa tài khoản | Tài khoản bị xóa và token mất quyền. Lớp của giảng viên còn nguyên. |
| Web Admin | Hộp xác nhận đúng phạm vi, dữ liệu trên màn hình cập nhật và trạng thái chưa phân công hiển thị rõ. |

```review-flow
Hợp đồng lớp | Tạo migration bổ sung và rà API đọc khi lớp chưa có giảng viên.
Nghiệp vụ xóa | Kiểm thử theo từng loại đối tượng bằng PostgreSQL thật, gồm thông báo và khóa đồng thời.
Web Admin | Nối thao tác xóa vào các màn hình hiện có và kiểm tra phục hồi khi mất phản hồi.
Xác minh | Chạy unit test, tích hợp PostgreSQL và build trên hai repo. Kiểm tra luồng đọc lớp bằng dữ liệu thử.
```

Các đường dẫn Java dưới đây tính từ `src/main/java/vn/edu/uit/edulens/` và `src/test/java/vn/edu/uit/edulens/` trong `Uni-class-backend`. Đường dẫn React tính từ gốc `Uni-class-admin`. Backend đã có nhánh `feat/admin-delete`; trước thay đổi giao diện, tạo nhánh cùng tên từ `origin/main` của Web Admin sau khi đối chiếu cây làm việc.

## Nhiệm vụ 1 · Lớp chưa phân công và quyền đọc tệp

**Tệp backend** `src/main/resources/db/migration/V15__unassigned_classes.sql`, `entity/CourseClass.java`, `entity/StoredFile.java`, `repository/CourseClassRepository.java`, `repository/AdminSearchRepository.java`, `dto/response/admin/AdminClassResponse.java`, `service/AdminClassManagementService.java`, `service/AdminClassArchiveService.java`, `service/ClassEnrollmentService.java`, `service/AttendanceService.java` và `service/FileAccessService.java`.

- [ ] Bổ sung ca trong `service/AdminClassManagementPostgresIT.java` tạo lớp chưa phân công trên PostgreSQL và đọc danh sách, chi tiết admin. Tìm lớp theo mã/tên, đọc lịch và chi tiết lớp bằng tài khoản sinh viên, phân công lại lớp hoạt động và khôi phục lớp lưu trữ với người thay thế. Mở rộng `service/ClassEnrollmentPostgresIT.java` và `service/StorageAccessPostgresIT.java` cho lớp chưa phân công và tệp thiếu chủ tải nhưng còn liên kết.
- [ ] Chạy `./mvnw -B '-Dtest=AdminClassManagementPostgresIT,ClassEnrollmentPostgresIT,StorageAccessPostgresIT' test`. Ca dữ liệu chưa phân công phải thất bại do khóa ngoại/cột bắt buộc hoặc lỗi đọc hiện tại, trong môi trường PostgreSQL đã được chuẩn bị.
- [ ] Trong Flyway, bỏ `NOT NULL` của `classes.lecturer_id` và `stored_files.uploaded_by`, thay hai khóa ngoại từ các cột đó đến `users(id)` bằng `ON DELETE SET NULL`. Giữ kiểu UUID và mapping hiện hành. Danh sách lớp dùng left join khi đọc giảng viên. `AdminClassResponse` trả `lecturerId = null` và tên hiển thị **Chưa phân công**. Giữ kiểu chuỗi trong phản hồi dùng chung với Android và rà kiểm tra null trong các luồng đọc.
- [ ] Khi sửa lớp, so sánh ID giảng viên hiện tại an toàn với null. Khi khôi phục lớp chưa phân công, trả mã yêu cầu giảng viên thay thế hiện có nếu chưa chọn người và cho khôi phục khi người thay thế đang hoạt động. So sánh chủ tải lên an toàn với null trong `FileAccessService`, ưu tiên quyền từ bản ghi đang liên kết.
- [ ] Áp dụng migration trên PostgreSQL 16 thử nghiệm mới từ Flyway, chạy lại các ca đã thêm và kiểm tra các lớp có giảng viên vẫn đọc được. Commit nhóm hợp đồng.

Phần cột và khóa ngoại của lớp trong migration dùng cấu trúc sau. Lấy tên constraint của `stored_files` từ schema Flyway trước khi viết câu lệnh tương ứng.

```sql
ALTER TABLE classes ALTER COLUMN lecturer_id DROP NOT NULL;
ALTER TABLE classes DROP CONSTRAINT fk_classes_lecturer;
ALTER TABLE classes ADD CONSTRAINT fk_classes_lecturer
    FOREIGN KEY (lecturer_id) REFERENCES users(id) ON DELETE SET NULL;
```

## Nhiệm vụ 2 · Xóa lớp, học kỳ, bài tập, học liệu và thông báo

**Tệp backend** `src/main/resources/db/migration/V16__admin_delete_class_ownership.sql`, `service/AdminClassManagementService.java`, `service/SemesterService.java`, `controller/AdminAcademicsController.java`, `service/AdminAcademicDeletionService.java` (mới), `repository/NotificationEventStore.java`, `service/NotificationIntentWorker.java` và `service/DeadlineReminderService.java`.

- [ ] Thêm ca trong `service/AdminDeletionPostgresIT.java` (mới) dùng tài khoản admin và dữ liệu gồm hai học kỳ, lớp có lịch và ngoại lệ, thành viên, phiên điểm danh mở, bài tập có bài nộp và cả học liệu lẫn thông báo. Sau DELETE lớp hoặc kỳ, kiểm tra SQL không còn bản ghi thuộc phạm vi xóa và ca đối chứng của lớp ngoài phạm vi vẫn đọc được. Thêm ca xóa học vụ riêng trên lớp lưu trữ, tệp mất liên kết cuối cùng, thông báo thường/khẩn, quyền ngoài admin và xóa lặp. Mở rộng `controller/AuthContractAndRbacSecurityTest.java` khi cần để kiểm tra các route DELETE từ từng vai trò.
- [ ] Chạy `./mvnw -B '-Dtest=AdminDeletionPostgresIT,AdminClassManagementPostgresIT,SemesterCatalogPostgresIT,AuthContractAndRbacSecurityTest' test`. Kỳ vọng route xóa lớp/kỳ bị chặn khi có dữ liệu và route xóa học vụ hiện chưa xử lý DELETE.
- [ ] Trong V16, đổi sang `ON DELETE CASCADE` cho quan hệ thuộc riêng đối tượng cha gồm kỳ → lớp, lớp → thành viên/lịch/ngoại lệ/phiên/bài tập/học liệu, phiên → bản ghi, bài tập → bài nộp. Giữ các ràng buộc không thuộc quyền sở hữu. Rà trước quan hệ ngoại lệ trỏ ngoại lệ khác và dữ liệu legacy, để xóa toàn bộ lịch cùng lớp mà không xóa ngoại lệ của lớp khác. Giữ cascade đã có của `grade_drafts`. Bổ sung khóa ngoại của `notification_deadline_claims` tới bài tập và sinh viên sau khi dọn các claim mồ côi. Kiểm tra index trên phía tham chiếu khi đổi khóa ngoại.
- [ ] Thay điều kiện chặn trong `AdminClassManagementService.delete(UUID actorId, UUID classId)` và `SemesterService.delete(UUID actorId, UUID id)` bằng xóa trong giao dịch. Với kỳ, khóa kỳ rồi khóa các lớp theo thứ tự ID trước khi dọn thông báo; với lớp, giữ khóa lớp và `ClassWriteRequestService` đang có. Nhật ký giữ một sự kiện xóa cho đối tượng được admin chọn.
- [ ] Thêm `void deleteAssignment(UUID actorId, UUID assignmentId)` và `void deleteMaterial(UUID actorId, UUID materialId)` vào `AdminAcademicDeletionService`. Tìm lớp từ đối tượng, khóa lớp và đọc lại đối tượng trong giao dịch trước khi xóa và ghi audit. Gắn hai route DELETE quản trị, dùng `ASSIGNMENT_NOT_FOUND` và `FILE_NOT_FOUND` như các GET tương ứng; giữ cấu trúc `ApiResponse<Void>`.
- [ ] Trong `NotificationEventStore`, xóa cả hàng chờ và sự kiện theo `class_id` khi xóa lớp/kỳ. Khi xóa riêng, dọn `mat-` theo ID học liệu. Dọn `assign-`, `urgent-`, `submission-` theo ID bài tập và `grade-` theo ID bài nộp trước khi các ID con bị xóa. Dùng tham số truy vấn và giới hạn theo lớp. Dọn intent trước event để bao phủ ca worker đã giữ intent trước khi xóa. Trước khi chuyển intent thành event, đọc lại lớp, người nhận và nguồn dưới khóa chia sẻ `NOWAIT`, theo mẫu khóa người nhận của outbox. Nếu khóa đang bận, giữ ý định để thử lại và kiểm tra nguồn vào lượt sau. Bổ sung kiểm tra nguồn bài tập cho cả đọc event lẫn gửi. Tác vụ nhắc hạn kiểm tra lại bài tập/sinh viên dưới khóa trước khi ghi claim và đưa vào hàng chờ.
- [ ] Chạy lại các ca xóa, `NotificationDeliveryPostgresIT` và `StorageAccessPostgresIT`. Kiểm tra giao dịch thất bại giữ cả dữ liệu và audit trước khi commit nhóm xóa tài nguyên.

Các route quản trị mới trong nhóm này cùng mẫu gọi sau.

```java
@DeleteMapping("/assignments/{id}")
public ApiResponse<Void> deleteAssignment(@PathVariable UUID id,
        @AuthenticationPrincipal CustomUserDetails admin) {
    deletion.deleteAssignment(admin.getId(), id);
    return ApiResponse.success("Đã xóa bài tập", null);
}
```

## Nhiệm vụ 3 · Xóa tài khoản và giữ lớp của giảng viên

**Tệp backend** `controller/AdminUserController.java`, `service/AdminUserService.java`, `repository/UserRepository.java`, `repository/CourseClassRepository.java`, `repository/NotificationEventStore.java`, `src/main/resources/db/migration/V17__admin_delete_account_ownership.sql` và `service/AdminDeletionPostgresIT.java` (kiểm thử).

- [ ] Thêm ca xóa một giảng viên có lớp hoạt động và lớp lưu trữ, lớp có tài liệu do chính người đó tải lên. Sau DELETE, kiểm tra ID phân công null, file còn tải được theo quyền lớp, thông báo lớp còn, mọi ID lớp/vật phẩm giữ nguyên. Thử JWT cũ qua API thật, kể cả sau khi tạo lại cùng email, và kiểm tra JWT mới chỉ có quyền của UUID mới.
- [ ] Thêm ca xóa sinh viên đang thuộc hai lớp và có bài nộp, bản ghi điểm danh cùng thông báo. Đối chiếu dữ liệu của sinh viên thứ hai và audit. Thêm ca đua với giao dịch phân công/ghi danh, ca khóa hoặc lưu trữ trước đó, và ca tài khoản `ROLE_ADMIN` bị từ chối.
- [ ] Chạy `./mvnw -B '-Dtest=AdminDeletionPostgresIT,AdminUserLifecyclePostgresIT,AdminUserProvisioningPostgresIT,AdminAuditPostgresIT' test`. Kỳ vọng DELETE tài khoản hiện chưa được xử lý.
- [ ] Gắn `DELETE /api/v1/admin/users/{id}` vào `delete(UUID actorId, UUID id)` trên `AdminUserService`. Dùng kiểm tra vai trò tài khoản đã được quản lý. Dùng khóa email cùng luồng cấp tài khoản, khóa lớp theo ID trước khóa người dùng nếu thao tác chạm cả hai; đọc lại phạm vi dưới khóa. Nếu phát hiện lớp bận hoặc mới xuất hiện, kết thúc giao dịch và thử lại hữu hạn trong giao dịch mới để tránh khóa theo chiều ngược với luồng ghi danh và phân công.
- [ ] Thêm cascade từ sinh viên tới thành viên, bài nộp và điểm danh trong V17. Trước khi xóa tài khoản, dọn thông báo theo email đích, dọn thông báo từ bản ghi bị xóa bằng tham chiếu ID khi cần và dọn dữ liệu xác thực chờ cùng email. Xóa bản ghi người dùng. Dùng `ON DELETE SET NULL` từ V15 cho lớp của giảng viên và chủ tải lên. Giữ audit xóa tài khoản và audit phân công của các lớp còn lại trong cùng giao dịch.
- [ ] Chạy lại các ca tích hợp về tài khoản, lớp, phiên và tệp. Xác nhận thao tác xóa lặp chỉ giữ một audit xóa và không chạm tài khoản mới có email giống. Commit nhóm xóa tài khoản.

## Nhiệm vụ 4 · Web Admin

**Tệp giao diện** `src/services/classService.ts`, `src/services/userService.ts`, `src/services/academicsService.ts`, `src/components/classes/refreshClassData.ts`, `src/components/academics/AssignmentDetailDrawer.tsx`, `src/pages/ClassDetailPage.tsx`, `src/pages/ClassesPage.tsx`, `src/pages/SemestersPage.tsx`, `src/pages/UsersPage.tsx`, `src/pages/AcademicsPage.tsx` và các tệp `*.test.tsx` tương ứng.

- [ ] Viết ca Web chọn lớp có dữ liệu, kỳ có lớp, tài khoản đang hoạt động hoặc lưu trữ và các mục học vụ. Khẳng định Hủy không gọi API; Xóa gọi đúng API một lần; khi lỗi mạng, chỉ báo thành công nếu kiểm tra lại thấy đối tượng vắng mặt. Thêm ca lớp chưa phân công ở danh sách, chi tiết, sửa lớp và khôi phục.
- [ ] Chạy `npm test -- --run src/pages/ClassDetailPage.test.tsx src/pages/ClassesPage.test.tsx src/pages/SemestersPage.test.tsx src/pages/UsersPage.test.tsx src/pages/AcademicsPage.test.tsx`. Kỳ vọng các ca xóa mới và hiển thị chưa phân công thất bại trước khi sửa.
- [ ] Kiểu dữ liệu đọc của lớp dùng `lecturerId: string | null`, payload tạo/sửa vẫn chọn giảng viên. Bỏ điều kiện dữ liệu chặn nút **Xóa** ở lớp/kỳ. Giữ `useClassWrite` cho xóa lớp và dùng `ConfirmAction` với hậu quả cụ thể của từng loại. Luồng khôi phục lớp chưa phân công mở bộ chọn giảng viên ngay.
- [ ] Thêm `deleteUser(id: string)`, `deleteAssignment(id: string)` và `deleteMaterial(id: string)` bằng `request<void>`, phương thức `DELETE` và `encodeURIComponent(id)`. Gắn vào thao tác người dùng và hai drawer học vụ, dùng nhãn **Xóa thông báo** cho thông báo thường/khẩn. Sau khi xóa, đóng chi tiết bị xóa và làm mới cache của danh sách, chi tiết, tìm kiếm nhanh, điểm danh, học vụ, tổng quan và audit theo phạm vi bị ảnh hưởng. Tận dụng cấu trúc khóa query hiện có.
- [ ] Giữ trạng thái xác nhận trong lúc gửi. Với lỗi không rõ kết quả, tìm lại theo ID trong phiên đăng nhập hiện tại; coi `404` là đã xóa, còn đối tượng thì cho phép gửi lại. Bỏ kết quả của phiên đăng nhập đã đổi.
- [ ] Chạy lại các ca Vitest, `npm test -- --run` và `npm run build`. Kiểm tra thao tác xác nhận/Hủy bằng bàn phím và chữ **Chưa phân công** ở các màn hình liên quan. Commit nhóm Web Admin.

## Nhiệm vụ 5 · Xác minh hai repo

- [x] Chạy `./mvnw -B test`, sau đó chạy bộ `*PostgresIT` trên PostgreSQL 16 mới, dùng cùng role ứng dụng và migration Flyway theo `.github/workflows/ci-cd.yml`. Chạy `./docker/deploy/check-backend.sh verify-surefire-it`. Xác nhận các ca từng yêu cầu chặn xóa đã được đổi sang yêu cầu trong đặc tả.
- [ ] Chạy lại Web Admin trên dữ liệu cục bộ. Tạo một kỳ và hai lớp thử, thêm sinh viên và bài tập, xóa giảng viên, kiểm tra trạng thái lớp và phân công lại. Sau đó xóa lớp có phiên đang mở rồi xóa kỳ, kiểm tra dữ liệu của lớp ngoài phạm vi còn nguyên. Dùng tài khoản sinh viên thử với hợp đồng Retrofit hiện có để đọc lớp đã gỡ phân công.
- [ ] Review một lượt theo đặc tả. Kiểm tra quyền admin, giới hạn đối tượng bị xóa, dữ liệu mồ côi, rollback giao dịch, log xóa lặp, xử lý null, cache và tương thích khi nâng phiên bản. Chốt kết quả từng repo và các phép kiểm tra cần trên môi trường triển khai.

> [!RISK]
> Backend cũ giả định mọi lớp có giảng viên. Khi phát hành, triển khai backend hỗ trợ đọc lớp chưa phân công trước Web Admin. Sau khi có bản ghi chưa phân công trên môi trường thật, chỉ quay về bản backend đọc được trạng thái đó.

## Kết quả xác minh

- [x] Backend đạt 202 kiểm thử thường và 190 kiểm thử tích hợp PostgreSQL 16 trên cơ sở dữ liệu mới. Các ca hồi quy xóa nằm trong `AdminClassManagementPostgresIT` và `SemesterCatalogPostgresIT`. Chạy lại 9 ca quản lý lớp sau khi bổ sung kiểm tra phân công lại và quyền tải tệp.
- [x] Web Admin đạt 165 kiểm thử Vitest và build production.
- [x] Trên Chrome với cơ sở dữ liệu thử, xác nhận Hủy giữ tài khoản, sau đó xóa giảng viên và đọc lớp **Chưa phân công** bằng trang quản trị và API sinh viên. Token cũ mất quyền. Xóa lớp có thành viên từ Web Admin và xác nhận tài khoản sinh viên vẫn tồn tại.
