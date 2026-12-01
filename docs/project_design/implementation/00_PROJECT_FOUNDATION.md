# 00 · Project Foundation

Build a clean, runnable Hello Butler backend in `backend/` and Android application in `client/`. The foundation delivers a real database connection, versioned schema initialization, health checking and Android-to-backend connectivity. Each subsequent feature adds real behavior and its own acceptance scenarios. See the [implementation roadmap](README.md).

## Backend

- Use Python 3.12 or later with `uv`, a committed lockfile, FastAPI and Uvicorn. Use Pydantic Settings with explicit environment boundaries and startup validation.
- Use PostgreSQL 16 with SQLAlchemy asyncio and asyncpg. Configure Alembic for the async database URL and commit the reviewed initial schema revision. Apply migrations explicitly to an empty, isolated database. Runtime startup does not create or migrate schemas implicitly.
- Provide the root development configuration template and the PostgreSQL Compose service described in [Development](../../DEVELOPMENT.md#start-the-database-and-api). Include the documented binding, health check and isolated named volume.
- Configure Ruff and Pyright. Verify with the locked development environment. Production image promotion belongs to the deployment phase. Add dependencies as working slices require them. LangGraph is required when Butler Processing is introduced. Authentication adds Argon2, JWT and Google verification support. Provider and push dependencies enter with the capabilities that use them.
- Expose `GET /health` as a liveness check returning HTTP 200 and `{"status":"ok"}`. Provide a distinct readiness check at `GET /ready` that verifies the database is reachable and at the expected schema revision. Return HTTP 503 on failure, with no connection details exposed. Local startup verification checks both. The deployment phase will use them for rollout checks.

## Android

| Area | Baseline |
|---|---|
| Build | Java/JVM target 17, Android Gradle Plugin 8.9.1, Gradle wrapper 8.11.1, Kotlin and Compose compiler plugin 2.1.20 |
| SDK | Compile and target API 35, minimum API 26, Build Tools 35.0.0 |
| UI | Jetpack Compose with BOM 2025.02.00 and Material 3 |
| Networking | Retrofit and converter 2.11.0, OkHttp 4.12.0, Kotlinx Serialization JSON 1.7.3 |
| Feature dependencies | Room 2.7.0 for durable account-scoped records, WorkManager 2.10.0 for deferrable work, Credential Manager 1.5.0 and Google ID 1.1.1 for Google sign-in, FCM 24.1.1 when push hints are implemented |

The wrapper version follows the [published Android Gradle Plugin compatibility matrix](https://developer.android.com/build/releases/agp-8-9-0-release-notes). Verify the selected combination with a fresh build and device run before advancing. Pin the wrapper and project versions and keep Kotlin, the Compose compiler and serialization plugin aligned.

Use the Hello Butler label and the approved visual tokens. Use an isolated development application ID, such as `com.hellobutler.app.dev`, and debug signing for local builds. The existing release identity is `com.hellobutler.app`. During the deployment phase, confirm production package, signing certificate and distribution behavior before release because matching package and certificate may install over the working app. Use a separately identified build for side-by-side testing. Exclude credentials and private account data from Android backup. Reject missing or non-HTTPS production backend settings. Allow cleartext narrowly in development only.

Declare Internet access for real connectivity. Add the foreground microphone permission with Talk, runtime notification permission on supported Android versions with notifications, special alarm access only for eligible exact scheduling, and the appropriate media playback foreground service declaration with scheduled audio. See [Event Execution](08_EVENT_EXECUTION.md) for delivery, permission denial and recovery.

The foundation connectivity surface uses the configured backend and displays actual success, loading and actionable failure with retry. It completes the health-check capability and does not count as delivery of Authentication, conversation or any other feature.

## Verification gate

1. From a clean checkout, sync locked dependencies, run Ruff and Pyright, and start FastAPI in development.
2. Start a fresh PostgreSQL 16 database with its own project, volume and credentials. Apply Alembic to head, run it again safely, and demonstrate readiness both with a working database and after losing its connection.
3. Run the Android wrapper build using Java 17. Install the debug APK and verify real health connectivity, a server-unavailable state and successful retry on an emulator. Confirm USB or private LAN connectivity on a physical device before the first device-dependent feature is accepted.
4. Verify that local settings target only development data and services, cleartext is scoped to development builds, and builds and source control contain no private credentials.
5. Record commands, API responses, device/build versions and any pending verification. Establishing an interface or placeholder does not satisfy any feature’s acceptance gate.

See [Development](../../DEVELOPMENT.md) for Windows setup and verification commands. Production signing, routing, APK publication, CI/CD rollout, production migrations and final image and host-port configuration belong to the future [deployment phase](../../DEPLOYMENT.md). Foundation completion requires the local environment and its functional verification.
