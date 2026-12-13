# Self-hosted notification changes (Backend)

Backend notification delivery has been moved from Firebase Admin SDK to Spring STOMP user destinations.

- `NotificationService` records notification intent in the business transaction. `NotificationIntentWorker` turns committed intent into a notification and signals eligible users on `/user/queue/notifications`.
- `ClassMemberRepository` now provides student email recipients by class.
- `WebSocketConfig` configures `/user`, a broker scheduler, and 10-second STOMP heartbeat negotiation.
- `WebSocketAuthChannelInterceptor` permits the authenticated notification subscription and blocks direct broker publishing/subscription paths.
- Class, assignment and attendance notification call sites use `NotificationService`.
- Firebase Admin dependency, FirebaseConfig, FirebaseService, Firebase config properties and Firebase compose file were removed.
- FCM token properties were removed from runtime entity/API mapping. The old SQL column in V1 is intentionally retained as a legacy column; no destructive migration is applied.

The intent worker runs with email disabled or enabled. It retries failed writes and removes each intent in the same transaction that writes its notification. STOMP sends a generic refresh signal after that transaction commits. Android fetches the details through the notifications REST endpoint, which checks current class access and also provides current class activity. The app refreshes this data when it returns to the foreground.

## Deploying persisted notifications

1. Merge Backend PR #11 before Backend PR #12. Keep notification migrations `V7` and `V8` byte-identical to the versions recorded in production. The #11 release adds `V8.1` for durable intents. The #12 release uses the complete migration history, including `V8.1`, and adds semester migrations `V9` and `V9.1`.
2. For each rollout, use the reviewed `main` SHA as the source for both Flyway migrations and the backend image. In the approved maintenance window, pause traffic, stop backend writers and take a matching PostgreSQL and uploads backup. From the release checkout, run `./docker/deploy/check-backend.sh flyway --mode migrate`, then rerun the guard with `--mode validate-only`. Confirm Flyway history before starting the release image.
3. Run the normal deployment workflow for that same merged `main` SHA. Its guard uses `validate-only` and requires all migrations from the release checkout to be present. Verify the running image revision, notification REST calls and STOMP refresh before restoring traffic. For the #12 release, also verify semester and class enrollment calls.

Email notifications are disabled by default. Set `NOTIFICATION_EMAIL_ENABLED=true` in the Backend environment to opt in. OTP uses its existing SMTP settings and the transport requires STARTTLS. Notification emails contain a generic prompt to open UniClass. The worker checks current class access and the validity of attendance and deadline notices before dispatch.

## Recovery after migration

If verification fails after applying a release migration, keep traffic paused and stop the new application to stop both notification workers. Inspect Flyway history and preserve a DB and uploads backup. Prefer a forward fix on a build that contains all applied migrations. To return to an older build before reopening writes, restore the DB and uploads backup taken before the upgrade with the matching image. If writes already resumed, preserve the current state and reconcile later writes before switching versions. When resuming email delivery after a pause, check the pending queue and its eligibility rules before re-enabling the worker.
