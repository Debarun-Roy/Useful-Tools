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

`UT_PROFILE=staging` runs the idempotent EmoteUtils schema/private migrations and imports the pinned catalog from the WAR classpath during startup. It then enables the `/emote-utils` and `/backend-support` database toggles, including rows already present as disabled in the staging volume. Other feature defaults are unchanged. An administrator can still turn either tool off while the process is running; a later restart reapplies the staging defaults. `UT_PROFILE=production` installs the same EmoteUtils data and enables both tools once, on the first start of this release. After that, an administrator's choice is kept across restarts. If EmoteUtils cannot be prepared, production logs a warning and keeps running without changing that tool. An unset profile does neither. Every profile adds the unique username key that registration needs to an existing `user_table`, without changing account rows. If existing accounts conflict, startup logs a warning and only registration stays unavailable. No additional feature environment variables are required.

## Password vault key

Saved and generated passwords are encrypted with a key that the server reads from `VAULT_MASTER_KEY`. The database never contains it, so a copy of the database alone reveals no password.

1. Create a separate key for each environment on your own computer: `openssl rand -base64 32`.
2. Save it in a password manager. Losing it makes every vault in that environment unreadable. Keep it away from database backups.
3. Add it to the Railway service as the sealed variable `VAULT_MASTER_KEY` before you deploy this version.

If the key is missing or is not the one that protects the database, vault requests return `503 VAULT_UNAVAILABLE`, generated passwords are not added to history, and every other tool keeps working. Do not replace the key of an environment that already has vault data: the application refuses to mix keys, and has no key rotation command yet.

### Encrypt entries saved by earlier versions

The application reads old entries without changing them. Encrypting them is a separate step that only an operator starts. Run it in the service's shell (`railway ssh`), on staging first:

```text
cd /tmp
vault() { java -cp "/usr/local/tomcat/webapps/ROOT/WEB-INF/classes:/usr/local/tomcat/webapps/ROOT/WEB-INF/lib/*" passwordgenerator.vault.VaultMigration "$@"; }
vault backup /databases/before-vault-migration.db
vault dry-run
vault apply
```

`dry-run` performs the whole migration and then undoes it, so it reports any problem that `apply` would meet. `apply` is a single transaction: it encrypts each password, opens it again to compare it with the original, removes the old private keys, plain-text history and unused password hashes, and then compacts the file so that no old value stays in its free space. It is safe to repeat.

`apply` changes nothing if some old records cannot be opened. Those entries are already unreadable in the application. To remove their old keys permanently and continue, run `vault apply --discard-unreadable`.

Afterwards, sign in and check the vault. Then delete `/databases/before-vault-migration.db` and any older copies of the database, because they still expose the old passwords. To go back instead, stop the service and restore that backup together with the previous version of the application; the previous version cannot read encrypted entries.

## reCAPTCHA for sign-up, login and password recovery

These three forms ask Google reCAPTCHA v3 for a token in the browser before they call the API. If Google refuses, no API request is sent. Guest login does not use reCAPTCHA, so it can work while the others fail.

1. In the [reCAPTCHA admin console](https://www.google.com/recaptcha/admin), open or create a **Score based (v3)** key for staging. Under **Domains**, add the exact hostname that staging is opened on, without `https://` or a path. Every hostname in use needs to be listed.
2. In the staging Vercel project, set `VITE_RECAPTCHA_SITE_KEY` to the **site key** for the environment that serves that hostname, then redeploy. Vite copies the value in at build time, so changing it has no effect until a new build.
3. In the staging Railway service, set the sealed variable `RECAPTCHA_SECRET_KEY` to the **secret key** of the same reCAPTCHA key. Never put the secret key in Vercel: everything named `VITE_` is published in the site's JavaScript. In the Google Cloud console, the key's **ID** is the site key, not the secret key.

If it still fails:

- **"The captcha check could not run" and no API request:** the browser console logs the hostname and Google's reason. `Invalid site key` means that `VITE_RECAPTCHA_SITE_KEY` is not a v3 site key, for example because it holds the secret key. No reason usually means that the hostname is not listed under Domains.
- **`500 CAPTCHA_NOT_CONFIGURED`:** `RECAPTCHA_SECRET_KEY` is missing in Railway.
- **`403 CAPTCHA_INVALID`:** the Railway log gives the cause. `invalid-input-secret` means a wrong secret; a score below the threshold means that Google judged the visit to be automated.

## Railway health check

The app exposes `GET /healthz`. It returns `200 ready` only when the SQLite connection opens and the initialized `units` table is queryable; otherwise it returns `503 not ready` without exposing database details. In the staging service's Deploy settings, set **Healthcheck Path** to `/healthz`. Do not change production settings as part of staging setup.

## Browser session authentication

The frontend's shared API request helper uses `credentials: 'include'` for guest login and authenticated requests. Set `CORS_ALLOWED_ORIGINS` to the exact Vercel staging origin above. Tomcat issues the single host-only `JSESSIONID` cookie with `Secure`, `HttpOnly`, `Path=/`, and `SameSite=None`; the frontend cannot read that HttpOnly cookie. The readable CSRF token is returned in the login response body and retained in session storage for the `X-XSRF-TOKEN` header.

The staging Vercel project now builds a same-origin `/api/*` rewrite using its existing `VITE_API_BASE_STAGING` value. The browser talks to `https://usefultools-deba.vercel.app/api/...`; Vercel forwards the request to the Railway staging `/api/...` origin. This makes the browser-managed session cookie first-party to the frontend host, while the proxy forwards it to Railway on later API calls. The static Vercel config is generated by `vercel.mjs`; without the staging variable it retains the existing production Railway rewrite. Local Vite development still uses the configured direct staging API value when one is set. Credentialed CORS remains restricted to the configured frontend origin.

## Authentication startup and regression checks

The Railway request log for the reported failure shows the status, catalog, trending, and emote category GETs at `14:50:57.612–14:50:57.614Z`, followed by `POST /api/auth/login-guest` at `14:51:01.234Z`. Those four 401 responses were pre-login requests. The previous frontend treated a username in local storage as an authenticated server session and skipped session validation when a CSRF token was in session storage. A protected page could therefore mount and issue its startup requests before the browser's Railway session had been verified. A global one-shot 401 handler could also consume the first 401 and miss a later real expiry.

Protected routes now wait for one session-status check and CSRF-token restore before rendering. Startup validates the backend session even when the browser could not persist a local username; an `authenticated: false` answer for a visitor without a saved identity leaves the normal login view, while the same answer for a previously saved identity can show the expired-session notice. The server response restores the username and role. A fresh guest login is accepted only when the response confirms `success`, `isGuest`, `role=guest`, a username, and a CSRF token. The auth provider stores username and role as a convenience, while the server session and in-memory auth state remain authoritative. `ProtectedRoute` uses the provider's `isLoggedIn` value, so an authenticated guest passes the same route guard as a registered user while role-specific restrictions remain in place. Session bootstrap 401s and old responses from an earlier auth attempt do not expire the newer authentication state. Backend guest-session attributes are still `username` and `role=guest`; `AuthFilter` recognizes the same session on subsequent API calls. The session-status response returns the authenticated username and role without exposing a session identifier.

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

For staging browser verification, open DevTools Network, clear the log, and use **Continue as Guest**. Confirm login and dashboard API requests use the Vercel `/api/...` path, the guest-login response returns 200, and the browser stores the `JSESSIONID` cookie under the Vercel host. The dashboard should show EmoteUtils and Backend Support as enabled without requesting EmoteUtils categories. Open EmoteUtils and confirm its categories request returns 200 with category data; changing search text or result pages should reuse the loaded category metadata. Open Backend Support and confirm the guest can validate built-in samples while custom validation, generation, and export remain unavailable. Never copy or share the cookie value or CSRF token. The local proxy/configuration changes must be deployed before these checks can verify the updated staging runtime.

## Diagnosis

If Railway reports the container exited, open the staging service's latest deployment and inspect runtime logs from the beginning. The entrypoint reports a missing staging volume mount or a database path outside `/databases` before Tomcat starts. Tomcat logs then identify JDBC and schema initialization failures. Confirm the volume is attached at `/databases`, `RAILWAY_VOLUME_MOUNT_PATH` is populated by Railway, and the three required staging variables above are exact. Never solve startup errors by deleting or replacing an existing database.
