# Hello Butler

Hello Butler is a personal AI assistant that helps users organize
their daily activities, remember personal context, receive reminders,
and interact naturally through voice and text.

## 1. Repository Structure

```text
hello-butler/
├── backend/          # FastAPI backend
├── client/           # Android application
├── web/
│   ├── showcase/     # Public-facing website
│   └── admin/        # Administration portal
├── docs/             # Project documentation
├── .github/          # CI/CD workflows
├── .env.example      # Environment configuration template
└── compose.yaml      # Docker Compose configuration
```

## 2. Prerequisites

Install the tools required for the components you intend to develop.

| Tool | Requirement | Purpose |
|---|---|---|
| Git | Latest stable | Source control |
| Docker | With Compose V2 | PostgreSQL |
| Python | 3.12+ | Backend |
| uv | Latest stable | Python dependency management |
| Android Studio | Recent stable version | Android development |
| JDK | 17 | Android build |
| Android SDK | API 35 | Android build |
| Node.js | 24+ | Web development |
| pnpm | 12.8.1 | Web dependency management |

An OpenAI API key is required for AI-powered Butler interactions.

Google OAuth and Firebase credentials are optional for basic
local development.

## 3. Clone the Repository

```bash
git clone https://github.com/fesnguyen/hello-butler.git
cd hello-butler
git checkout main
```

## 4. Configure the Environment

Create `.env.dev` from `.env.example` in the repository root.

### Windows PowerShell

```powershell
Copy-Item .env.example .env.dev
```

### Linux / macOS

```bash
cp .env.example .env.dev
```

Update `.env.dev` with your local configuration.

```env
# Application
APP_ENV=development

# PostgreSQL
POSTGRES_DB=hello_butler_dev
POSTGRES_USER=hello_butler
POSTGRES_PASSWORD=your-local-password

POSTGRES_HOST=localhost
POSTGRES_PORT=5433

DATABASE_URL=postgresql+asyncpg://hello_butler:your-local-password@localhost:5433/hello_butler_dev

# Authentication
JWT_SECRET=your-generated-secret

# OpenAI
OPENAI_API_KEY=your-openai-api-key

# Butler
BUTLER_DEFAULT_TIMEZONE=Asia/Ho_Chi_Minh

# Showcase
SHOWCASE_DB=showcase_dev
SHOWCASE_USER=showcase_dev
SHOWCASE_PASSWORD=your-showcase-password
SHOWCASE_HOST=localhost
SHOWCASE_PORT=5433
SHOWCASE_HTTP_HOST=127.0.0.1
SHOWCASE_HTTP_PORT=8002
```

Generate a secure JWT secret:

```bash
python -c "import secrets; print(secrets.token_hex(32))"
```

The JWT secret must contain at least 32 bytes.

Make sure `DATABASE_URL` matches the PostgreSQL credentials.
Set the timezone to match your Android device.

Never commit `.env.dev`, `.env.production`, or real credentials.

## 5. Start PostgreSQL

Make sure Docker is running.

From the repository root:

```bash
docker compose -p hello-butler-dev --env-file .env.dev up -d postgres
```

Check the container:

```bash
docker compose -p hello-butler-dev --env-file .env.dev ps
```

PostgreSQL is available at:

```text
Host: localhost
Port: 5433
Database: hello_butler_dev
```

During local development, only PostgreSQL needs to run in Docker.
The backend and web applications run directly on the host machine.

## 6. Start the Backend

### Install dependencies

From the repository root:

```bash
cd backend
uv sync
```

This creates the Python virtual environment and installs dependencies
using `pyproject.toml` and `uv.lock`.

The current dependency configuration uses a CUDA-enabled PyTorch
distribution for Kokoro TTS. Machines without a compatible environment
may require a different PyTorch configuration.

### Apply database migrations

```bash
uv run --env-file ../.env.dev alembic upgrade head
```

Check the migration status:

```bash
uv run --env-file ../.env.dev alembic current
```

### Run the backend

```bash
uv run --env-file ../.env.dev uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload
```

### Verify the backend

| Resource | URL |
|---|---|
| Backend API | http://localhost:8001 |
| Swagger UI | http://localhost:8001/docs |
| OpenAPI | http://localhost:8001/openapi.json |
| Health check | http://localhost:8001/health |

Open Swagger UI to inspect and test the available APIs.

## 7. Start the Android Application

### Open the project

1. Open Android Studio.
2. Select **Open**.
3. Select the `client/` directory.
4. Wait for Gradle synchronization.
5. Install any missing Android SDK components.

### Configure the backend URL

The Android application reads `BACKEND_BASE_URL` from Gradle properties.

Add the following to your user-level Gradle properties file:

```properties
BACKEND_BASE_URL=http://10.0.2.2:8001/
```

Gradle properties location:

- Windows: `%USERPROFILE%\.gradle\gradle.properties`
- Linux / macOS: `~/.gradle/gradle.properties`

`10.0.2.2` allows the standard Android emulator to access the
host machine's localhost.

### Using a physical Android device

Run the backend with:

```bash
uv run --env-file ../.env.dev uvicorn app.main:app --host 0.0.0.0 --port 8001
```

Set the backend URL to your computer's local network IP address:

```properties
BACKEND_BASE_URL=http://192.168.1.100:8001/
```

Replace the example IP with your actual local IP address.

Make sure:

- Both devices are connected to the same network.
- The firewall allows incoming connections on port 8001.
- The backend is running.

### Run the application

Select an emulator or physical device in Android Studio and click Run.

Grant the necessary permissions when prompted:

- Microphone
- Notifications
- Alarms and reminders

### Build a debug APK

From `client/`:

Windows:

```powershell
.\gradlew.bat assembleDebug
```

Linux / macOS:

```bash
./gradlew assembleDebug
```

The generated APK is available at:

```text
client/app/build/outputs/apk/debug/app-debug.apk
```

### Optional: Google Sign-In

Configure the same Google OAuth server client ID on both sides.

Backend `.env.dev`:

```env
GOOGLE_OAUTH_CLIENT_ID=your-google-client-id
```

Gradle properties:

```properties
GOOGLE_SERVER_CLIENT_ID=your-google-client-id
```

### Optional: Firebase Cloud Messaging

Backend `.env.dev`:

```env
FIREBASE_PROJECT_ID=your-firebase-project-id
FIREBASE_CREDENTIALS_PATH=/absolute/path/to/service-account.json
```

Gradle properties:

```properties
FIREBASE_APPLICATION_ID=your-firebase-app-id
FIREBASE_API_KEY=your-firebase-api-key
FIREBASE_PROJECT_ID=your-firebase-project-id
FIREBASE_SENDER_ID=your-firebase-sender-id
```

Firebase is used for server-to-device synchronization hints.

## 8. Start the Showcase Website (Optional)

The Showcase application uses an independent PostgreSQL database
within the same PostgreSQL instance.

### Provision the database

From the repository root:

```bash
docker compose -p hello-butler-dev --env-file .env.dev exec postgres psql -U hello_butler -d postgres
```

For a fresh database instance, execute:

```sql
CREATE ROLE showcase_dev LOGIN PASSWORD 'your-showcase-password';
CREATE DATABASE showcase_dev OWNER showcase_dev;
```

Use the same credentials configured in `.env.dev`.

Skip database or role creation if they already exist.

Exit PostgreSQL:

```sql
\q
```

### Install dependencies

From the repository root:

```bash
cd web/showcase
pnpm install
```

### Initialize the database

```bash
pnpm db:init
```

Optionally insert seed data:

```bash
pnpm db:seed
```

### Configure the frontend proxy

Create `web/showcase/.env.local`:

```env
SHOWCASE_DEV_API_TARGET=http://localhost:8002
```

### Start the Showcase server

```bash
pnpm dev:server
```

### Start the frontend

In another terminal, from `web/showcase/`:

```bash
pnpm dev
```

Open:

```text
http://localhost:5173
```

The Showcase API runs on port 8002.

## 9. Start the Admin Portal (Optional)

Make sure both Butler and Showcase databases are initialized.

### Install dependencies

From the repository root:

```bash
cd web/admin
pnpm install
```

### Generate the administrator password hash

```bash
node generate-admin-hash.mjs
```

Enter your desired administrator password.

Copy the generated `ADMIN_PASSWORD_HASH` into the root `.env.dev`.

### Configure administrator credentials

Add the following to `.env.dev`:

```env
ADMIN_EMAIL=admin@example.com
ADMIN_PASSWORD_HASH=your-generated-scrypt-hash
ADMIN_SESSION_SECRET=your-generated-session-secret
ADMIN_TOTP_ENCRYPTION_KEY=your-generated-encryption-key
PORT=3000
```

Generate a random secret:

```bash
node -e "console.log(require('node:crypto').randomBytes(32).toString('hex'))"
```

Run the command separately for `ADMIN_SESSION_SECRET` and
`ADMIN_TOTP_ENCRYPTION_KEY`.

The TOTP encryption key must be exactly 64 hexadecimal characters.
Keep this key unchanged after enrolling two-factor authentication.

### Start the Admin portal

From `web/admin/`:

```bash
pnpm dev
```

Open:

```text
http://localhost:3000/admin
```

Sign in with your configured email and password, then follow the
two-factor authentication enrollment process.

## 10. Local Development Services

| Service | Address |
|---|---|
| PostgreSQL | localhost:5433 |
| Butler Backend | http://localhost:8001 |
| Backend Swagger | http://localhost:8001/docs |
| Android Emulator API | http://10.0.2.2:8001 |
| Showcase API | http://localhost:8002 |
| Showcase Frontend | http://localhost:5173 |
| Admin Portal | http://localhost:3000/admin |

The Android application requires only PostgreSQL and the Butler
backend for basic development.

Showcase and Admin are independent, optional components.

## 11. Development Checks

### Backend

From `backend/`:

```bash
uv run ruff check .
uv run ruff format --check .
uv run pyright
```

### Android

From `client/`:

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

### Showcase

From `web/showcase/`:

```bash
pnpm typecheck
pnpm lint
pnpm format:check
pnpm test
pnpm build
```

### Admin

From `web/admin/`:

```bash
pnpm typecheck
pnpm test
pnpm build
```

## 12. Daily Development Quick Start

After completing the initial setup, only the following steps are
required for normal Android and backend development.

### Terminal 1 — PostgreSQL

From the repository root:

```bash
docker compose -p hello-butler-dev --env-file .env.dev up -d postgres
```

### Terminal 2 — Backend

From the repository root:

```bash
cd backend
uv run --env-file ../.env.dev uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload
```

### Android Studio

Open `client/` and run the application.

After pulling new changes, synchronize dependencies and apply
database migrations when necessary:

```bash
uv sync
uv run --env-file ../.env.dev alembic upgrade head
```

## 13. Stop the Development Environment

Stop the locally running applications with `Ctrl+C`.

Stop PostgreSQL:

```bash
docker compose -p hello-butler-dev --env-file .env.dev stop postgres
```

Remove the development containers while preserving database data:

```bash
docker compose -p hello-butler-dev --env-file .env.dev down
```

To completely reset the development database:

```bash
docker compose -p hello-butler-dev --env-file .env.dev down -v
```

**Warning:** `down -v` permanently removes the associated database
volume and all stored development data.

## 14. Documentation

- [Development Guide](docs/DEVELOPMENT.md)
- [Deployment Guide](docs/DEPLOYMENT.md)
- [Project Documentation](docs/project_source_of_truth/)

## 15. Branches

| Branch | Purpose |
|---|---|
| `main` | Active implementation and development foundation |
| `reference/v2` | Reference implementation for future improvements |

## 16. License

Licensed under the [Apache License 2.0](LICENSE).