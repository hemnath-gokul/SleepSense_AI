# SleepSense API — Spring Boot backend

Java 21 / Spring Boot 3.5.3 rebuild of the legacy Express API. Phase 3 delivered
**drop-in parity** for the existing frontend and ML service. Phase 4 adds the
JWT-protected `/api/v1` history API, an idempotent `files → analyses` backfill,
and a typed ML client with retries and circuit breaking.

Docker Compose runs this API by default. The legacy Node backend in
`../backend/` only starts with the `legacy` compose profile.

---

## Requirements

| Tool | Version |
| --- | --- |
| JDK | 21+ |
| Maven | 3.9+ |
| MongoDB | 6.x/7.x or MongoDB Atlas (`sleepdb`) |
| Docker | optional, for image builds and Testcontainers |

## Quick start

```bash
cd backend-java
cp .env.example .env          # optional; values are read from the environment
mvn spring-boot:run
```

The API listens on `http://localhost:2000` by default. Set `PORT` to override.
`/health` returns `200 {"status":"ok","db":"connected"}` when MongoDB answers,
otherwise `503 {"status":"degraded","db":"disconnected"}`. The Mongo client is
capped at a 3 second server-selection timeout so cold or unreachable databases
fail fast instead of hanging the frontend health poll.

Useful commands:

```bash
mvn -B test                   # unit tests; Testcontainers IT skips without Docker
mvn -B verify                 # full build + tests
mvn spring-boot:run -Dspring-boot.run.profiles=dev
mvn -B -DskipTests package    # executable jar in target/
```

## Configuration

All configuration is environment driven; no secrets are committed.

| Variable | Default | Purpose |
| --- | --- | --- |
| `PORT` | `2000` | HTTP port (honours Render/Railway/Fly `PORT`) |
| `MONGO_URI` | `mongodb://localhost:27017/sleepdb` | MongoDB / Atlas connection string |
| `ALLOWED_ORIGINS` | `*` | Comma-separated CORS allowlist, or `*` locally |
| `UPLOAD_DIR` | `uploads` | Directory for uploaded recordings |
| `JWT_SECRET` | empty | HMAC key for `/api/v1` tokens; **set this in every deployed environment** |
| `JWT_ISSUER` | `sleepsense` | `iss` claim value accepted by the token decoder |
| `JWT_TTL_SECONDS` | `3600` | Access-token lifetime, also returned as `expiresIn` |
| `JWT_CLOCK_SKEW_SECONDS` | `30` | Allowed clock drift when validating `exp`/`nbf` |
| `ANALYSIS_BACKFILL_ON_STARTUP` | `false` | Create missing `analyses` for owned recordings at boot |
| `DELETION_RECOVERY_ENABLED` | `false` | Finish interrupted recording deletions in the background |
| `UNSAVED_UPLOAD_CLEANUP_ENABLED` | `false` | Remove uploads that were never saved |
| `UNSAVED_UPLOAD_EXPIRE_AFTER` | `24h` | Age at which an unsaved upload expires (at least `1h`) |
| `MIGRATE_PLAINTEXT_PASSWORDS` | `false` | Re-hash legacy plaintext passwords on successful login |
| `AUTH_RATE_LIMIT` | `10` | Login/register/token requests per client per minute (`0` disables) |
| `UPLOAD_RATE_LIMIT` | `20` | Uploads and v1 ingests per client per minute (`0` disables) |
| `ML_API_URL` | `http://localhost:8000` | ML service base URL |
| `ML_CONNECT_TIMEOUT_MS` | `5000` | ML connect timeout |
| `ML_READ_TIMEOUT_MS` | `120000` | ML read timeout |
| `SPRING_PROFILES_ACTIVE` | none | `dev` or `prod` |

`application-dev.yml` enables debug logging for `com.sleepsense`. `application-prod.yml`
sets root logging to `WARN` and enables forwarded-header handling for reverse proxies.

## Legacy API parity

`/health`, `/user/register` and `/user/login` are public. Every other route
needs `Authorization: Bearer <token>` and returns `401` without it. There is no
setting that opens them.

The token decides whose data is used. A `userId` or `userID` in the body is
optional and is never used to select data; naming another user returns `404`.

| Method | Route | Success | Body |
| --- | --- | --- | --- |
| `GET` | `/health` | `200` / `503` | `{ "status": "ok\|degraded", "db": "connected\|disconnected" }` |
| `POST` | `/user/register` | `201` | `{ "message": "User registered successfully", "user": { "_id", "name", "email", "files": [] } }` |
| `POST` | `/user/login` | `200` | `{ "message": "Login successful", "user": { ... } }` |
| `POST` | `/user/getUser` | `200` | `{ "user": { "_id", "name", "email", "files": [File] } }` |
| `POST` | `/upload` | `200` | `{ "storageKey": "3f0c…-9a41.edf" }` |
| `POST` | `/files/create` | `201` | `{ "message": "File uploaded successfully", "file": File }` |
| `POST` | `/files/delete` | `200` | `{ "message": "File deleted successfully" }` |

`File` keeps the Mongoose shape:

```json
{
  "_id": "507f1f77bcf86cd799439012",
  "path": "3f0c…-9a41.edf",
  "report": "…",
  "predictions": [0, 2, 2, 3],
  "sleepRating": "3.2",
  "createdAt": "2026-01-01T00:00:00.000Z",
  "updatedAt": "2026-01-01T00:00:00.000Z"
}
```

MongoDB collections are unchanged: `users` (`name`, `email`, `password`,
`files[]`) and `files` (`path`, `report`, `predictions[]`, `sleepRating`,
`createdAt`, `updatedAt`). ObjectIds are serialized as 24-character hex strings.


### Recording ownership

| Field in `files` | Meaning |
| --- | --- |
| `ownerId` | User who uploaded it, taken from the token |
| `status` | `PENDING` (uploaded, not saved), `ACTIVE`, `QUARANTINED` or `DELETING` |
| `storageKey` | Random file name; pass it as `path` to `/files/create` |

Only `ACTIVE` recordings are served, and only to their owner. `/files/create`
accepts the caller's own pending upload, once. Analyses follow the same rule as
their recording.

`GET /api/v1/recordings/{id}/file` returns the original file to its owner as an
attachment with `Cache-Control: no-store`. Recordings have no public URL. Files
are stored under random names and are never overwritten; a missing file, or
anything that is not a regular file inside `UPLOAD_DIR`, returns `404`. Do not
point `UPLOAD_DIR` at a folder that a web server publishes.

### Deleting a recording

`POST /files/delete` first marks the recording `DELETING`, which hides it and its
analysis and erases its report. It then removes the file, the analysis, the
user's reference and, last, the record. Every step can be repeated.

| Result | Meaning |
| --- | --- |
| `200` | Everything was removed |
| `404` | Not the caller's recording, or already deleted |
| `409` | Another record or user refers to it, or its path is outside `UPLOAD_DIR`. Nothing is removed |
| `503` | Hidden, but a step failed. Send the request again |

`GET /api/v1/recordings/unfinished-deletions` lists the caller's deletions that
are still running or stopped after a `503`, so the app can offer a retry. It
returns only `id`, `createdAt` and `deletionRequestedAt`.

With `DELETION_RECOVERY_ENABLED=true`, a job retries interrupted deletions every
10 minutes: up to 50 recordings per run and 5 attempts each. It only touches
deletions that an owner or the cleanup below started. After 5 attempts it logs an error and leaves the
recording hidden for a manual check.

### Uploads that are never saved

With `UNSAVED_UPLOAD_CLEANUP_ENABLED=true`, a job runs every 10 minutes and
removes up to 50 `PENDING` uploads older than `UNSAVED_UPLOAD_EXPIRE_AFTER`. It
uses the deletion steps above and finishes its own interrupted work. Saving and
cleanup cannot both take the same upload; saving one that has been removed
returns `404`. An expired upload whose file is shared or outside `UPLOAD_DIR`
becomes `QUARANTINED` and its file is kept.

**Upgrading:** recordings saved before these fields existed have no owner, so
they are hidden from everyone until their ownership is reviewed. They are not
changed or deleted, and a user's `files[]` list is not treated as proof.

### Migrating older recordings

`OwnershipMigrationTool` is run by hand and never by the application. Stop the
application first, and use the same `UPLOAD_DIR` it uses. Without a command, the
tool only reads and reports.

```powershell
$env:MIGRATION_MONGO_URI = "mongodb://HOST:PORT/DATABASE"
$tool = "-Dloader.main=com.sleepsense.migration.OwnershipMigrationTool", "-cp", "target/sleepsense-api-0.1.0.jar", "org.springframework.boot.loader.launch.PropertiesLauncher"
java $tool dry-run --uploads=DIR --report=PRIVATE_DIR/report.tsv
java $tool backup --uploads=DIR --backup=PRIVATE_DIR/files-backup.jsonl
java $tool apply --uploads=DIR --backup=PRIVATE_DIR/files-backup.jsonl --approve=PLAN_ID
java $tool rollback --uploads=DIR --approve=PLAN_ID
```

A recording gets an owner only if exactly one user lists it, no analysis or
recorded owner names someone else, no other record uses its file, and the file is
in the upload folder. Everything else is quarantined, and no file is changed or
deleted. Files without a record are only reported.

- `--accept-user-lists` is needed before any owner is assigned. The old API let
  anyone write to a user's list unless `LEGACY_AUTH_REQUIRED` was on, and a forged
  entry can look genuine. Use it only if you know how the data was made.
- `--former-uploads=DIR` names an earlier location of the same folder, such as
  `/app/uploads`.
- `apply` needs a backup identical to the current records and the plan id from the
  dry run you reviewed, with the same settings. If the data changes, the id does too.
- After an interruption, run the same `apply` or `rollback` again with the same settings.
  Other settings are refused.
- `rollback` leaves alone any record whose owner, status or file changed since.
- The backup covers only the `files` collection, the only existing data the tool
  changes. It holds reports, so keep PRIVATE_DIR outside the project. Back up the whole database and
  the upload folder separately.

### Error responses

Legacy `message` values are preserved exactly:

| Case | Status | `message` |
| --- | --- | --- |
| Register missing fields | `400` | `All fields are required` |
| Duplicate email | `400` | `User already exists` |
| Login missing fields | `400` | `Email and password are required` |
| Bad credentials | `400` | `Invalid credentials` |
| Missing or invalid token | `401` | `Unauthorized` |
| Unknown user | `404` | `User not found` |
| File create missing fields | `400` | `All fields are required` |
| File create invalid `predictions` | `400` | `Invalid predictions` |
| File delete missing fields | `400` | `User ID and File ID are required` |
| File that is unknown, unavailable or owned by another user | `404` | `File not found` |
| Rate limited | `429` | `Too many requests. Please try again later.` |
| Upload too large | `413` | `File too large. Maximum upload size is 250 MB.` |
| Unexpected failure | `500` | `Server error` |

The body is uniform and additive:

```json
{
  "message": "User already exists",
  "status": 400,
  "path": "/user/register",
  "requestId": "e071a1f0-5bf7-4c4f-8887-18f31215a626",
  "timestamp": "2026-01-01T00:00:00Z"
}
```

Every response carries `X-Request-Id`; logs include the same id in the MDC.

### Intentional, documented deviations

These do not break the frontend but are safer than the Node service:

1. **Password hashes are never returned.** Legacy responses included the stored
   password field; the Java API omits it from `user`. New registrations are
   always BCrypt hashed.
2. **Invalid ObjectIds return `404`** (`User not found` / `File not found`)
   instead of a Mongoose `CastError` surfacing as `500`.
3. **Uploads are extension-sanitized and capped at 250 MB** per file / 251 MB
   per request.
4. **Rate limits, security headers, and request ids** are applied to legacy
   routes as well.
5. **Error payloads add `status`, `path`, `requestId`, and `timestamp`**; the
   legacy `message` is unchanged.
6. **Timestamps are truncated to millisecond precision**, matching BSON dates.

## JWT API (`/api/v1`)

Legacy routes above stay unauthenticated. The `/api/v1` surface is the durable,
owner-scoped API used by the new history and ingest flows.

### Issue a token

```http
POST /api/v1/auth/token
Content-Type: application/json

{ "email": "ada@example.com", "password": "…" }
```

```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9…",
  "tokenType": "Bearer",
  "expiresIn": 3600,
  "user": { "_id": "507f…", "name": "Ada", "email": "ada@example.com" }
}
```

Credentials are checked with the same policy as legacy `/user/login`, so
`400 {"message":"Invalid credentials"}` is returned for a bad email/password and
missing fields keep the legacy message. Tokens are HS256, `sub` is the user
ObjectId, and `name`/`email` are carried as claims. `JWT_SECRET` is normalised
with SHA-256 to a 256-bit key. If it is blank the service starts with an
ephemeral random key and logs a warning: tokens then stop working after a
restart, so always set a real secret outside local development.

Send the token as `Authorization: Bearer <token>`. Missing, expired, or invalid
tokens return `401 {"message":"Unauthorized"}`.

### List analyses

```http
GET /api/v1/analyses?page=0&size=20
Authorization: Bearer …
```

`page` must be `>= 0`; `size` must be between `1` and `100`. The response is a
stable envelope, newest first, scoped to the token subject:

```json
{
  "content": [
    {
      "id": "507f…",
      "recordingId": "507f…",
      "fileName": "1712345678901.edf",
      "filePath": "1712345678901.edf",
      "totalEpochs": 960,
      "durationSeconds": 2880,
      "sleepRating": "7.5",
      "sleepEfficiencyPercent": 91.2,
      "labelFrequency": { "Wake": 4.2, "N2": 21.5 },
      "modelVersion": "cnn-lstm-v2",
      "source": "ml",
      "hasReport": true,
      "createdAt": "2026-01-01T00:00:00Z",
      "updatedAt": "2026-01-01T00:00:00Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

Prediction arrays are intentionally excluded from the list so overnight
recordings do not bloat a history page.

### Fetch one analysis

```http
GET /api/v1/analyses/{id}
Authorization: Bearer …
```

Returns the summary fields plus `report`, `predictions[]`,
`labeledPredictions[{ "Label": "N2" }]`, and a
recomputed `metrics` object:

- `totalDurationSeconds` (30-second model epochs)
- `aasmEpochCount` (one model epoch per 30-second AASM epoch)
- `stageDurationsSeconds` / `stagePercentages` for Wake, N1, N2, N3, REM
- `sleepTimeSeconds`, `sleepEfficiencyPercent`
- `sleepOnsetLatencySeconds`, `remLatencySeconds`, `awakenings`,
  `stageTransitions`

Every metric is derived from the stored prediction list, so it is reproducible
and never trusted from the client. Another user's id, a malformed id, or an
unknown id returns `404 {"message":"Analysis not found"}`.

### Upload, run inference, and persist

```http
POST /api/v1/analyses?generateReport=true
Authorization: Bearer …
Content-Type: multipart/form-data

file=@night.edf
```

`generateReport` defaults to `false`. The service stores the upload, checks
`/health` on the ML service, fetches predictions with `/predict`, optionally
calls `/generate_sleep_report`, then saves both the legacy `files` document
(predictions included) and the v1 `analyses` document before returning `201` with
the detail payload. If any stage fails the uploaded file is deleted again, so a
rejected recording does not leak disk space.

| Failure | Status | `message` |
| --- | --- | --- |
| Missing/empty file | `400` | `No file uploaded` |
| ML rejects the recording (4xx) | `422` | `Recording could not be analyzed` |
| ML unavailable / 5xx | `502` | `Analysis service unavailable` |
| Report generation fails | `502` | `Report generation unavailable` |

The ML client pages `/predict` in blocks of 2,000 epochs and skips the huge
`samples` array. Transient failures and 5xx responses are retried three times
with exponential backoff through Resilience4j; 4xx rejections are not retried.
Report generation is deliberately **not** retried because Gemini calls are
billed and an ambiguous timeout must not duplicate a generation; the circuit
breaker still protects the dependency.

### Backfill

History is populated lazily: the first list/detail call for a user copies their
own `ACTIVE` recordings that have no matching `analyses` row. An optional startup
scan (`ANALYSIS_BACKFILL_ON_STARTUP`, off by default) does the same for every
user. Neither assigns owners. The unique
`(userId, recordingId)` index makes it idempotent, and repeated reads never
duplicate rows. Backfilled rows use `source: "legacy-backfill"`; uploaded rows
use `source: "ml"`.

The frontend now sends `predictions` to `/files/create`. Recordings saved before
that change have empty `predictions`, so their backfilled metrics stay empty.

## Password migration

Existing users may still have plaintext passwords in MongoDB. Login accepts
them for parity:

- stored value starts with `$2a$`/`$2b$`/`$2y$` → BCrypt verification;
- otherwise → plaintext comparison;
- if `MIGRATE_PLAINTEXT_PASSWORDS=true` and the plaintext matched, the password
  is re-hashed with BCrypt and saved.

Compose enables the flag. The current Node backend also reads and writes BCrypt,
so either can read these passwords; keep the flag **false** only while an older Node
deployment (before BCrypt support) still serves traffic.

## Security posture

- Stateless Spring Security chain, CSRF disabled (token-based API), CORS from
  `ALLOWED_ORIGINS`.
- BCrypt password hashing.
- HS256 JWT bearer tokens for `/api/v1`; `sub` is the user ObjectId, so every
  analysis query is scoped by the token and never by a client-supplied user id.
- Method-level authorization (`@PreAuthorize`) on the analyses controller.
- Security headers: `X-Content-Type-Options`, `X-Frame-Options: DENY`,
  `Referrer-Policy: no-referrer`, `Permissions-Policy`, HSTS over HTTPS.
- Per-client Bucket4j limits on `/user/login`, `/user/register`,
  `/api/v1/auth/token`, `/upload`, and `POST /api/v1/analyses`.
- Multipart limits and filename sanitization; files are stored under a random
  timestamp name, never the client path.
- Request-id correlation in responses and logs; no secrets, passwords, or token
  values are logged.
- Actuator exposes only `health` and `info`.
- Legacy `/user/getUser` remains unauthenticated for parity and is therefore
  only as private as the ObjectId. The JWT-protected `/api/v1` surface is the
  durable fix.

## OpenAPI / Swagger

- OpenAPI JSON: `http://localhost:2000/v3/api-docs`
- Swagger UI: `http://localhost:2000/swagger-ui.html`
- Actuator health: `http://localhost:2000/actuator/health`

The document declares a `bearerAuth` HTTP bearer scheme. Use **Authorize** in
Swagger UI with a token from `POST /api/v1/auth/token` to call any
route other than health, registration and login.

## Docker

```bash
docker build -t sleepsense-api backend-java
docker run --rm -p 2000:2000 \
  -e MONGO_URI="mongodb+srv://…" \
  -e ALLOWED_ORIGINS="https://app.example.com" \
  -e JWT_SECRET="$(openssl rand -base64 48)" \
  -v sleepsense-uploads:/app/uploads \
  sleepsense-api
```

The image is multi-stage (Maven → Temurin 21 JRE), runs as a non-root `app`
user, honours `$PORT`, and sizes the JVM for small instances with
`-XX:MaxRAMPercentage=75 -XX:+UseSerialGC`.

The root `docker-compose.yml` runs this API on port 2000 by default and needs
`JWT_SECRET` in the root `.env`:

```bash
docker compose up --build
# Java API: http://localhost:2000
# Also start the legacy Node API on port 2001:
docker compose --profile legacy up --build
```

It shares `./backend/uploads` with the ML container. The legacy Node API has no
access to that folder or this database, listens on localhost only, and answers
`410` on every recording route because it cannot check who is calling.

### Deployment notes

- Render/Railway/Fly: build from `backend-java/Dockerfile`, set `MONGO_URI`,
  `ALLOWED_ORIGINS`, `JWT_SECRET`; attach a persistent volume for `UPLOAD_DIR`.
  `JWT_ISSUER` and `JWT_TTL_SECONDS` are optional overrides.
- Point the platform health check at `/health` (it returns `503` while Mongo is
  unavailable, so the platform does not route traffic too early).
- Set `SPRING_PROFILES_ACTIVE=prod` in production.
- Atlas: allow the platform egress IPs and use a least-privilege database user.

## Tests

```bash
mvn -B test
```

- Controller contract tests (standalone MockMvc) cover status codes and payload
  shapes for every legacy route.
- Service tests cover BCrypt registration, duplicate handling, plaintext
  compatibility, opt-in migration, and ordered file population.
- `RateLimitFilterTest` covers per-client buckets, upload budgets, and the
  disabled path.
- `JwtTokenServiceTest` verifies claims, lifetime, expiry, secret mismatch, and
  issuer mismatch.
- `AnalysisControllerTest` and `SleepMetricsCalculatorTest` cover owner-scoped
  reads, paging validation, detail shape, and AASM metric arithmetic.
- `AnalysisBackfillServiceTest` covers idempotency and malformed/foreign rows.
- `MlClientTest` uses WireMock for health, paging, sample skipping, report
  generation, non-retried 4xx, and 5xx mapping.
- `LegacyParityIntegrationTest` and `AnalysisIntegrationTest` run the full
  register → login → upload → create → delete → health and JWT →
  backfill → isolation flows against a real MongoDB.
- `RecordingOwnershipIntegrationTest` has User B try every route to User A's
  recording, and checks ownerless, pending, quarantined and deleting records.

The integration tests use a disposable Testcontainers database and are skipped
without Docker. To run them without Docker, start an empty throwaway `mongod` and
set `SLEEPSENSE_TEST_MONGO_URI=mongodb://127.0.0.1:<port>`. Port 27017 and
non-local servers are refused.

CI runs the full `mvn -B verify`.

CI: `.github/workflows/backend-java.yml` runs `mvn verify` and builds the image
on pull requests that touch `backend-java/**`.

## Project layout

```
com.sleepsense
├── SleepSenseApplication
├── auth/          PasswordService (BCrypt + opt-in migration), JWT token service/controller
├── user/          UserDocument, repository, service, legacy controller, DTOs
├── files/         FileDocument, repository, file CRUD, upload, DTOs
├── analysis/      /api/v1 analyses, backfill, metrics, DTOs, ML client + DTOs
└── common/        config, errors, request-id / rate-limit filters, health
```

## Phase 4 checklist

- [x] JWT issue/verify (`JWT_SECRET`) and stateless authentication filter
- [x] `POST /api/v1/auth/token`
- [x] `GET /api/v1/analyses?page=&size=` (paginated, owner-scoped)
- [x] `GET /api/v1/analyses/{id}` (owner-scoped)
- [x] `GET /api/v1/recordings/{id}/file` (owner-scoped download)
- [x] `GET /api/v1/recordings/unfinished-deletions` (owner-scoped)
- [x] `POST /api/v1/analyses` (multipart ingest through the ML service)
- [x] Idempotent `files → analyses` backfill (lazy + optional startup scan)
- [x] Method-level authorization and OpenAPI security scheme
- [x] Typed ML client (timeouts, retries, Resilience4j, WireMock tests)
- [x] Persist predictions, metrics, report, model version, timestamps

Verified live on a local MongoDB: token issue (`expiresIn=3600`), unsupported
pagination (`400`), missing/invalid tokens (`401`), cross-user isolation (`0`
rows and `404` detail), idempotent backfill, an ingest through a stub ML service
(`201`, `source: "ml"`, predictions/report/metrics stored in both `files` and
`analyses`), and failure cleanup (`422` for 4xx, `502` for ML/report failures,
no orphaned uploads or analyses).
