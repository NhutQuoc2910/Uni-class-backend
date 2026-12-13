# Kế hoạch triển khai PR #13

> **Quy trình:** Dùng Superpowers và TDD theo từng nhóm. Đọc [thiết kế đã duyệt](../specs/2026-12-14-pr-13-grading-and-notifications-design.md) và đánh dấu các bước sau khi xác minh.

**Mục tiêu.** Khắc phục sáu lỗi đã chọn trong PR #13. Nhánh xuất phát `fix/uniclass-full-bugfix-v2` tại `5f8b755`, đích PR là `main`.

**Kiến trúc.** Phiên bản bài nộp và nhóm bản nháp được kiểm tra dưới khóa lớp trước khi công bố. Phần thông báo dùng định danh lần ghi danh, savepoint cho truy vấn người nhận, và khóa dữ liệu quyền khi gửi SMTP chi tiết.

**Môi trường.** Java 21, Maven Wrapper, PostgreSQL 16 với Flyway và role ứng dụng `uniclass_app`.

```review-flow
Chấm điểm | Khóa lần công bố vào phiên bản đã duyệt và giữ nháp cho request cũ
Hàng đợi | Cô lập truy vấn người nhận và gắn thông báo với lần ghi danh
SMTP | Kiểm tra lại quyền và tuần tự hóa lúc bàn giao nội dung chi tiết
Xác minh | Chạy Maven, PostgreSQL 16 IT và diễn tập Flyway, rồi cập nhật nhánh PR
```

## Task 1 · Bảo vệ bài nộp và cả nhóm công bố

Đổi `src/main/java/vn/edu/uit/edulens/service/AssignmentService.java`, `dto/request/GradeSubmissionRequest.java`, `dto/response/AssignmentSubmissionListResponse.java` và `exception/ErrorCode.java` cùng package. Thêm `src/main/resources/db/migration/V12__grade_draft_revision.sql`. Kiểm thử trong `src/test/java/vn/edu/uit/edulens/service/NotificationDeliveryPostgresIT.java`.

- [x] Thêm kiểm thử API hoặc giao dịch cho lần lưu từ bài nộp đã cũ, bài nộp mới xuất hiện, gửi lại nhóm đã công bố có nháp mới, hai lần công bố đồng thời và request cũ lặp lại khi có nháp mới. Kiểm tra `400` khi thiếu trường và `409` khi phiên bản không còn hiệu lực. Giữ các test luồng nháp, điểm chính thức và thông báo đã có.
- [x] Chạy ca mới trên schema V11 và xác nhận thất bại do mã hiện tại ghi điểm hoặc xoá nháp. Với trường API mới, test có thể dùng JSON để chạy được trước khi sửa DTO.
- [x] Thêm cột `revision uuid` nullable cho `grade_drafts`. Cấp UUID mới ở mọi lần lưu nháp. Nháp có `revision is null` cần lưu lại. Đọc và trả phiên bản của đúng dòng hiển thị. Bảo đảm thời điểm nộp dùng cho token nhất quán với độ chính xác PostgreSQL khi phản hồi ngay sau ghi.
- [x] Dưới khóa lớp, so phiên bản bài nộp và phiên bản nhóm hiệu lực trước khi ghi. Với công bố hàng loạt cần ít nhất một nháp và mỗi nháp được tiêu thụ chỉ một lần. Mã lỗi sử dụng cơ chế `ErrorCode` và cấu trúc phản hồi hiện có. Nhánh legacy tiếp tục ghi điểm trực tiếp mà không xoá nháp.
- [x] Chạy Flyway rồi chạy lại các ca mới cùng các luồng chấm điểm hiện có.

### Bổ sung từ hai lượt review commit `22223b1` và `9d71b0c`

- [x] Tái hiện `PUBLISH_ONE` trên dòng cũ khi nháp mới xuất hiện hoặc nháp cũ được lưu lại với cùng nội dung.
- [x] Trả `draftVersion` trên từng dòng và yêu cầu đúng giá trị đó với `PUBLISH_ONE`. Kiểm tra dưới khóa lớp trước khi ghi điểm hoặc xóa nháp.
- [x] Chạy lại kiểm thử Maven và PostgreSQL, xác nhận client legacy và công bố hàng loạt vẫn hoạt động.
- [x] Tái hiện hai cửa sổ chấm điểm cùng lưu từ dòng cũ. Yêu cầu đúng `draftVersion` với `SAVE_DRAFT` và xác minh điểm, nhận xét đã lưu còn nguyên khi API trả `409`.

## Task 2 · Truy vấn người nhận và lần ghi danh

Đổi `src/main/java/vn/edu/uit/edulens/repository/NotificationEventStore.java`, `src/main/java/vn/edu/uit/edulens/service/NotificationService.java` và `ClassRosterService.java`. Thêm ca trong `NotificationDeliveryPostgresIT.java`.

- [x] Thêm ca truy vấn người nhận thất bại khi mở phiên và khi thêm tài liệu, với lỗi lấy người nhận tách khỏi lỗi ghi hàng đợi. Thêm ca rời lớp và ghi danh lại trước khi xử lý thông báo, có cả intent đang chờ và thông báo đã materialize. Chạy để thấy lỗi.
- [x] Dùng một `INSERT INTO notification_intent … SELECT …` từ danh sách thành viên hoạt động dưới savepoint hiện có. Vẫn dùng đường ghi theo danh sách email cho sự kiện một người, gồm thông báo điểm.
- [x] Sau khi lưu lần ghi danh, ghi `join-<UUID thành viên>` vào `legacy_id`. Dùng một điều kiện nguồn cho bước materialize, REST, đánh dấu đã đọc và email. Giữ việc tra lớp hoạt động và vai trò sinh viên trong query người nhận.
- [x] Chạy lại các ca mới và kiểm tra cả hai hướng của giao dịch: nghiệp vụ thành công khi hàng đợi lỗi, và hàng đợi rollback khi nghiệp vụ rollback.

## Task 3 · Quyền truy cập khi gửi chi tiết

Đổi `src/main/java/vn/edu/uit/edulens/repository/NotificationEventStore.java`, `src/main/java/vn/edu/uit/edulens/service/NotificationOutboxWorker.java` và phần mô tả vận hành trong `SELF_HOSTED_NOTIFICATION_CHANGES.md`. Thêm ca trong `NotificationDeliveryPostgresIT.java`.

- [x] Thêm test PostgreSQL dùng giao dịch độc lập và SMTP giả lập. Khi một giao dịch đang gỡ người nhận hoặc xóa tài liệu, worker phải hoãn và lần chạy sau phải hủy gửi. Kiểm tra thứ tự còn lại bằng cách quan sát khóa khi SMTP đang được gọi. Chạy để thấy lỗi.
- [x] Claim hàng outbox, thử lấy khóa chia sẻ của lớp và tài khoản người nhận khi chi tiết được bật. Nếu xung đột khóa, rollback savepoint rồi hoãn hàng chờ. Đọc lại quyền và payload dưới khóa trước khi bàn giao SMTP. Giữ khóa tới khi hoàn tất bàn giao. Phân biệt tranh chấp khóa với trường hợp quyền đã bị thu hồi.
- [x] Chạy lại cả hai thứ tự, luồng gửi chi tiết hợp lệ và luồng email mặc định. Cập nhật hướng dẫn về phạm vi chạy thử và giới hạn SMTP.

## Task 4 · Flyway, kiểm tra tổng và cập nhật PR

Đổi `docker/deploy/check-backend.test.sh` để thử V12 thật theo chuỗi đang có và dùng V13 cho bài migration lỗi.

- [x] Chạy `./mvnw -B test` trên Java 21.
- [x] Dựng PostgreSQL 16 riêng theo `docker-compose.yml` và `compose.postgres-test.yml`, chạy Flyway, rồi `./mvnw -B '-Dtest=*PostgresIT' -Djunit.jupiter.execution.parallel.enabled=false test` với `ADMIN_TEST_DB_URL`, `ADMIN_TEST_DB_USERNAME` và `ADMIN_TEST_DB_PASSWORD` của DB thử nghiệm. Kiểm tra báo cáo bằng `docker/deploy/check-backend.sh verify-surefire-it`.
- [x] Chạy `./docker/deploy/check-backend.test.sh` và `git diff --check`. Đối chiếu các tiêu chí trong thiết kế và nhờ review độc lập phần đồng thời.
- [x] Kiểm tra diff cuối, bảng migration và nhánh nguồn của PR trước khi cập nhật.

Kết quả cục bộ: 197 ca Maven, 137 ca tích hợp trên PostgreSQL 16.16 và 39 ca diễn tập deploy/Flyway đều đạt. SHA và kết quả CI của lần cập nhật được ghi trên [PR #13](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13).

## Task 5 · Bảo vệ tên avatar và giữ hàng đợi email chạy tiếp

- [x] Thêm kiểm thử cho avatar mới có URL chỉ chứa UUID và đuôi ảnh, cùng response avatar công khai cũ có tên trung tính trong header. Giữ các ca kiểm tra tên gốc Unicode của tệp riêng.
- [x] Dùng PostgreSQL gây lỗi ngay tại truy vấn đọc email đầu hàng đợi. Kiểm tra email đó tăng số lần thử và được hoãn, còn email kế tiếp được gửi trong cùng lượt.
- [x] Sửa cách đặt tên avatar tại upload và download. Bọc truy vấn email chi tiết bằng savepoint đã có. Chạy Maven, PostgreSQL 16 và xác minh báo cáo tích hợp.
Kết quả cục bộ gồm 198 ca Maven và 138 ca tích hợp PostgreSQL 16.16. Theo dõi CI và review của commit mới trên [PR #13](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13).
