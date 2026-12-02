# Hello Butler development

This guide specifies the rebuild’s Windows development setup. The commands are the target workflow once [Project Foundation](project_design/implementation/00_PROJECT_FOUNDATION.md) has been implemented. Use a separate database, Compose project and Android debug identity from any running installation. Complete implementation and functional verification locally. The [production deployment phase](DEPLOYMENT.md) will finalize rollout configuration, signing and publication afterward.

## Prerequisites

Install Docker Desktop with Compose, Python 3.12+, `uv`, Android Studio, JDK 17, Android SDK Platform 35, Build Tools 35.0.0, platform-tools and an emulator. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the Android SDK and make `adb` available on PATH. Use the checked-in Gradle wrapper. Node 24+ and pnpm are needed only for Showcase and Admin work.

## Configuration contract

Use root `.env.example` as a template of names and placeholders. Copy it to a private `.env.dev` for local development. The operator-managed `.env.production` described in [Deployment](DEPLOYMENT.md) belongs to the future deployment phase. The Compose `--env-file` controls interpolation. A container receives variables only through its declared environment or env-file settings. Uvicorn uses the appropriate explicit env file. A rebuild must validate the active environment and refuse missing required values or ambiguous database targeting.

| Owner and variables | Required and defaults |
|---|---|
| Backend: `LOG_LEVEL` | Optional `DEBUG`, `INFO`, `WARNING`, `ERROR`, or `CRITICAL`. Development defaults to `DEBUG`; future production should use `INFO`. |
| Compose: `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Required per environment. Use a distinct database name, role and generated password for every environment. |
| Compose: `POSTGRES_HOST_PORT` | Development defaults to loopback port 5433. Production uses the private Compose network and does not need to publish PostgreSQL. |
| Backend: `APP_ENV`, `DATABASE_URL` | Explicit environment and SQLAlchemy async URL required. A host dev process uses `127.0.0.1:5433`; a Compose backend uses `postgres:5432`. Percent-encode credentials in the URL if necessary. |
| Authentication: `JWT_SECRET`, `JWT_ALGORITHM`, `JWT_ISSUER`, `JWT_AUDIENCE`, `ACCESS_TOKEN_MINUTES`, `REFRESH_SESSION_DAYS` | A private secret of at least 32 random bytes is required at startup. The template placeholder is rejected. Defaults HS256, `hello-butler`, `hello-butler-api`, 15 and 30 respectively. Separate signing keys per environment. |
| Authentication: `GOOGLE_OAUTH_CLIENT_ID` | Web OAuth client ID required when Google sign-in is enabled. Development can omit Google setup when verifying unrelated features. |
| Profile email verification: `PROFILE_SMTP_HOST`, `PROFILE_SMTP_PORT`, `PROFILE_SMTP_SENDER`, `PROFILE_SMTP_USERNAME`, `PROFILE_SMTP_PASSWORD` | Configure implicit TLS SMTP, normally on port 465. Set both credentials when SMTP authentication is required. Apply Alembic migrations before starting the backend. Email changes require a functioning mail service. |
| Butler: `OPENAI_API_KEY`, `OPENAI_MODEL`, `BUTLER_AUDIO_MODEL` | Server secret and explicit text model required for live AI. Configure voice-capable input model when Talk requires it. No provider credentials on Android. Select and validate supported model IDs during feature implementation. |
| Butler recent history: `BUTLER_HISTORY_WINDOW_MINUTES`, `BUTLER_HISTORY_LIMIT` | Optional backend overrides. Defaults are 30 minutes and six individual messages. These settings only affect [recent messages supplied to the AI](project_design/TECHNICAL_DESIGN.md#recent-conversation-selection). |
| Briefings: `BUTLER_TTS_MODEL`, `BUTLER_AUDIO_VOICE`, `BUTLER_AUDIO_ROOT` | Model and voice apply after remote briefing speech approval. Use an explicit model and voice for that environment. Audio root defaults to private `data/butler_audio` and must be a durable writable mount in production if stored there. |
| Firebase backend: `FIREBASE_PROJECT_ID`, `FIREBASE_CREDENTIALS_PATH` | Optional locally. Required when server push is enabled. Path points to a privately mounted service-account JSON file readable by the process. |
| Android Gradle: `BACKEND_BASE_URL`, `GOOGLE_SERVER_CLIENT_ID` | Debug URL defaults to `http://10.0.2.2:8001/`; release requires explicit HTTPS. Google ID matches the backend audience for the chosen environment. |
| Android Gradle: `FIREBASE_APPLICATION_ID`, `FIREBASE_API_KEY`, `FIREBASE_PROJECT_ID`, `FIREBASE_SENDER_ID` | Required together when push is enabled. Values identify the registered Android Firebase client. Server credentials remain separate. |

New feature settings must define their owner, validated range, defaults and behavior when absent. Pending choices, including scheduling defaults, generation limits and accounting, live in the [decision register](project_design/implementation/README.md#open-product-decisions).

## Start the database and API

Run from the repository root in PowerShell. Set `APP_ENV=development` and `POSTGRES_DB=hello_butler_dev` in `.env.dev`. Choose a dedicated development user/password and set `DATABASE_URL=postgresql+asyncpg://<dev-user>:<dev-password>@127.0.0.1:5433/hello_butler_dev` with those values. Check that exported environment variables do not override the development target. The foundation Compose service uses PostgreSQL 16, waits on a `pg_isready` health check, binds the dev database to loopback and keeps its named volume scoped to the Compose project. Use a unique project name and a free port. If 5433 is occupied, choose another port such as 5434 and change both `POSTGRES_HOST_PORT` and the URL in `.env.dev`. A different Compose project alone does not avoid a host port collision.

~~~powershell
if (-not (Test-Path .env.dev)) { Copy-Item .env.example .env.dev }
# Edit .env.dev with development-only values before starting.
docker compose -p hello-butler-dev --env-file .env.dev up -d --wait postgres
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL startup failed' }
docker compose -p hello-butler-dev --env-file .env.dev exec postgres pg_isready
Push-Location backend
uv sync --locked
# The Alembic environment reads DATABASE_URL from the explicit dev env file.
uv run --env-file ../.env.dev alembic upgrade head
if ($LASTEXITCODE -ne 0) { throw 'Migration failed' }
uv run --env-file ../.env.dev alembic current
uv run uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload --env-file ../.env.dev
Pop-Location
~~~

Open a second terminal for `Invoke-RestMethod http://127.0.0.1:8001/health` and `Invoke-RestMethod http://127.0.0.1:8001/ready`. The first checks the process and the second checks its database and schema. Stop the dev stack with `docker compose -p hello-butler-dev --env-file .env.dev down` to retain data. Review every migration against an isolated database. Before running any migration, check the intended Compose project, host, database and role without printing credentials.

Authentication foundation configuration is also explicit. `.env.dev` should contain
`JWT_SECRET`, `JWT_ALGORITHM=HS256`, `JWT_ISSUER=hello-butler`,
`JWT_AUDIENCE=hello-butler-api`, `ACCESS_TOKEN_MINUTES=15`, and
`REFRESH_SESSION_DAYS=30`. Use a private development JWT secret; do not commit one.
Google sign-in remains optional locally. Set `GOOGLE_OAUTH_CLIENT_ID` only to the
configured Web OAuth client audience, and pass the same value to Android as
`GOOGLE_SERVER_CLIENT_ID`. Email registration and sign-in do not require Google configuration.

Run backend integration tests against a disposable PostgreSQL instance using the `hello_butler_test` role on a dedicated loopback port other than 5433. Migrate the test database first. Set `HELLO_BUTLER_AUTH_TEST_POSTGRES_PORT` to that same port in its isolated env file, then run `uv run --locked --env-file <test-env-file> pytest` from `backend/`.

Use `uv run ruff check .`, `uv run ruff format --check .` and `uv run pyright` from `backend/`. Run the slice’s configured automated checks and relevant device scenarios. Commit the lockfile with intentional dependency changes. Generate an independent development signing secret, for example with `uv run python -c "import secrets; print(secrets.token_urlsafe(32))"` when alone in a private terminal. Save it in the local env file and keep it out of logs, shell transcripts and commits.

## Personal Context and Natural Interaction

Alembic revision `20261201_0004` adds Personal Context, mutation receipts, interaction requests and conversation entries. Existing account and session records are preserved. Settings writes directly through the same revision and applicability validation used for Butler proposals.

All feature endpoints require an account bearer token.

| Endpoint | Use |
| --- | --- |
| `GET /account/context` | Retrieve accepted context revisions and deletion markers for device reconciliation. |
| `PUT /account/context/mutations/{operation_id}` | Apply an add, update or removal. Replaying the same operation ID and body returns its stored outcome. Updates and removals include the expected revision. |
| `PUT /account/interactions/{request_id}` | Submit one multipart `text` or WAV `audio` value with an IANA `timezone`. Optional `submitted_at` preserves relative dates across offline delay. Optional comma-separated `supersedes` reserves the IDs of earlier uploads still in flight. |
| `GET /account/interactions/{request_id}` | Read the attempt, status, canonical messages and actual outcomes by their original request identity. |
| `POST /account/interactions/{request_id}/cancel` | Stop unfinished processing and prevent a late upload for the same ID from being accepted. Return any outcome already committed. |
| `POST /account/interactions/{request_id}/retry` | Retry a definitive failure with multipart `expected_attempt`. Talk also sends the original WAV. |
| `GET /account/conversation?before={entry_id}` | Return a chronological page of persistent conversation, independent of the AI history limit. |

Android stores the accepted revision, the submitted operation and the latest follow-up intent separately in Room. An uncertain submission replays its original ID and payload. Only after receipt confirmation can a follow-up target the server's assigned record ID and revision. The conversation and interaction queue also use Room. Network-constrained WorkManager work sends and reconciles records by ID when connectivity returns. An unresolved offline interaction blocks additional input. Talk checks for speech locally before creating an interaction and sends a 16 kHz mono PCM WAV. The API clears raw voice data when the attempt ends. Android keeps failed voice input for explicit retry until the account is signed out.

Butler Processing passes all non-deleted Personal Context to the Context Builder in currently applicable and additional groups. The conversation history limits apply independently. Capacity rejections are reported without omitting records. Independent answers remain available when proposed changes fail. LangGraph uses one OpenAI decision per attempt, including transcription for Talk. Configure `OPENAI_MODEL` for text and `BUTLER_AUDIO_MODEL` for audio input and function calling. The provider places the decision schema in a forced tool call and validates the response locally. The API and Settings still start without an OpenAI key. Interaction attempts without a configured credential or model fail with a retryable message.

## Daily Events and Butler task fulfillment (backend)

Alembic revision `20261201_0005` adds `daily_events`; revision `20261202_0006` adds the source occurrence key and overlap authorization. Both migrations are additive; existing account, context and conversation rows are untouched. Migrate with `uv run --env-file ../.env.dev alembic upgrade head`.

| Endpoint | Use |
| --- | --- |
| `PUT /account/events/mutations/{operation_id}` | Apply one event operation: `create`, `update` (with a `changes` object), `cancel`, `delete`, or `correct_achievement`. Existing-record operations carry `event_id` and `expected_revision`; create receives its ID from the server. An update omits unchanged fields and uses explicit `null` to clear optional values. The idempotency fingerprint preserves that distinction. Replaying the same ID and body returns the original `EventResult` (`operation_id`, `outcome`, optional `event` and stable `reason`); reusing an ID for different input returns 409. Direct edits cannot use prerequisites or coordination groups. |
| `GET /account/events?day=YYYY-MM-DD` | Timeline for one local date: timed events by start then ID, then Anytime events by title then ID. Cancelled events are included; deleted tombstones are not. |
| `GET /account/events/snapshot` | Complete account event snapshot, including deleted tombstones and `updated_at`, for device reconciliation. |
| `GET /account/context/upcoming?day=YYYY-MM-DD&through=YYYY-MM-DD` | Derived occurrences for applicable routine, commitment and temporary context records. `through` is inclusive, defaults to 30 days after `day`, and cannot be more than 366 days after it. Each response is `{record, occurrence_date}`; no duplicate Upcoming collection is stored. |

Example create request:

~~~json
{
  "operation": "create",
  "title": "Gym",
  "local_date": "2026-12-02",
  "start_time": "17:30:00",
  "duration_minutes": 60,
  "reminder_enabled": true
}
~~~

Example update request clearing the description while leaving all other fields unchanged:

~~~json
{
  "operation": "update",
  "event_id": "server-assigned-uuid",
  "expected_revision": 1,
  "changes": {"description": null}
}
~~~

Successful and business-rejected mutations return the same typed shape:

~~~json
{
  "operation_id": "client-operation-uuid",
  "outcome": "accepted",
  "event": {
    "id": "server-assigned-uuid",
    "revision": 1,
    "lifecycle": "active",
    "title": "Gym",
    "local_date": "2026-12-02",
    "start_time": "17:30:00",
    "end_time": "18:30:00",
    "precision": "exact",
    "flexibility": "flexible",
    "classification": "achievable",
    "achievement": "unknown",
    "reminder_lead_minutes": 5,
    "source_context_id": null,
    "source_occurrence_key": null,
    "overlap_authorized": false,
    "updated_at": "2026-12-02T03:00:00Z"
  },
  "reason": null
}
~~~

Rules enforced by `app/daily_events.py`, shared by direct edits and Butler proposals:

- Timing: an end or a duration needs a start; not both; the end must be after the start on the same day. Cross-midnight schedules are rejected.
- Duration is kept on reschedule. Clearing an end or duration never invents a replacement.
- Reminders are opt-in. `reminder_enabled=true` without a lead defaults to 5 minutes; supplying a lead also opts in. Disabling clears the lead. Leads below 5 minutes are rejected; there is no product maximum. A reminder requires an exact usable start. Reminder settings are stored only; delivery is not implemented.
- Timed events are checked against active events on the same date. Known intervals use interval overlap; when an end is unknown, equal starts conflict, without inventing an end. Intentional overlap requires explicit `allow_overlap` authorization on one of the overlapping events. A fixed event's timing/date/flexibility cannot change unless the update sets top-level `authorize_fixed_change=true`.
- Achievement: achievable events start `unknown`. Only `correct_achievement` changes it, and only for achievable events. Classification cannot change after creation.
- Revisions: any update, cancellation, deletion or correction must name the current revision. A mismatch returns `conflict` with the current record and changes nothing.
- Tombstones: deletion clears event content, increments revision and retains identity in the snapshot. Later edits return `not_found`; clients must not interpret an absent event from a date query as deletion.
- Source occurrences: manually created events have no source context. A derived create must reference an account-owned, applicable routine/commitment/temporary context; its occurrence key defaults to the local date and is unique per source context. Context occurrence exceptions use the existing `exception_to`/single-date semantics; `suppressed=true` on an exception skips that one occurrence without changing its baseline.

Butler: the structured decision gains `event_operations` beside `proposals`. An operation may set `depends_on` (earlier event-operation indexes) or `depends_on_context` (context-proposal indexes). Consecutive operations sharing a `coordination_group` are validated against the resulting schedule and committed atomically; a failed member rejects that group, while unrelated operations retain independent outcomes. Existing targets and source contexts must have been present in the context snapshot at their exact revision. The saved interaction result lists each outcome with `kind` and `operation_index`; event outcomes also include the stable operation identity returned by the deterministic boundary. The canonical reply is composed from actual outcomes. Context preparation includes the full accepted event snapshot, including tombstones, rather than a fixed date window; provider/context capacity failures are surfaced rather than silently truncating the snapshot. The `capabilities` context marks reminder delivery, scheduled planning, briefings and automatic achievement as unavailable.

Android now stores account-scoped event projections and immutable mutation outbox operations in Room, uses the shared authenticated Retrofit client, and reconciles event IDs/revisions from receipts and tombstone snapshots. The selected-date screen/editor and conversation event blocks share those local rows. Automatic achievement after an end time, reminder delivery and automatic planning remain outside this milestone. Real-provider behavioral evaluation has not been run; mocked provider tests validate contract/business behavior, not real-model understanding. Verify device behavior on an Android SDK/device and run the real-model suite with an authorized test credential.

## VS Code debugging

Open the repository, select `backend\.venv\Scripts\python.exe` and use the Python debugger with module `uvicorn`, working directory `backend/`, arguments `app.main:app --host 127.0.0.1 --port 8001 --env-file ../.env.dev`, and reload disabled so breakpoints run in the debugged process. Shut down any API or local Showcase process already using port 8001, or assign one of them a different port.

## Android connectivity

~~~powershell
Set-Location client
.\gradlew.bat assembleDebug "-PBACKEND_BASE_URL=http://10.0.2.2:8001/"
.\gradlew.bat installDebug "-PBACKEND_BASE_URL=http://10.0.2.2:8001/"
~~~

The [emulator’s host-loopback alias](https://developer.android.com/studio/run/emulator-networking-address) reaches the Windows API at port 8001. On a USB device with debugging enabled, run `adb reverse tcp:8001 tcp:8001` and build with `-PBACKEND_BASE_URL=http://127.0.0.1:8001/`. On a trusted private LAN, bind dev Uvicorn to the Windows LAN address or `0.0.0.0`, restrict Windows Firewall access to that network, and use `http://<windows-lan-ip>:8001/`. Remove the LAN binding when finished. Gradle overrides can be passed via `-P` or private local Gradle properties. Keep test builds isolated from production account data and signing.

## Google OAuth

1. Configure the Google Cloud consent screen and test accounts for the development environment. Create an Android OAuth client with the actual application ID and the corresponding certificate SHA-1. Use `.\gradlew.bat signingReport` for debug credentials.
2. During the deployment phase, register the release package and the certificate that signs the delivered APK separately. For Play distribution use the Play app-signing certificate, and for direct Showcase distribution use the certificate on the signed artifact. Obtain it using `apksigner verify --print-certs`.
3. Create a Web application OAuth client. Use its ID as both Android `GOOGLE_SERVER_CLIENT_ID` and backend `GOOGLE_OAUTH_CLIENT_ID`. Credential Manager requests an ID token for that audience. See [Android’s Credential Manager guide](https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation) and the [server validation rules](project_design/implementation/01_AUTHENTICATION.md#business-rules).

## Firebase and live AI verification

For push verification, register the actual app ID in a dedicated Firebase project, populate all four client properties, and configure the backend project and privately stored service credential for the same project. Verify device token registration, a push hint and successful sync while the test device is signed in. Then disable push temporarily and verify synchronization works through reconnect or launch. Use isolated provider projects in development. Verify both ordinary text and voice input with authorized test data and confirm the app displays the actual response.

## Observability and debugging

The engineering requirements in [AGENTS.md](../AGENTS.md#debuggability-and-observability) apply to every implemented workflow. This section documents what is implemented; items under [Deferred](#deferred-observability) are not.

### Three pillars

| Pillar | Development baseline |
|---|---|
| Logs | Python standard logging and Android Logcat; consistent event names, severity, component, phase, outcome and safe reason codes. |
| Metrics | Monotonic elapsed time in milliseconds, operation outcomes, retry counts and provider usage when available. Initially emit measurements in diagnostic logs; no metrics collector is required. |
| Traces | Reuse interaction request IDs, context operation IDs and attempt numbers across asynchronous boundaries. Correlate other HTTP requests with validated or generated request IDs. This is lightweight correlation, not full span tracing. |

Use DEBUG for internal decisions and counts, INFO for meaningful lifecycle outcomes, WARNING for recoverable failures or degraded capabilities, and ERROR for unexpected or terminal system failures. Configure backend LOG_LEVEL (target: DEBUG in development, INFO otherwise) and restrict verbose Android diagnostics to debug builds. Preserve useful warnings and errors without exposing private data in release builds.

### Coverage

- Startup and readiness: report environment, database/schema readiness, enabled capabilities, model names and credential presence only. Missing optional AI configuration must not prevent unrelated features from working. Configuration presence does not prove provider connectivity.
- Authentication and settings: report validation, session transitions, refresh outcomes, revocation, conflicts and account cleanup without identity or credential contents.
- HTTP and persistence: report route templates, status, duration, transport and transaction failures; avoid raw URLs, bodies, SQL parameters and routine polling noise.
- Personal Context and synchronization: report operation identity, revisions, submission/replay, conflict, retry and reconciliation outcomes.
- Natural Interaction: report input eligibility, request acceptance, queue/attempt transitions, context counts, provider invocation and validation, mutation outcomes, cancellation and final reconciliation. Record model, safe provider status/code/request ID, elapsed time and token counts when returned.
- Apply the same conventions to future planning, event execution, reminders, audio preparation, playback and other implemented components.

Use safe, allowlisted diagnostic fields and stable reason codes. Unexpected failures need exception type, failure phase and actionable cause; development stack locations may be recorded without locals or unsafe exception messages. Do not dump raw exceptions from provider, database or HTTP libraries. Never log secrets, personal data, raw audio or AI prompts/responses. Keep diagnostics independent of business outcomes.

### Implemented backend configuration

Set `LOG_LEVEL=DEBUG|INFO|WARNING|ERROR|CRITICAL` in the explicit backend env file. When unset, development defaults to `DEBUG` and other environments to `INFO`.
Only Hello Butler loggers (`app.*`) use this level. Root and third-party loggers (httpx, httpcore, openai, sqlalchemy.engine, uvicorn.access, langgraph) stay at WARNING so their DEBUG output cannot expose request bodies or SQL parameters. Uvicorn access lines are suppressed; the backend records one HTTP outcome per request instead.

Startup logs one `component=startup phase=report` line. Database connectivity and schema are verified with the same check as `/ready`. Other values are configuration presence only: `google_signin`, `openai_credential`, `text_capability`, `audio_capability`, `unavailable_capabilities`, and `provider_connectivity=unverified`. No AI provider is called at startup.

Field conventions: `component`, `phase`, `outcome`, `reason` (stable code), `duration_ms` (monotonic milliseconds), `exception_type`, and `location` (innermost Hello Butler source frame, without locals or messages). Correlation fields:

| Field | Meaning |
|---|---|
| `http_request_id` | Valid client `X-Request-ID` UUID, or a generated UUID; echoed in the response header. |
| `interaction_id` | Natural Interaction request ID. Bound for worker and provider logs. |
| `attempt` | Processing attempt number for an interaction. |
| `operation_id` | Direct Personal Context or Daily Event mutation ID; Butler-proposed outcomes use an ID scoped to request, attempt, kind and operation index. |
| `provider_request_id` / `provider_completion_id` | OpenAI `x-request-id` response header / completion object ID. |

Correlation is stored in a `ContextVar`; each worker task binds its own interaction and attempt, so concurrent interactions do not inherit each other's identifiers.

Implemented backend outcomes:

- HTTP: one `component=http` record per request by route template (unmatched paths are `route=unmatched`). Successful health, readiness and interaction polling are DEBUG; 4xx is INFO (`outcome=rejected`); 503 is WARNING (`reason=unavailable`); other 5xx and unhandled exceptions are ERROR (`reason=server_failure` or `unhandled_exception`). Unhandled exceptions return a JSON 500 body.
- Interactions: acceptance (including idempotent replay and conflicts), cancellation, retry, and worker outcomes. Worker outcomes are `resolved`, `cancelled`, `superseded`, `session_revoked`, `obsolete_attempt`, or a failure. Only `resolved` reports success; a transition is logged only when the database row was updated.
- Failure phases: `context_preparation`, `provider_invocation`, `provider_output_validation`, `result_persistence`, and `lease_recovery`. Failed interactions are persisted with `recovery=user_retry`.
- Provider: `component=provider` records configuration rejection, transport outcome (`reason=timeout`, `connectivity_failure`, `authentication`, `permission_denied`, `unavailable_model`, `rate_limit_or_quota`, `invalid_request`, `provider_service_failure`, `capacity_limit`, `provider_error`), token usage, and decision validation (`tool_call_count`, `unexpected_tool`, `invalid_arguments`, `missing_transcript`). Transport success is never reported as a validated decision.
- Context mutations: accepted, conflict, invalid, and idempotent replay outcomes with counts, revisions and record IDs.
- Authentication: register, login, Google, refresh, logout, and rejected bearer sessions, with a bounded reason and the opaque account UUID only. Email, names, passwords and tokens are never logged.
- Context Builder: `context_preparation` reports applicable, additional and history counts, payload character count, and duration.

Measured durations: HTTP `duration_ms`, worker `duration_ms` (processing inside the worker only), `queue_wait_ms` (wall-clock time from acceptance to claim on the server), context preparation, mutation application, result persistence and provider transport. Client-observed end-to-end latency is not measured.

### Implemented Android Logcat tags

| Tag | Responsibility |
|---|---|
| `HBSession` | Application initialization, session restoration, revalidation and server sign-out outcomes. |
| `HBNetwork` | HTTP outcomes with `http_request_id`, UUID-free route template, `interaction_id` or `operation_id` when present, and `connectivity_transition`. |
| `HBRoom` | Room migrations 1→2 and 2→3, event local create/edit/lifecycle/achievement changes, and event receipt reconciliation. |
| `HBWork` | Context and event outbox replay, reconciliation, sync duration, unfinished-queue retries, and worker retry/failure decisions with HTTP status. |
| `HBInteraction` | Local acceptance and submit rejection reasons. |

Verbose outcomes (`DEBUG`: successful HTTP responses) are emitted only in debug builds. Warnings and errors are emitted in release builds. Android diagnostics never log a `Throwable` message; only the exception type is recorded. Tokens, Authorization headers, raw URLs, query strings, request/response bodies, conversation text, Personal Context, prompts, responses and raw audio are not logged.

Daily Event diagnostics correlate using event and operation UUIDs and report safe lifecycle/reconciliation outcomes. The local timeline is refreshed from accepted event snapshots after Butler interactions; event titles and descriptions are never logged.

Logcat commands (PowerShell):

~~~powershell
adb logcat -v time HBSession:* HBNetwork:* HBRoom:* HBWork:* HBInteraction:* *:S
adb shell pidof com.hellobutler.app.dev
adb logcat -v time | Select-String "<interaction-or-operation-uuid>"
~~~

Use the UUID from the backend log, or from Android's persisted request, to match the same identity across both sides. The backend returns the `X-Request-ID` it used; a client-supplied UUID is preserved.

### Deferred observability

Remaining gaps include voice recorder lifecycle and speech-eligibility logs, complete context-outbox per-record state logs, general UI action and validation logs outside the Daily Events flow, Talk audio duration metrics, client-observed interaction latency, sanitized stack traces in Android, and any metrics collector, tracing backend or dashboard.

### Verification status

Backend tests (`tests/test_observability.py`) cover provider timeout and rate-limit classification with sentinel values that must not appear in logs, malformed tool output not reported as a validated decision, concurrent correlation isolation, and unmatched routes logged without raw path content. Android is not verified in this environment (see completion report).

### Troubleshooting and verification

1. Read the startup report: database and schema must be `ready`; capabilities marked `unavailable` mean that feature will fail with a retryable message while other features keep working. Check /health and /ready; use Alembic current and heads to investigate schema mismatch without deleting data.
2. Inspect the backend terminal and Logcat (see commands above).
3. Find the `http_request_id` or `interaction_id` in backend logs. Follow `component=worker` lines for the same `interaction_id` and `attempt`, then `component=provider` and `component=mutation`. Identify the last successful phase, the `reason`, and whether `recovery=user_retry` applies.
4. For AI failures, use `reason` to distinguish configuration, authentication, model availability, rate limits, timeouts, connectivity, capacity and invalid output. Use `provider_request_id` with OpenAI support when needed. Never print the API key or payload.
5. Verify successful and failed scenarios, cancellation and retry where applicable. Check sentinel values are absent from logs and report actual test results.

Defer centralized collection, OpenTelemetry, dashboards and alerting until operational needs justify them. Do not add a logging database, new service or dependency solely for this baseline.

Defer centralized collection, OpenTelemetry, dashboards and alerting until operational needs justify them. Do not add a logging database, new service or dependency solely for this baseline.
