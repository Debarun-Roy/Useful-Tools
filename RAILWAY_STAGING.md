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

## Authentication startup and regression checks

The Railway request log for the reported failure shows the status, catalog, trending, and emote category GETs at `14:50:57.612–14:50:57.614Z`, followed by `POST /api/auth/login-guest` at `14:51:01.234Z`. Those four 401 responses were pre-login requests. The previous frontend treated a username in local storage as an authenticated server session and skipped session validation when a CSRF token was in session storage. A protected page could therefore mount and issue its startup requests before the browser's Railway session had been verified. A global one-shot 401 handler could also consume the first 401 and miss a later real expiry.

Protected routes now wait for one session-status check and CSRF-token restore before rendering. Startup validates the backend session even when the browser could not persist a local username; the server response restores the username and role. A fresh guest login is accepted only when the response confirms `success`, `isGuest`, `role=guest`, a username, and a CSRF token. The auth provider stores username and role as a convenience, while the server session and in-memory auth state remain authoritative. `ProtectedRoute` uses the provider's `isLoggedIn` value, so an authenticated guest passes the same route guard as a registered user while role-specific restrictions remain in place. Session bootstrap 401s and old responses from an earlier auth attempt do not expire the newer authentication state. Backend guest-session attributes are still `username` and `role=guest`; `AuthFilter` recognizes the same session on subsequent API calls. The session-status response returns the authenticated username and role without exposing a session identifier.

Local regression commands:

```text
cd usefultools-frontend
npm ci
npm test
npm run test:guest-browser
npm run test:b1
npm run test:b2
npm run lint
npm run build
cd ..
mvn -B -f Useful-Tools/pom.xml clean verify
```

After starting the local app with `python scripts/local/dev.py start`, run `python scripts/local/guest_session_cookie_jar.py`. It uses a standard-library cookie jar against the Vite proxy and Tomcat, checks the pre-login 401, then verifies one guest session across tool status, trending, emote categories, and backend-support catalog requests. It prints no cookie or CSRF values. GitHub Actions runs the Maven and frontend suites separately from Railway's Docker build. Railway continues to use `-DskipTests` so production image builds do not repeat the full unit suite.

For staging browser verification, open DevTools Network, clear the log, and use **Continue as Guest**. Confirm `POST /api/auth/login-guest` returns 200 and has one container-issued `JSESSIONID` in `Set-Cookie` with `Secure`, `HttpOnly`, `SameSite=None`, and `Path=/`. In Application/Storage → Cookies, check whether Chrome stored it for the Railway host and whether DevTools lists a third-party-cookie block reason. Then inspect the four protected GETs that occur after the login POST: they should include the browser-managed cookie and return 200. Never copy or share the cookie value or CSRF token. Browser acceptance and live staging request transmission were not established by the supplied Railway logs.

## Diagnosis

If Railway reports the container exited, open the staging service's latest deployment and inspect runtime logs from the beginning. The entrypoint reports a missing staging volume mount or a database path outside `/databases` before Tomcat starts. Tomcat logs then identify JDBC and schema initialization failures. Confirm the volume is attached at `/databases`, `RAILWAY_VOLUME_MOUNT_PATH` is populated by Railway, and the three required staging variables above are exact. Never solve startup errors by deleting or replacing an existing database.
