# Railway staging backend

## Required service configuration

The staging backend runs the repository-root `railway.json` Docker build. Attach the staging service's own Railway volume at `/databases`; do not attach or copy the production volume. Configure these staging-only variables:

```text
UT_PROFILE=staging
SQLITE_DB_PATH=/databases/UsefulTools.db
CORS_ALLOWED_ORIGINS=https://usefultools-deba.vercel.app
```

Leave `SQLITE_DB_URL` unset unless deliberately configured to the same staging volume. Railway supplies `RAILWAY_VOLUME_MOUNT_PATH` when a volume is attached. The image entrypoint verifies that staging sees `/databases` and that the configured SQLite path stays beneath that mount.

## First start and later redeployments

Railway mounts the volume before starting the container. The container entrypoint then runs `catalina.sh run` in the foreground. An empty staging volume is allowed only with `UT_PROFILE=staging`. When Tomcat initializes the ROOT WAR, `DatabaseInitializer` opens the configured SQLite path through JDBC (creating the file if absent), creates missing application tables with `CREATE TABLE IF NOT EXISTS`, and seeds the bundled units only when the table is empty.

On subsequent starts, JDBC opens the existing file and schema setup is idempotent. Existing rows are retained; the startup process does not delete or replace the database. If the path is invalid, the mount is unavailable, or initialization fails, startup logs a specific error and the web application does not initialize successfully.

The standalone `sqlite3` executable is not needed: SQLite access and initialization use the Maven SQLite JDBC dependency.

## Railway health check

The app exposes `GET /healthz`. It returns `200 ready` only when the SQLite connection opens and the initialized `units` table is queryable; otherwise it returns `503 not ready` without exposing database details. In the staging service's Deploy settings, set **Healthcheck Path** to `/healthz`. Do not change production settings as part of staging setup.

## Browser session authentication

The frontend's shared API request helper uses `credentials: 'include'` for guest login and authenticated requests. Set `CORS_ALLOWED_ORIGINS` to the exact Vercel staging origin above. Tomcat issues the single host-only `JSESSIONID` cookie with `Secure`, `HttpOnly`, `Path=/`, and `SameSite=None`; the frontend cannot read that HttpOnly cookie. The readable CSRF token is returned in the login response body and retained in session storage for the `X-XSRF-TOKEN` header.

The Vercel and Railway default hostnames are cross-site. `SameSite=None; Secure` permits cross-site cookie use where browser policy allows it, but it cannot override a browser that blocks third-party cookies. If DevTools marks the cookie blocked, use frontend and backend custom domains under the same registrable domain (for example `staging.example.com` and `api-staging.example.com`) or put the API behind a same-origin frontend proxy. Keep credentialed CORS restricted to the exact frontend origin.

## Diagnosis

If Railway reports the container exited, open the staging service's latest deployment and inspect runtime logs from the beginning. The entrypoint reports a missing staging volume mount or a database path outside `/databases` before Tomcat starts. Tomcat logs then identify JDBC and schema initialization failures. Confirm the volume is attached at `/databases`, `RAILWAY_VOLUME_MOUNT_PATH` is populated by Railway, and the three required staging variables above are exact. Never solve startup errors by deleting or replacing an existing database.
