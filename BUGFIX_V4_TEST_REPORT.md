# UniClass Backend V4 — CodeRabbit review

Base: V3 archive corresponding to PR review range a0163c0..0c33ac5. No Production or GitHub writes were performed. This patch is incremental from V3, not from main.

## Findings addressed in source

| Finding | Change |
|---|---|
| Grade notification acceptance | Durable pending flag in submissions; acceptance result clears it, identical republish retries if not accepted. This is retry on republish, not a new background retry worker. |
| Legacy grading | Without explicit action, both values of publishAll and absent flag publish one, matching the pre-V3 contract. Explicit action enables draft/bulk. Do not test draft on old APK. |
| Unbounded recurrence | O(number of schedules + exceptions) arithmetic, with cancellation membership checks and duplicate exception protection. |
| Attendance scope | Completed = all CLOSED sessions, records = eligible current student/session pairs within those sessions; current plan remains independent. |
| Modified schedule | Original date retained, start/end/room retained, MAKEUP date unchanged. |
| Detailed SMTP approval | Separate default-off opt-in; enabling explicitly approves eligible backlog as well as new notices. No scores/feedback in grade email. |
| Stale draft | Snapshot id and submitted timestamp; validate all affected drafts before explicit publication under class lock. Existing V10 drafts need review and resave. |
| Withdrawn material | Live source checks at intent materialization, REST read and mark-read, SMTP send-time. Previously sent email cannot be recalled. |
| Filename lookups | One batch query for distinct managed keys, null for external/missing metadata. |

## Validation

Added 3 unit tests (large schedule, closed session outside plan, batch file name lookup) and 4 PostgreSQL integration tests (identical retry, legacy flags and bulk, stale draft, removed material); adapted existing email tests and deployment migration probe. Java syntax parser and shell syntax checks performed; Maven wrapper could not download due to UnknownHostException repo.maven.apache.org. Docker unavailable. No successful Maven build or runtime integration test is claimed.

All 14 existing migration files V1 through V10 (including subversions) remain unchanged byte-for-byte. V11 adds columns only. Previous V10 drafts are not assumed to be current. The old main pipeline may automatically migrate Production on merge; keep PR unmerged until staging verification.

Test: Windows ` .\mvnw.cmd -B clean test ` then ` .\mvnw.cmd -B package `. CI must run all *PostgresIT against disposable PostgreSQL, deployment script regression, Docker build. Check Android uses explicit SAVE_DRAFT / PUBLISH_ONE / PUBLISH_ALL. To test detailed SMTP only on staging, set both NOTIFICATION_EMAIL_ENABLED and NOTIFICATION_DETAILED_EMAIL_ENABLED true with test recipients, then recreate staging backend. Production requires explicit approval of detailed disclosure including backlog; otherwise leave detailed flag false.
