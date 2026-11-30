# Hello Butler V2 backend

Use Python 3.12, [uv](https://docs.astral.sh/uv/), and Docker Desktop with Docker Compose. JavaScript tooling is only needed if Pyright cannot find Node.js and needs to install it on first use. Run these PowerShell commands from the repository root.

## Run the API and database in Docker

```powershell
docker compose -p hello-butler-v2 -f compose.v2.yaml up -d --build
docker compose -p hello-butler-v2 -f compose.v2.yaml exec backend /app/.venv/bin/alembic upgrade head
Invoke-RestMethod http://127.0.0.1:8003/health
```

Open [Swagger](http://127.0.0.1:8003/docs). The health endpoint returns `{"status":"ok"}` when the API is live. Database access is verified separately. Compose uses the `postgres:5432` service address internally.

## Run the API on the host

Start only the V2 database with Compose and run the backend from its own virtual environment. If the full V2 stack is already running, stop its `backend` service first to free port `8003`.

```powershell
docker compose -p hello-butler-v2 -f compose.v2.yaml up -d --wait postgres
Set-Location backend_v2
Copy-Item .env.example .env
uv sync --locked
uv run --locked alembic upgrade head
uv run --locked uvicorn app.main:app --host 127.0.0.1 --port 8003
```

The local `.env` supplies `APP_NAME`, `APP_ENV`, and `DATABASE_URL`. The example targets the isolated development database `hello_butler_v2_dev` on `127.0.0.1:5434`. The example credentials are for this local development stack.

## Verify and stop

From `backend_v2`:

```powershell
uv run --locked ruff check .
uv run --locked pyright
uv run --locked python -m unittest discover -s tests -v
```

From the repository root:

```powershell
docker compose -p hello-butler-v2 -f compose.v2.yaml exec postgres psql -U hello_butler_v2 -d hello_butler_v2_dev -c "SELECT current_database(), 1"
docker compose -p hello-butler-v2 -f compose.v2.yaml down
```

The `down` command stops the V2 containers and preserves the V2 database volume. The V1 Compose stack has a separate project, network, and volume.
