# Notification integration (main snapshot)

Base: Uni-class-backend-latest.zip; donor: Uni-class-backend-notification-backup.zip.

## Modified files
- controller/NotificationController.java: combine authorized saved history and current activity, with a current-activity fallback if saved history is unavailable.
- service/NotificationService.java: record notification intents in the business transaction. Reminder claims and their intents commit together.
- service/AttendanceService.java: commit new sessions independently and signal a generic student refresh after commit.
- service/AssignmentService.java: grade and submission notifications; retain main student code and assignment opt-in.
- service/ClassService.java: include announcement content in notification body; retain main attendance and academic logic.
- service/ScheduleService.java: publish/revoke notifications; preserve main locking and occurrence checks; distinguish modified schedule.
- service/EmailService.java: synchronous SMTP method for retry worker; retain OTP.
- src/main/resources/application.yml: SMTP requires STARTTLS. Notification email defaults to off and is configured separately from OTP.

## New files
- entity/NotificationEvent.java, entity/NotificationDeadlineClaim.java: schema mappings.
- service/NotificationIntentWorker.java: materialize eligible intents transactionally and retry persistence failures. Signal clients with a generic STOMP refresh.
- service/NotificationOutboxWorker.java: row-lock dispatch, 10 attempts, exponential backoff, failure logging.
- service/DeadlineReminderService.java: 72-hour reminder with a transactional claim and a scheduler separate from attendance expiry.
- src/main/resources/db/migration/V7__notification_deadline_claims.sql and V8__notification_event.sql: retain production migration identities and grant the runtime role access.
- src/main/resources/db/migration/V8_1__notification_intent.sql: durable intents and an index for due retries.

## Reviewed / retained
AttendanceExpiryJob (already enables scheduling), ClassMemberRepository (active recipient query), WebSocketAuthChannelInterceptor, NotificationItemResponse, ScheduleException, migrations V1–V6, Docker/CI, academic code and education program logic, existing tests. No Android changes.

## Validation and limitations
SMTP retries are limited to ten attempts. Delivery can fail or produce duplicates. Email contains only a generic notice. The client reads class details in the app after signing in. Stored notifications require current class access. STOMP refresh requires an active connection. Notification details stay in the authorized REST endpoint.

## Production reconciliation
- Compared local b47428b, remote cb09fd2 and academic-semesters snapshots. Retained remote notification implementation and regression tests rather than duplicating local notification policy and mail scheduler.
- Restored V7/V8 migration names with unchanged SQL; semester migration must become V9 on its own branch before integration.
- Added explicit business taskScheduler so default scheduled jobs do not select the mail scheduler.
- Email remains opt-in via NOTIFICATION_EMAIL_ENABLED; generic email body retained to avoid exposing academic data.
- No semester Java code merged in this notification-only patch. Build and database integration tests remain required.

## 2026-12-14 — Bugfix V3 trên main a0163c0
- Đối chiếu ba bản: main gốc, Bugfix V2 đã test trên Windows, và ZIP chính xác của main a0163c0. Không ghi đè main mới bằng V2.
- Giữ nguyên ClassController, AddClassStudentRequest, UserRepository, API học kỳ/đăng ký/rời lớp, class-write requests, Admin và chính sách phân quyền mới. Bổ sung email ghi danh tại ClassRosterService sau khi roster.add thành công (giữ kiểm tra sĩ số, khóa và đồng bộ điểm danh).
- AssignmentService: giữ khóa class của main khi chấm/nộp bài; tách SAVE_DRAFT/PUBLISH_ONE/PUBLISH_ALL, điểm nháp lưu grade_drafts, không tăng gradedCount và không gửi thông báo khi lưu nháp. Tương thích publishAll và API legacy. Giữ logic chỉ lưu thông báo điểm dạng chung trong outbox; khi gửi email mới lấy tên bài tập từ dữ liệu hiện tại.
- Email: cá nhân hóa tên/MSSV/lớp và sự kiện; bổ sung tài liệu, điểm danh, ghi danh, mô tả lịch và hạn nộp. Giữ kiểm tra quyền nhận, outbox, SMTP opt-in; không gửi điểm số/nhận xét.
- Thống kê: dùng lịch định kỳ và ngoại lệ đã công bố để tính số buổi, số buổi đã điểm danh, mẫu số điểm danh và cảnh báo >20%; thêm số điểm đã chấm để Android phân biệt chưa có dữ liệu. Giữ constructor và lọc học kỳ của main.
- Storage: giữ tên gốc trong metadata, UUID storage key và phân quyền; Content-Disposition ASCII/UTF-8 như V2. Tệp cũ không có metadata tên gốc không thể khôi phục chắc chắn.
- Giữ nguyên từng byte 13 migration V1–V9_2 của main. Thêm V10__grade_drafts_and_original_filenames.sql; không sửa lịch sử Flyway. Rehearsal deploy dùng V10 thật và thêm V8_2 vào chuỗi thử nghiệm.
- Bổ sung test thống kê chưa điểm danh, email điểm không lộ dữ liệu, test V2 về nháp/công bố và tên tệp. Không bỏ qua test cũ để đạt PASS.
- CI/CD workflow của a0163c0 không thay đổi. Workflow main hiện đặt FLYWAY_DEPLOY_MODE=migrate, có thể tự áp dụng migration khi merge/push main. Chỉ tạo draft PR để chạy CI; không merge hoặc chạy CD Production khi chưa phê duyệt và có backup.
- Kiểm tra cú pháp 248 Java file thành công; Maven wrapper bị lỗi DNS; deployment regression 10 ca đầu PASS, phần Docker bị chặn. Chưa xác nhận compile/test/IT runtime của V3; cần chạy Windows và CI. Không push hoặc deploy thật.

## Bugfix V4 — CodeRabbit review of 0c33ac5

- Preserve legacy one-student publication; require explicit action for drafts/bulk. Android merged bugfix already sends action.
- Capture draft submission identity and submitted timestamp; reject stale/unknown snapshots before any explicit publication, then require review and resave.
- Persist grade notification acceptance independently of grade value; retry identical publication if intent acceptance failed, suppress duplicates after acceptance.
- Count planned weekly meetings arithmetically; use all CLOSED sessions for completed and eligible student-session counts. Historical sessions may exceed the current plan; Android caps its progress bar at 100%.
- Remove misleading modified-date arrow; batch managed submission filename lookups; hide withdrawn materials in intent materialization, REST reads/mark-read, and email delivery.
- Require separate NOTIFICATION_DETAILED_EMAIL_ENABLED=true opt-in for detailed academic email, including eligible queued backlog; generic by default.
- Add V11 without rewriting V1–V10, and regression tests. Runtime Maven and PostgreSQL verification remain required.

## Bugfix V4.1 — PostgreSQL notification test isolation

- Isolate globally drained intent and pending email queues before and after each NotificationDeliveryPostgresIT case; cleanup is restricted to the disposable localhost uniclass_admin_test database. Preserve all existing access checks and mock assertions.
- Delay automatic intent dispatch for all PostgreSQL CI test contexts and run test cases serially; explicitly disable SMTP for notification integration tests. No changes to runtime services, production deploy jobs or migrations.
- CI reported 116/117 passing before this fix; full Maven/PostgreSQL rerun is required to verify it.

## Backend V4.2 — Android regression follow-up
- Based on V4.1 (V4 ZIP + CI isolation patch). Expose draftActionsSupported via additive getter on AssignmentSubmissionListResponse; Android V2 refuses writes against old server.
- Exclude ANNOUNCEMENT and URGENT_ANNOUNCEMENT from class detail materials; retain existing announcements and permissions.
- Durable notification read state is authoritative on authorized/live matching rows; retain existing access/grade/material/transient filters.
- Extend class detail and notification read-state regression tests. Preserve 15 SQL migrations byte-for-byte, no new migration. Keep V4.1 draft, SMTP, schedule and Admin functionality.
- Maven blocked by DNS; no deployment or production changes. See TEST_REPORT.md.
