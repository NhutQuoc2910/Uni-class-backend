# Self-hosted notification changes (Backend)

Backend notification delivery has been moved from Firebase Admin SDK to Spring STOMP user destinations.

- `NotificationService` sends per-user messages to `/user/queue/notifications` using the user's email as the Spring Principal name.
- `ClassMemberRepository` now provides student email recipients by class.
- `WebSocketConfig` configures `/user`, a broker scheduler, and 10-second STOMP heartbeat negotiation.
- `WebSocketAuthChannelInterceptor` permits the authenticated notification subscription and blocks direct broker publishing/subscription paths.
- Class, assignment and attendance notification call sites use `NotificationService`.
- Firebase Admin dependency, FirebaseConfig, FirebaseService, Firebase config properties and Firebase compose file were removed.
- FCM token properties were removed from runtime entity/API mapping. The old SQL column in V1 is intentionally retained as a legacy column; no destructive migration is applied.

STOMP events are delivered while the app is connected. The notifications REST endpoint combines persisted events and current class activity. Android reads that endpoint when it returns to the foreground.

## Deploying persisted notifications

Apply the semester migration `V7` from PR #12 before deploying migrations `V8` and `V9` from PR #11. Keep both reviewed PRs open until their CI checks pass, then apply them in that order in the approved maintenance window. Check Flyway history before running the deployment workflow. If a disposable test database already applied an earlier draft of these notification migrations at versions 7 and 8, recreate that disposable database before testing the current branch.

Email notifications are disabled by default. Set `NOTIFICATION_EMAIL_ENABLED=true` in the Backend environment to opt in. OTP uses its existing SMTP settings and the transport requires STARTTLS. Notification emails contain a generic prompt to open UniClass. The worker checks current class access and the validity of attendance and deadline notices before dispatch.

## Recovery after migration

If verification fails after applying `V8` or `V9`, disable notification email and stop the worker by stopping the new application. Inspect Flyway history and preserve a DB and uploads backup. Prefer a forward fix on a build that contains all applied migrations. To return to an older build before reopening writes, restore the DB and uploads backup taken before the upgrade with the matching image. If writes already resumed, preserve the current state and reconcile later writes before switching versions. When resuming email delivery after a pause, check the pending queue and its eligibility rules before re-enabling the worker.
