# Hello Butler deployment

Production deployment is a separate phase after the backend and Android app have been implemented and functionally verified. The procedures below are preliminary and will be finalized during that phase. Release still requires explicit approval. During implementation, use the isolated local [development setup](DEVELOPMENT.md) with its own Compose project, database, volume and credentials. Production Cloudflare configuration, production signing, APK publication, CI/CD rollout, production migration execution and final image and host-port contracts are deferred. Keep the serving release, its data, tunnel route and Showcase artifacts isolated from rebuild jobs.

## Windows host and configuration

Use the self-hosted Windows x64 runner for Docker builds, Android release builds and authorized deployment. Verify the runner service account can access Docker, the SDK, JDK 17, `uv` when used, and the protected configuration and artifact directories. Keep these operator-managed files outside source control:

~~~text
C:/hello-butler-configs/
  .env.production
  gradle.properties
  hello-butler-release.jks
~~~

Restrict the directories to the operator and required runner identity. Use [the environment contract](DEVELOPMENT.md#configuration-contract). Inject `.env.production` from the protected copy and avoid printing resolved secrets or retaining temp copies in shared workspaces. The release Gradle settings supply the HTTPS backend URL and authorized integration IDs. Signing uses the protected keystore and separate password inputs (`RELEASE_KEYSTORE_PASSWORD` and `RELEASE_KEY_PASSWORD`). The existing release alias is `hello-butler`; verify the approved certificate fingerprint before signing or publishing. Preserve and back up the signing key and independent production secrets.

### Network and data isolation

| Surface | Endpoint and boundary |
|---|---|
| Development API | Windows loopback port 8001 by default. Use development settings and the dedicated dev DB. |
| Development PostgreSQL | Loopback port 5433 by default. A separate host port, for example 5434, is required if another stack already binds 5433. |
| Approved production API | Container port 8000, bound to Windows loopback for Cloudflare Tunnel. Use a different loopback port for a side-by-side candidate. |
| Candidate or production PostgreSQL | Private Compose service `postgres:5432` and environment-specific volume, network, role and database. |
| Public clients | HTTPS via a named Cloudflare Tunnel and environment-specific host route. A Windows-hosted connector forwards to the intended loopback origin. |

During the deployment phase, define how Compose selects the immutable backend image and the configurable loopback host port. Use explicit Compose project names on every operation and scoped volumes without shared external names. Confirm the environment, project, service, volume, database and role match the deployment target before migration. Do not reuse the serving database or credentials from a rebuild. Bind legacy or local DB host ports only if needed and avoid collisions. Production client traffic uses HTTPS; no production Android cleartext exception. Keep a Cloudflare Tunnel test route separate before cutover. Verify origin access stays local and exercise the actual public HTTPS route when approved.

## CI, artifact staging and promotion

1. Detect component-specific changes and run only affected verification, including dependencies shared across components. Backend verification syncs locked dependencies with `uv`, runs Ruff, Pyright, and focused integration checks against an isolated PostgreSQL database. Verify schema initialization, startup and real health/readiness. Android verification uses the wrapper with Java 17 and runs applicable tests. Admin and Showcase verify independently when changed.
2. Build immutable backend and web image tags by commit SHA and record digests. Stage candidates without modifying serving tags, production configuration, tunnel routes or release directories. Serialize authorized deploy operations on the same environment and runner. Let build-only jobs run independently. Require explicit approval before a candidate changes any live component.
3. Review target-specific migration and data restore plans. Back up and test recovery on a safe copy before a production rollout. Start the target database, run the candidate image’s explicit Alembic upgrade, verify the revision, then start the backend. Block promotion on migration failure, config mismatch or readiness failure.
4. Check liveness and readiness from the host and through the intended HTTPS route. Check an authenticated request and representative synchronization against the approved target, with no private data in probe output. A running container alone is insufficient.
5. Assemble the Android release APK using the approved deployment settings, sign with Android SDK `apksigner` using protected password inputs, and run `apksigner verify --verbose --print-certs`. Match the expected certificate and obtain version name and increasing version code from actual built APK metadata. Stage by version and commit rather than publishing to a fixed filename.
6. After release approval, publish the verified APK to the Showcase releases directory with a versioned name, then update the Showcase release record to point to the approved immutable artifact. Verify the public download and signature. Keep old artifacts for rollback and avoid replacement during the rebuild.

The rollout workflow must explicitly cover backend type checking, schema migration, service readiness, APK metadata and the production release gate.

### Example candidate rollout

This PowerShell example records the rollout sequence for the deployment phase. Its Compose service contracts, image input and host-port input are preliminary. Finalize them before using the example with candidate-only configuration, named volumes and an approved candidate image digest. The migration container and service use the same explicit environment and database. Use a private loopback candidate port, for example 18000.

~~~powershell
$butlerCandidateProject = 'hello-butler-candidate'
$butlerCandidateEnv = '.env.candidate'
docker compose -p $butlerCandidateProject --env-file $butlerCandidateEnv up -d --wait postgres
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL startup failed' }
docker compose -p $butlerCandidateProject --env-file $butlerCandidateEnv run --rm --no-deps backend alembic upgrade head
if ($LASTEXITCODE -ne 0) { throw 'Migration failed' }
docker compose -p $butlerCandidateProject --env-file $butlerCandidateEnv run --rm --no-deps backend alembic current
if ($LASTEXITCODE -ne 0) { throw 'Could not verify the schema revision' }
docker compose -p $butlerCandidateProject --env-file $butlerCandidateEnv up -d --no-deps backend
if ($LASTEXITCODE -ne 0) { throw 'Backend startup failed' }
Invoke-RestMethod http://127.0.0.1:18000/health -ErrorAction Stop
Invoke-RestMethod http://127.0.0.1:18000/ready -ErrorAction Stop
~~~

If a rollout fails before cutover, leave public routing and APK availability on the serving release. If it fails after cutover, restore routing and release metadata to the last approved artifacts. Redeploy a previous image only against a schema it supports. For an incompatible schema, follow the reviewed restore plan into an isolated target and reconcile data written after the backup before routing traffic. Preserve database volumes and evidence.

## Existing web operations

Admin and Showcase continue as separately operated Node/TypeScript applications. Their rebuild scope, data integration and the destination for future morning-sequence administration require approval. The following operating knowledge applies to the serving web components.

| Component | Existing operating contract |
|---|---|
| Showcase | PostgreSQL catalog in `SHOWCASE_DB` using `SHOWCASE_HOST`, `SHOWCASE_PORT`, `SHOWCASE_USER` and `SHOWCASE_PASSWORD`. In Compose use `postgres:5432`. Container HTTP uses 8001 by default, host loopback uses 8002 by default. The releases and media mounts at `C:/hello-butler-production/showcase/{releases,media}` are read-only in the service. Initialize/seed only an intended isolated catalog using the Showcase scripts. |
| Admin | AdminJS/Express connects to the Butler and Showcase catalogs. Sessions and two-factor records use the Showcase connection and its isolated `admin_auth` schema. Existing Compose uses loopback port 3001 to container port 3000. Supply `ADMIN_EMAIL`, scrypt `ADMIN_PASSWORD_HASH`, `ADMIN_SESSION_SECRET` and the persistent `ADMIN_TOTP_ENCRYPTION_KEY` separately. Enroll and recover through authorized operator flows. Preserve the encryption key across deploys, and keep auth setup values, codes and keys out of logs. Restrict any serving loopback HTTP exception to local administration and use secure cookies and a trusted proxy for HTTPS access. |

Verify the Showcase catalog and an APK download after web deployment. Verify the Admin login boundary and second factor with an authorized account when Admin changes. Keep the two web applications and their data outside rebuild migration and release steps until their future scope is approved.
