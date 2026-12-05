# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Commands

```bash
# Full-stack (Dockerized) — builds and runs both postgres and the API
docker-compose up -d

# Hybrid (local dev) — starts only the database; run the API separately
docker-compose up -d postgres
./gradlew bootRun

# Build
./gradlew build

# Run all tests
./gradlew test

# Run a single test class
./gradlew test --tests "com.example.climbingapi.ClimbingProjectApplicationTests"
```

The app runs on `http://localhost:8080`. Swagger UI is available at `http://localhost:8080/swagger-ui.html`.

## Integration Tests

Integration tests use [Testcontainers](https://testcontainers.com/) to spin up a real PostgreSQL 16
instance. No external database or env vars are required.

```bash
# Run all tests (unit + integration)
./gradlew test

# Run only integration tests
./gradlew test --tests "com.example.climbingapi.integration.*"
```

**Structure:** `src/test/kotlin/.../integration/IntegrationTestBase.kt` is the abstract base class
that starts a shared Postgres container (once per JVM) and truncates all tables before each test.
One `*ControllerIT.kt` file per controller covers happy-path CRUD, 404, 400, 409, and cascade behaviour.

**Design decisions:**
- `companion object @Container` + `@ServiceConnection` (Spring Boot 3.1+) — single container per JVM,
  datasource wired automatically, no `@DynamicPropertySource` needed.
- Explicit `TRUNCATE … RESTART IDENTITY CASCADE` in `@BeforeEach` instead of `@Transactional` rollback —
  MockMvc dispatches through `DispatcherServlet` which opens its own transactions.
- Tests seed their own minimal fixtures; Flyway seed data (V2, V3) is wiped by the truncation.
- CI no longer has a `services.postgres` block — Testcontainers pulls `postgres:16` from Docker Hub
  on the GitHub Actions runner (Docker is pre-installed on `ubuntu-latest`).

## Environment

Copy `.env` values as environment variables before running. The app reads the following from the environment (see `application.yaml`):

| Variable | Where to find it |
|----------|-----------------|
| `POSTGRES_DB` | `.env` |
| `SPRING_DATASOURCE_USERNAME` | `.env` |
| `SPRING_DATASOURCE_PASSWORD` | `.env` |
| `AUTH0_ISSUER_URI` | Auth0 dashboard → Applications → APIs → your API → Settings (e.g. `https://YOUR_TENANT.auth0.com/`) |
| `AUTH0_AUDIENCE` | Auth0 dashboard → Applications → APIs → your API → API Audience |
| `ALLOW_ORIGINS` | Production frontend URL for CORS (optional; localhost:5173 and localhost:8000 are always allowed) |
| `SPRING_PROFILES_ACTIVE` | Set to `prod` in production to suppress JDBC debug logging (`application-prod.yaml`) |
| `R2_ENDPOINT` | Cloudflare R2 S3 API endpoint (`https://<ACCOUNT_ID>.r2.cloudflarestorage.com`) |
| `R2_ACCESS_KEY_ID` | R2 API token access key (Cloudflare dashboard → R2 → Manage API Tokens) |
| `R2_SECRET_ACCESS_KEY` | R2 API token secret |
| `R2_BUCKET` | R2 bucket name for wall images |

```bash
export $(grep -v '^#' .env | xargs)
export AUTH0_ISSUER_URI=https://YOUR_TENANT.auth0.com/
export AUTH0_AUDIENCE=YOUR_API_IDENTIFIER
```

Requires **Java 21** (the Gradle toolchain will download it automatically if not present).

## Architecture

Kotlin + Spring Boot 3.5 REST API backed by **PostgreSQL 16**. Uses **Spring Data JDBC** (`JdbcTemplate`) with hand-written SQL — there is no JPA/ORM.

**Layer flow:** `Controller → Service → Repository`

- `controller/` — REST handlers. Delegates all logic to services and mappers; no business logic here.
- `service/` — Business logic. Throws `NotFoundException` when entities are missing.
- `repository/` — Raw SQL via `JdbcTemplate` with inline `RowMapper` lambdas. Uses `RETURNING` clauses on inserts to avoid a second query.
- `model/` — Plain Kotlin data classes (no annotations). `id` and `createdAt` are nullable since they are DB-assigned.
- `dto/` — Request/response classes. Requests use Bean Validation annotations (`@NotBlank`, `@Min`, `@Email`, etc.). Required fields are non-nullable; optional fields are `String?`/`Int?`. Response DTOs use non-nullable types for fields guaranteed by the DB schema.
- `mapper/` — Spring `@Component` classes that convert between `model` and `dto` types.
- `exception/` — `GlobalExceptionHandler` (`@RestControllerAdvice`) centralises error responses. All 404s come from `NotFoundException`.

## Implemented endpoints

| Method | Path | Notes |
|--------|------|-------|
| GET | `/health` | Unauthenticated liveness probe (Railway healthcheck) |
| GET | `/api/climbing-areas` | List all areas; supports `?page=0&size=20` (max 100) |
| GET | `/api/climbing-areas/{id}` | 404 if not found |
| GET | `/api/climbing-areas/{areaId}/walls` | 404 if area not found |
| POST | `/api/climbing-areas` | Returns 201 (admin only) |
| PUT | `/api/climbing-areas/{id}` | Full replace (admin only); 404 if not found |
| DELETE | `/api/climbing-areas/{id}` | 204 (admin only); cascades to walls, routes, ticks |
| GET | `/api/walls` | List all walls; supports `?page=0&size=20` (max 100) |
| GET | `/api/walls/{id}` | 404 if not found |
| POST | `/api/walls` | Returns 201; `areaId` required. Accepts `application/json`, or `multipart/form-data` with a JSON part `wall` + optional `image` file (admin only) |
| GET | `/api/walls/{wallId}/routes` | 404 if wall not found; retired routes hidden unless `?includeRetired=true` |
| PUT | `/api/walls/{id}` | Full replace; 404 if not found. Does not touch `image_key` |
| PUT | `/api/walls/{id}/image` | Admin only; `multipart/form-data` with an `image` file; uploads to R2, replaces old image; 404 if wall not found |
| POST | `/api/walls/backfill-images` | Admin only; generates missing optimized/thumbnail variants for existing wall images |
| DELETE | `/api/walls/{id}` | 204 (admin only); 404 if not found |
| DELETE | `/api/walls/{id}/image` | Admin only; clears the wall's image (all three keys) and deletes the objects; returns the wall; 404 if wall not found |
| POST | `/api/walls/{wallId}/photo-submissions` | Any signed-in climber; `multipart/form-data` with an `image` file (JPEG/PNG, max 5 MB) and `rightsConfirmed=true`; crag walls only (400 otherwise); 201 with the pending submission; 409 if the climber already has one waiting for this wall, or 10 in all |
| GET | `/api/photo-submissions/mine` | The caller's own submissions, newest first (max 50) |
| DELETE | `/api/photo-submissions/{id}` | 204; the climber withdraws their own pending submission and its object is deleted; 404 if not theirs; 409 if already reviewed |
| GET | `/api/photo-submissions` | Admin only; pending submissions, oldest first; `?page=0&size=20` (max 100) |
| POST | `/api/photo-submissions/{id}/approve` | Admin only; the photo becomes the wall's picture (replacing any) with `imageCredit` = the climber's display name; returns the wall; 409 if already reviewed |
| POST | `/api/photo-submissions/{id}/reject` | Admin only; deletes the photo object; returns the submission; 409 if already reviewed |
| GET | `/api/routes` | List all routes; supports `?page=0&size=20` (max 100); retired routes hidden unless `?includeRetired=true` |
| GET | `/api/routes/{id}` | 404 if not found |
| POST | `/api/routes` | Returns 201; validates wall exists |
| PUT | `/api/routes/{id}` | Full replace; validates wall exists; 404 if not found |
| DELETE | `/api/routes/{id}` | 204 (admin only); 404 if not found |
| PUT | `/api/routes/{id}/retired` | Body `{retired}`. Any user may retire a gym route; un-retire and crag routes are admin only (403) |
| GET | `/api/users` | Public profiles (`PublicUserResponse`: `id`, `displayName`); supports `?page=0&size=20` (max 100) and `?q=` display-name search (case-insensitive substring, trimmed, min 2 chars else 400). Hides users who blocked you |
| GET | `/api/users/{id}` | Public profile only, also for yourself; 404 if not found or they blocked you |
| GET | `/api/users/me` | Returns the authenticated user's own full profile (incl. email and `shareActivity`); the only read endpoint exposing `email`/`auth0Id`; 404 if not yet registered |
| POST | `/api/users/me` | Self-register: creates user from JWT claims (`sub` → auth0Id, `email` claim); body: `{displayName}`; returns 201 |
| PUT | `/api/users/me/sharing` | Body `{shareActivity}`; returns the full `UserResponse`. Never rewrites existing Sessions' `shared` value; 404 if not registered |
| PUT | `/api/users/me/following/{userId}` | Follow; 204, idempotent; 400 if yourself; 404 if user not found, they blocked you, or caller not registered |
| DELETE | `/api/users/me/following/{userId}` | Unfollow; 204, idempotent (also when not following) |
| GET | `/api/users/me/following` | `PagedResponse<PublicUserResponse>`, newest first. Lists exist only for yourself |
| GET | `/api/users/me/followers` | `PagedResponse<PublicUserResponse>`, newest first |
| DELETE | `/api/users/me/followers/{userId}` | Remove a Follower = Block them; also deletes their Kudos on your Sessions; 204, idempotent. The block is saved even if they don't follow you right now; 400 if yourself; 404 if user not found or caller not registered |
| PUT | `/api/users/{id}` | Full replace; 403 if not owner; 404 if not found |
| DELETE | `/api/users/{id}` | 204; 403 if not owner; 404 if not found. Also deletes the user's tick photos and pending photo submission objects |
| GET | `/api/users/{userId}/ticks` | List user's ticked routes; supports `?page=0&size=20` and `?areaType=crag\|gym`; 403 if not owner; 404 if user not found |
| POST | `/api/users/{userId}/ticks` | Returns 201; 403 if not owner; validates user + route exist. Body takes exactly one of `routeId` or `newRoute {wallId, grade, style, holdColor?, name?, gradeBand?}` (gym walls only, 400 otherwise), and an optional `tickedAt` (default now; a future time is taken as now) for ticks logged offline |
| GET | `/api/users/{userId}/ticks/{tickId}` | 403 if not owner; 404 if user or tick not found |
| PUT | `/api/users/{userId}/ticks/{tickId}` | Update style/rating/personalNote; 403 if not owner |
| PUT | `/api/users/{userId}/ticks/{tickId}/photo` | Add/replace the tick's photo; `multipart/form-data` with an `image` file (JPEG/PNG/WebP, max 5 MB); gym ticks only (400 otherwise); 403 if not owner |
| DELETE | `/api/users/{userId}/ticks/{tickId}/photo` | Removes the tick's photo and keeps the tick; returns the tick; 200 also when there was no photo; 403 if not owner |
| DELETE | `/api/users/{userId}/ticks/{tickId}` | 204; 403 if not owner; 404 if not found. Also deletes the tick's photo object |
| GET | `/api/feed` | `PagedResponse<SessionResponse>`: own Sessions (incl. hidden) + visible Sessions of climbers you follow, `last_tick_at DESC, id DESC`; supports `?page=0&size=20` |
| GET | `/api/activities/{id}` | One `SessionResponse`; 404 unless visible to you |
| PUT | `/api/activities/{id}/shared` | Body `{shared}`; owner only. 404 if not visible, 403 if visible but not yours. Allowed while the account setting is off |
| PUT | `/api/activities/{id}/kudos` | Give Kudos; 204, idempotent; 400 on your own Session; 404 if not visible |
| DELETE | `/api/activities/{id}/kudos` | Take back Kudos; 204, idempotent; 404 if not visible |
| GET | `/api/activities/{id}/kudos` | `PagedResponse<PublicUserResponse>` of givers, newest first; 404 if not visible |

All error responses share the shape: `{ timestamp, status, error, errorCode, message, path }`.

## Domain model

```
climbing_areas
    └── walls (FK: area_id, ON DELETE CASCADE)
            └── routes (FK: wall_id, ON DELETE CASCADE)

users
    ├── user_route_ticks (FK: user_id + route_id, ON DELETE CASCADE, UNIQUE per pair)
    ├── follows (FK: follower_id + followee_id → users, ON DELETE CASCADE, PK per pair; status active|blocked)
    └── activities (Sessions; FK: user_id, area_id → climbing_areas, ON DELETE CASCADE; UNIQUE user + area + day for type 'session')
            ├── user_route_ticks.activity_id (ON DELETE SET NULL)
            └── kudos (FK: activity_id, user_id → users, ON DELETE CASCADE, PK per pair)
```

All five domain types have a complete Controller/Service/Repository stack.

## Conventions

- Services trim `name` (and `grade` for routes) before persisting.
- Mappers only implement `toResponse()` — there is no `toModel()` direction.
- Unit tests for all 5 services use Mockito (`@ExtendWith(MockitoExtension::class)`) — no Spring context needed.
- All REST endpoints are prefixed with `/api`.
- All `/api/**` endpoints require a valid Auth0 JWT (`Authorization: Bearer <token>`). Returns 401 if missing, 403 if the caller is not the resource owner.
- Tick and user-write endpoints enforce ownership: the JWT `sub` claim must match `auth0_id` on the user record.
- Catalog writes (POST/PUT/DELETE on `/api/climbing-areas`, `/api/walls`, `/api/routes`) require the `admin` role, with one exception: `PUT /api/routes/{id}/retired` is open to any authenticated user and `RouteService.setRetired` enforces the gym-only rule. Roles come from the `https://climbing-api/roles` JWT claim (set by an Auth0 post-login Action) and are mapped to `ROLE_admin` in `SecurityConfig.kt`. Reads of these resources, and own-resource tick/user writes, need only authentication. The role check runs in the security filter *before* controller validation, so a non-admin write returns 403 (never 400).
- Multi-step service methods (e.g. validate → insert) are annotated `@Transactional`.
- List endpoints return `PagedResponse<T>` with `data`, `page`, `pageSize`, `total` fields. Size is clamped to max 100 in the service layer.

## Database migrations

Flyway migrations live in `src/main/resources/db/migration/`. New migrations must follow the `V{n}__{description}.sql` naming convention and are applied automatically on startup.

| File | Purpose |
|------|---------|
| `V1__create_tables.sql` | Full schema (all 5 tables) |
| `V2__schema_improvements.sql` | NOT NULL on FK cols, UNIQUE on email + ticks, CASCADE deletes, FK indexes, lat/lng precision |
| `V3__add_auth0_id.sql` | Add nullable `auth0_id VARCHAR(128)` + unique constraint + index to `users` table |
| `V4__widen_description_columns.sql` | Widen `walls.description` and `walls.approach_info` to `TEXT` |
| `V5__add_wall_image_key.sql` | Add nullable `image_key VARCHAR(512)` to `walls` (R2 object key for the wall image) |
| `V6__add_wall_image_variants.sql` | Add `optimized_key` and `thumbnail_key` to `walls` (resized image variants) |
| `V7__climbing_gyms.sql` | `climbing_areas.type` (crag\|gym); `routes.hold_color`, `retired_at`, `created_by`; `routes.style` constrained to sport/trad/boulder/toprope/speed |
| `V8__add_tick_photo_key.sql` | Add nullable `photo_key VARCHAR(512)` to `user_route_ticks` (R2 object key for a gym tick's photo) |
| `V9__add_route_grade_band.sql` | Add nullable `grade_band VARCHAR(30)` to `routes` (gym grade colour, e.g. `Yellow`) |
| `V10__follows.sql` | `follows (follower_id, followee_id, created_at)`; PK on the pair, no self-follow, CASCADE from `users` |
| `V11__sessions_and_sharing.sql` | `users.share_activity` (false for existing rows, default true); `activities` table (Sessions); `user_route_ticks.activity_id` (no backfill) |
| `V12__kudos.sql` | `kudos (activity_id, user_id, created_at)`; PK on the pair, CASCADE from `activities` and `users` |
| `V13__follow_blocks.sql` | `follows.status` (`active`\|`blocked`, default `active`); a Block is a row from the blocked climber to the blocker with `status = 'blocked'` |
| `V14__wall_photo_submissions.sql` | `wall_photo_submissions` (pending\|approved\|rejected, `rights_confirmed_at`, one pending per climber per wall); `walls.image_credit` |
| `V15__widen_personal_note.sql` | Widen `user_route_ticks.personal_note` to `TEXT` (matches 500-char DTO limit) |

## Wall images

Wall photos are stored in **Cloudflare R2** (S3-compatible), not in Postgres. The wall row holds only
the R2 **object key** (`walls.image_key`); read responses expose a short-lived **presigned GET URL** as
`WallResponse.imageUrl` (built in `WallMapper` via `StorageService.presignGet`). Uploads (multipart `POST
/api/walls` and `PUT /api/walls/{id}/image`) are admin-only, accept JPEG/PNG/WebP up to 5 MB, and replace
the previous object best-effort. `StorageService` is the storage port; `R2StorageService` is the AWS SDK v2
implementation, wired in `config/StorageConfig.kt` from `config/R2Properties.kt` (`storage.r2.*`).

**Tick photos** (gym ticks only, so climbers remember a route after it's reset) use the same storage under the
`ticks/` key prefix (`StorageService.upload(…, prefix)`; wall keys stay under `walls/`). `TickService.replacePhoto`
keeps only the resized JPEG from `ImageVariantService` — no original or thumbnail — so stored photos stay small
even if a client skips its own compression. `user_route_ticks.photo_key` holds the key; `TickResponse.photoUrl` is
the presigned URL. Deleting a tick or its user deletes its photo object; cascade deletes (route/wall) do not.

**Photo Submissions** (`WallPhotoSubmissionService`, crag walls only): any climber can send in a picture of a crag wall, and
an admin approves or rejects it. The climber must send `rightsConfirmed=true` (they took it and it may be shown with their name);
the time is kept in `rights_confirmed_at`. Only the re-encoded JPEG is stored, under `submissions/`, so EXIF (GPS, camera) never
reaches storage; WebP is refused because `ImageVariantService` can't re-encode it. A pending submission is never part of
`WallResponse`. Approving copies it into the wall's three keys through `WallService.replaceImageFromSubmission` and sets
`walls.image_credit` to the climber's display name (`WallResponse.imageCredit`); an admin's own upload or delete clears the credit.
Approved and rejected rows keep their consent record with `photo_key = NULL`. Review locks the row (`FOR UPDATE OF s`), so a photo
can't be reviewed twice. Deleting a user deletes their pending submission objects (approved wall images stay on the wall); wall cascade deletes leave the object behind, like tick photos.

## Climbing gyms

A gym is a `climbing_areas` row with `type = 'gym'`; its walls are admin-created sectors. Gym routes rotate
often, so regular users can create one inline while ticking (`newRoute` on the tick request; `created_by` records
who) and anyone can retire one. Routes are **retired** (`retired_at`), never deleted on rotation, so ticks and
history survive — retired routes are hidden from route lists and area route counts but still resolvable by id.

Gyms that grade by colour ranges (Yellow = 5+ to 6) store the colour in `routes.grade_band`, set only by `newRoute`
on a tick. `routes.grade` is always the exact grade, so sorting and clients that ignore the band keep working.
`PUT /api/routes/{id}` leaves `grade_band` alone. Band definitions live in climbing-mobile's `grades.json`.

## Following feed

Public profiles (#77), Follows (#78, `FollowController`/`FollowService`), Sessions + the Sharing setting (#79), the Feed
(#80, `ActivityController`/`ActivityService`), Kudos (#81) and Block (#82) are built.

`TickService.create` upserts the Tick's Session (`ActivityRepository.upsertSession`): same user, the route's area, and the
`ticked_at` day in `Europe/Oslo` (`TickService.sessionDate`). Clients that log offline send `tickedAt`, so a Tick uploaded
the next morning still joins the day it was climbed. A new Session snapshots `users.share_activity` into `shared`;
later Ticks only bump `last_tick_at`. Deleting a Tick deletes its Session if empty, else recomputes `last_tick_at`
(`ActivityRepository.deleteOrRefreshSessions`). Route and wall deletes cascade Ticks in the DB, so `RouteService.delete`
and `WallService.delete` collect the affected Session ids first and run the same clean-up afterwards.
Ticks from before the Feed have `activity_id = NULL`. `TickResponse.activityId` names the Tick's Session, so a client can open it from its own logbook.

**Visibility rule** (ADR-0002): a Session is visible if you own it, or you follow its climber and both their `share_activity`
and the Session's `shared` are true. It is written once, as `visibleToViewer` in `ActivityRepository`, and used by the Feed and
by `ActivityService.requireVisible`. Anything not visible is a 404, never a 403. `SessionResponse` must never carry a Personal Note,
and tick photos are private: `ActivityService.withTicks` drops `photoUrl` unless the viewer owns the Session.
Kudos endpoints use the same rule; `kudosCount` and `hasGivenKudos` are subqueries in the Session select, so the Feed stays one query.
Hiding a Session keeps its Kudos; deleting a Session (its last Tick) deletes them by cascade.

**Block** (#82): `DELETE /api/users/me/followers/{id}` upserts a `follows` row with `status = 'blocked'` (follower = the blocked
climber, followee = the blocker), also when they don't follow right now, and deletes their Kudos on the blocker's Sessions. Every
query that reads `follows` as a Follow must filter `status = 'active'`; `unfollow` only deletes active rows, so a blocked climber
can't clear the block. Anything that lists or looks up users for a viewer (search, `GET /api/users/{id}`, Kudos givers, the
Followers list) hides blockers with `notBlockingViewer` in `repository/BlockFilter.kt`; `FollowService.follow` uses the same
lookup, so re-following is a 404. `kudosCount` still counts every Kudos. Giving Kudos is one `INSERT … SELECT` that share-locks the
Follow (`ActivityRepository.giveKudos`), so it can't race a Block. One-way: the blocker's own row toward the blocked climber is
unaffected. No unblock endpoint.

Terms are defined in `CONTEXT.md` (Session, Follow, Block, Kudos, Sharing), and
the key decisions are in `docs/adr/0001-sessions-are-the-feed-unit.md`, `docs/adr/0002-sharing-snapshot-with-master-switch.md`
and `docs/adr/0003-follows-without-approval-blocking-deferred.md`. Read them before working on follows, the feed, or kudos.
The work is split into GitHub issues under the tracking issue #83.

## Related projects

- **climbing-web** — companion frontend at https://github.com/585011/climbing-web.
  CORS is configured in `SecurityConfig.kt` for this frontend. API changes that affect the contract should be coordinated with that repo.
- **climbing-mobile** — iOS app (iOS only for now), repo `585011/climbing-mobile`. The repo is **private**: never link to it
  in docs, PRs or issues. It uses the same Auth0 tenant and endpoints as the web client; native requests don't
  go through CORS. API contract changes must be coordinated with both clients.

## Code guidelines
Behavioral guidelines to reduce common LLM coding mistakes. Merge with project-specific instructions as needed.

**Tradeoff:** These guidelines bias toward caution over speed. For trivial tasks, use judgment.

### 1. Think Before Coding

**Don't assume. Don't hide confusion. Surface tradeoffs.**

Before implementing:
- State your assumptions explicitly. If uncertain, ask.
- If multiple interpretations exist, present them - don't pick silently.
- If a simpler approach exists, say so. Push back when warranted.
- If something is unclear, stop. Name what's confusing. Ask.

### 2. Simplicity First

**Minimum code that solves the problem. Nothing speculative.**

- No features beyond what was asked.
- No abstractions for single-use code.
- No "flexibility" or "configurability" that wasn't requested.
- No error handling for impossible scenarios.
- If you write 200 lines and it could be 50, rewrite it.

Ask yourself: "Would a senior engineer say this is overcomplicated?" If yes, simplify.

### 3. Surgical Changes

**Touch only what you must. Clean up only your own mess.**

When editing existing code:
- Don't "improve" adjacent code, comments, or formatting.
- Don't refactor things that aren't broken.
- Match existing style, even if you'd do it differently.
- If you notice unrelated dead code, mention it - don't delete it.

When your changes create orphans:
- Remove imports/variables/functions that YOUR changes made unused.
- Don't remove pre-existing dead code unless asked.

The test: Every changed line should trace directly to the user's request.

### 4. Goal-Driven Execution

**Define success criteria. Loop until verified.**

Transform tasks into verifiable goals:
- "Add validation" → "Write tests for invalid inputs, then make them pass"
- "Fix the bug" → "Write a test that reproduces it, then make it pass"
- "Refactor X" → "Ensure tests pass before and after"

For multi-step tasks, state a brief plan:
```
1. [Step] → verify: [check]
2. [Step] → verify: [check]
3. [Step] → verify: [check]
```

Strong success criteria let you loop independently. Weak criteria ("make it work") require constant clarification.

---

**These guidelines are working if:** fewer unnecessary changes in diffs, fewer rewrites due to overcomplication, and clarifying questions come before implementation rather than after mistakes.

## Agent skills

### Issue tracker

Issues live in GitHub Issues on `585011/climbing-api` (via `gh` CLI). See `docs/agents/issue-tracker.md`.

### Triage labels

Default five canonical labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `CONTEXT.md` + `docs/adr/` at repo root. See `docs/agents/domain.md`.
