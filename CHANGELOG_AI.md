# Notification integration (main snapshot)

Base: Uni-class-backend-latest.zip; donor: Uni-class-backend-notification-backup.zip.

## Modified files
- controller/NotificationController.java: persisted history and recipient-scoped PATCH read; suppress matching legacy entries.
- service/NotificationService.java: persist notifications in a separate transaction after the class operation commits. Reminder claims and their notification rows commit together.
- service/AssignmentService.java: grade and submission notifications; retain main student code and assignment opt-in.
- service/ClassService.java: include announcement content in notification body; retain main attendance and academic logic.
- service/ScheduleService.java: publish/revoke notifications; preserve main locking and occurrence checks; distinguish modified schedule.
- service/EmailService.java: synchronous SMTP method for retry worker; retain OTP.
- src/main/resources/application.yml: SMTP requires STARTTLS. Notification email defaults to off and is configured separately from OTP.

## New files
- entity/NotificationEvent.java, entity/NotificationDeadlineClaim.java: schema mappings.
- service/NotificationOutboxWorker.java: row-lock dispatch, 10 attempts, exponential backoff, failure logging.
- service/DeadlineReminderService.java: 72-hour reminder, transactional claim, active classes/students only.
- src/main/resources/db/migration/V8__notification_deadline_claims.sql and V9__notification_event.sql: follow the semester migration V7 and grant the runtime role access.

## Reviewed / retained
AttendanceService, AttendanceExpiryJob (already enables scheduling), ClassMemberRepository (active recipient query), WebSocketAuthChannelInterceptor, NotificationItemResponse, ScheduleException, migrations V1–V6, Docker/CI, academic code and education program logic, existing tests. No Android changes.

## Validation and limitations
SMTP delivery is at-least-once. Email contains only a generic notice. The client reads class details in the app after signing in. Stored notifications require current class access. STOMP delivery requires an active connection.
