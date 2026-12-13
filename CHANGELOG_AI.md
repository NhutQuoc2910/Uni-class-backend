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
