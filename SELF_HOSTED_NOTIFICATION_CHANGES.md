# Self-hosted notification changes (Backend)

Backend notification delivery has been moved from Firebase Admin SDK to Spring STOMP user destinations.

- `NotificationService` records notification intent in the business transaction. A queue write failure rolls back to a PostgreSQL savepoint so the academic change can still commit. `NotificationIntentWorker` turns committed intent into a notification and signals eligible users on `/user/queue/notifications`.
- `ClassMemberRepository` now provides student email recipients by class.
- `WebSocketConfig` configures `/user`, a broker scheduler, and 10-second STOMP heartbeat negotiation.
- `WebSocketAuthChannelInterceptor` permits the authenticated notification subscription and blocks direct broker publishing/subscription paths.
- Class and assignment notifications use `NotificationService`. Opening an attendance session commits independently of the notification store and then sends a generic refresh to current students.
- Firebase Admin dependency, FirebaseConfig, FirebaseService, Firebase config properties and Firebase compose file were removed.
- FCM token properties were removed from runtime entity/API mapping. The old SQL column in V1 is intentionally retained as a legacy column; no destructive migration is applied.

The intent worker runs with email disabled or enabled. It retries failed writes and removes each intent in the same transaction that writes its notification. STOMP sends a generic refresh signal after that transaction commits. Android fetches the details through the notifications REST endpoint, which checks current class access and also provides current class activity. If the saved-event query fails, authenticated users still see current activity from their own classes. New attendance notices use that activity and a post-commit STOMP refresh. They do not enter the saved or email queue. The app refreshes this data when it returns to the foreground. Grade events carry generic text. The REST feed reads only the current grade and feedback from the submission, combines repeat notifications, and hides deleted grades. The workers check for a current grade before delivering a queued grade notice.

## Deploying persisted notifications

1. Merge Backend PR #11 before Backend PR #12. Keep `V7` and `V8` byte-identical to production history. The #11 release adds `V8.1` for durable intents and `V8.2` to redact stored grade payloads. The #12 release includes that history and adds semester migrations `V9` through `V9.2`.
2. For each rollout, use the reviewed merged `main` SHA for both Flyway and the backend image. Pause traffic, stop backend writers and take matching PostgreSQL and uploads backups in the maintenance window.
3. The #11 workflow uses `validate-only`. From that same release checkout, run `./docker/deploy/check-backend.sh flyway --mode migrate` to apply `V8.1` and `V8.2`, then run the guard in `validate-only` mode before starting the release image. If the workflow ran before the manual migration and stopped on Pending, rerun it for the same SHA.
4. The #12 workflow runs Flyway in `migrate` mode from the merged `main` checkout. It requires both `NotificationIntentWorker` and `NotificationOutboxWorker` from #11. Confirm the deploy revision and Flyway history after each release, then verify notifications REST and STOMP refresh. For #12, also verify semester and enrollment calls before reopening traffic.

Email notifications are disabled by default. Set `NOTIFICATION_EMAIL_ENABLED=true` in the Backend environment to opt in. OTP uses its existing SMTP settings and the transport requires STARTTLS. Notification emails contain a generic prompt to open UniClass by default. To approve detailed event email (including names, student IDs, class labels and titles) for all eligible notices, including an existing queued backlog, explicitly set `NOTIFICATION_DETAILED_EMAIL_ENABLED=true` alongside `NOTIFICATION_EMAIL_ENABLED=true`. Keep the detailed flag false until the deployment owner has approved that disclosure; disabling it restores generic email. Scores and feedback are never sent in grade emails. The mail worker checks current class access and the validity of any queued grade, attendance and deadline notices before dispatch. It retries failures up to ten attempts. A notice may remain undelivered after retries are exhausted. SMTP may also deliver duplicates if the server accepts a message before the app records that success.

## Recovery after migration

If verification fails, keep traffic paused and stop the new application to stop both notification workers. Treat background writes and accepted email as resumed writes even if API traffic is still paused. Record the running image revision, inspect Flyway history and capture the current PostgreSQL and uploads state before making recovery changes.

- Before writes resume, restore PostgreSQL and uploads together from the matched pre-release backup, then start its matching backend image. Confirm Flyway validation for that image and verify the API before reopening traffic.
- After writes resume, recover forward using an image that includes every applied migration. Retain database rows for notification intents, deadline claims, read state and mail outcomes. An older backend cannot reconcile those records, and its Flyway guard rejects later migration history. Check the pending mail queue and its current eligibility before resuming email.
