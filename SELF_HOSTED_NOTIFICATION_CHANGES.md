# Self-hosted notification changes (Backend)

Backend notification delivery has been moved from Firebase Admin SDK to Spring STOMP user destinations.

- `NotificationService` sends per-user messages to `/user/queue/notifications` using the user's email as the Spring Principal name.
- `ClassMemberRepository` now provides student email recipients by class.
- `WebSocketConfig` configures `/user`, a broker scheduler, and 10-second STOMP heartbeat negotiation.
- `WebSocketAuthChannelInterceptor` permits the authenticated notification subscription and blocks direct broker publishing/subscription paths.
- Class, assignment and attendance notification call sites use `NotificationService`.
- Firebase Admin dependency, FirebaseConfig, FirebaseService, Firebase config properties and Firebase compose file were removed.
- FCM token properties were removed from runtime entity/API mapping. The old SQL column in V1 is intentionally retained as a legacy column; no destructive migration is applied.

STOMP events are delivered while the app is connected. The notifications REST endpoint continues to assemble notification history from class activity, assignments and attendance. Android reads that endpoint when it returns to the foreground.
