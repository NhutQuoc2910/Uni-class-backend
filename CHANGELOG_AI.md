# Notification integration (main snapshot)

Base: Uni-class-backend-latest.zip; donor: Uni-class-backend-notification-backup.zip.

## Modified files
- controller/NotificationController.java: persisted history and recipient-scoped PATCH read; suppress matching legacy entries.
- service/NotificationService.java: transactional JDBC outbox, STOMP after commit.
- service/AssignmentService.java: grade and submission notifications; retain main student code and assignment opt-in.
- service/ClassService.java: include announcement content in notification body; retain main attendance and academic logic.
- service/ScheduleService.java: publish/revoke notifications; preserve main locking and occurrence checks; distinguish modified schedule.
- service/EmailService.java: synchronous SMTP method for retry worker; retain OTP.
- src/main/resources/application.yml: SMTP timeouts only.

## New files
- entity/NotificationEvent.java, entity/NotificationDeadlineClaim.java: schema mappings.
- service/NotificationOutboxWorker.java: row-lock dispatch, 10 attempts, exponential backoff, failure logging.
- service/DeadlineReminderService.java: 72-hour reminder, transactional claim, active classes/students only.
- src/main/resources/db/migration/V7__notification_deadline_claims.sql and V8__notification_event.sql: renumbered from donor V3/V4; grant app role access.

## Reviewed / retained
AttendanceService, AttendanceExpiryJob (already enables scheduling), ClassMemberRepository (active recipient query), WebSocketAuthChannelInterceptor, NotificationItemResponse, ScheduleException, migrations V1–V6, Docker/CI, academic code and education program logic, existing tests. No Android changes.

## Validation and limitations
Maven compile attempted but wrapper download blocked by DNS (repo.maven.apache.org). No compile success or integration tests claimed. Verify on Windows before push. SMTP delivery is at-least-once: duplicate possible after SMTP acceptance and before DB commit. History keyed by email; old synthetic notifications cannot be marked read by this endpoint. No guaranteed Android background delivery. Database migration must precede new backend; verify actual deployment roles and latest migration history. Existing tests may require updated expectations for announcement body. No production changes performed.
