# Real-time Monitoring Dashboard

Real-time monitoring of network devices. School project for the Deutsche Telekom / AT&T internship presentation. Goal: production-grade quality with edge cases handled.

## Structure
- backend/  Spring Boot 4.1.1, Java 21, Maven, PostgreSQL, Lombok, jjwt 0.12.6
- frontend/ Angular
- agent/    Python agent (psutil, requests) with automatic device registration
- devops/   docker-compose, Azure Pipelines

## Backend architecture
- Package com.realtime_monitoring_dashboard.backend: controller, service, repository, model, dto, exception, security, config
- Layers: controller -> service -> repository. Controllers never return entities, always DTOs.
- Validation with @Valid / @Validated. Errors are handled by GlobalExceptionHandler (ErrorResponse).
- Device status is never set by a client. A device created through the API starts OFFLINE with simulated = false. ONLINE, WARNING, CRITICAL are computed from the per-device Threshold (DeviceStatusCalculator). After a threshold change it is recalculated from the latest metric (ThresholdUpdatedEvent, MetricService.onThresholdUpdated). OFFLINE is set by checkOfflineDevices when no metric arrives for 30 seconds, this resolves old alerts and creates a CRITICAL alert (not for a device that never reported, the first check runs 30 seconds after startup). The next metric resolves it.
- WebSocket (STOMP): endpoint /ws, topics /topic/metrics, /topic/devices, /topic/devices/delete, /topic/alerts. Only FRONTEND_ORIGIN may connect, CONNECT needs the JWT from the access_token cookie of the handshake (AuthCookieHandshakeInterceptor), an Authorization header is ignored, clients may only SUBSCRIBE to /topic/**, SEND is rejected (StompAuthChannelInterceptor). Every 30 seconds WebSocketSessionMonitor closes sessions whose token expired or was revoked, or whose user no longer exists.
- Demo data (DataSeeder, MetricSimulator) runs only when SIMULATION_ENABLED=true, and the generator only for devices with simulated = true. The generator moves every value by a small step from the previous one (random walk) and adds a rare short CPU or RAM spike.
- Metrics older than METRIC_RETENTION_DAYS are deleted every hour (MetricRetentionService).
- Every alert has a type (AlertType): LOAD and OFFLINE follow the device status and are resolved by a status change, DISK_TREND and RAM_TREND belong to TrendService. Only one unresolved alert per device, type and severity exists.
- TrendService fits a line through the recent metrics in PostgreSQL (regr_slope, regr_intercept, regr_r2): disk over 24 hours, RAM over 3 hours. GET /api/devices/{id}/forecast shows it, every 10 minutes checkTrends creates a WARNING when the critical threshold would be reached within 7 days (disk) or 2 hours (RAM) and resolves it when the value stops rising.
- Chart history longer than 1 hour comes from GET /api/devices/{id}/metrics/aggregated?range=6h|24h|7d (MetricRange). PostgreSQL groups the metrics into 1, 5 or 30 minute buckets with date_bin and returns count, avg, min and max per bucket, minutes without metrics have no bucket.
- Code that changes a device's status must first lock the device row with DeviceRepository.findByIdForUpdate inside a transaction (saveMetric, onThresholdUpdated, the offline check with one transaction per device), so the ingest and the offline check never overwrite each other.
- Actuator exposes only GET /actuator/health (public, status only, includes the database). Do not expose other actuator endpoints.
- POST /api/auth/login and /api/auth/register are rate limited per IP (AuthRateLimitFilter), over the limit they return 429 with Retry-After. For login only failed attempts count, a successful login gives its slot back. PUT /api/auth/password shares the login limit the same way. IPv6 addresses count per /64 block (ClientAddress), X-Forwarded-For is trusted only from internal proxies.
- Every login and every password change also counts per account, no matter the IP (LoginThrottleService, table login_attempts with a SHA-256 key of the username): the 5th failure locks the account for 1 min, later failures for 5, 15 and 60 min, the response is 429 with Retry-After even for the correct password. Unknown usernames behave the same. A success clears it, an ADMIN can clear it with DELETE /api/users/{id}/login-lock, entries without failures for 24 h are forgotten.
- Passwords (registration, password change, ADMIN_PASSWORD) need 12+ characters, a lowercase and an uppercase letter, a digit and a special character, must not contain the username and must not be a common or leaked password (PasswordPolicy, list in resources/security/common-passwords.txt, also with leetspeak and digits around it). Public registration can be switched off with REGISTRATION_ENABLED=false (403).
- spring.jpa.open-in-view is false. Load lazy associations inside the service (transaction, @EntityGraph or a join fetch), never in a controller or during JSON serialization.
- The schema is managed by Flyway (backend/src/main/resources/db/migration), Hibernate only validates it (ddl-auto: validate). Every entity change needs a new migration V<next>__<description>.sql. Never edit a migration that was already applied, fix it with the next one. New migrations must also work on the existing Neon database.

## Security rules (mandatory)
- No passwords, tokens or JWT secrets in Git. Everything comes from environment variables (.env is gitignored, template in .env.example).
- DB_PASSWORD and JWT_SECRET have no default value.
- Public registration (/api/auth/register) always creates the VIEWER role. Only ADMIN can change roles.
- The initial admin is created at startup from ADMIN_USERNAME and ADMIN_PASSWORD. There is no default password.
- Login and register put the JWT only into the HttpOnly cookie access_token (AuthCookieService, AUTH_COOKIE_SAME_SITE, AUTH_COOKIE_SECURE), the response body has no token. The Authorization: Bearer header is not accepted for users. Every POST, PUT, PATCH or DELETE with the cookie, and always login and register, needs the X-XSRF-TOKEN header (Spring CSRF, token from GET /api/auth/csrf). Only the agent endpoints are exempt.
- Tokens carry tokenVersion from User. POST /api/auth/logout increases it, which revokes every token of that user immediately.
- PUT /api/auth/password (any signed-in user, CSRF) needs the current password, the new one must be different. It locks the user row, increases tokenVersion and sends a new cookie, so this browser stays signed in and every other token is revoked.
- VIEWER is read-only. Changes (devices, thresholds, users) are ADMIN-only via @PreAuthorize.
- POST /api/devices/register requires the X-Agent-Key header (AGENT_API_KEY, AgentApiKeyFilter) and returns the device token once. /api/devices/ingest and PUT /api/devices/details require X-Device-Token (DeviceTokenFilter), the server takes the device from the token. While AGENT_LEGACY_KEY_ENABLED=true they also accept X-Agent-Key with deviceId in the body. Only the SHA-256 hash of a device token is stored. A device with a token cannot register again until an admin calls POST /api/devices/{id}/reset-token.

## Code style and workflow
- Do not write comments in code.
- When changing code, provide complete files, not snippets.
- Task titles, branch names, commit messages and PR descriptions are in English. Branch format: <number>_feature/<name>.
- Think proactively about edge cases and security holes, not only the literal request.

## Commands
- Build: ./mvnw compile (run in backend/, without clean)
- Tests: ./mvnw test (Docker must be running: integration tests start a real PostgreSQL with Testcontainers, there is no H2)
- Run: ./mvnw spring-boot:run
- Agent tests: python -m unittest agentTests -v (run in agent/, no extra dependencies)
- Frontend unit tests: npm test -- --no-watch (run in frontend/, Vitest with jsdom, no browser needed)
- Frontend e2e tests: npx playwright test (run in e2e/, the whole app must be running, setup in e2e/README.md)
- Load test: k6 run loadtest/ingest.js (50, 100 and 500 agents, run it only against a local stack, setup in loadtest/README.md)

## Roadmap
@docs/ROADMAP.md

When you finish a task or the plan changes, update docs/ROADMAP.md. Mention what you changed.