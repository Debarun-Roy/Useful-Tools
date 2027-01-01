# UsefulTools localhost development

## Overview

The repository launcher runs the React 19/Vite client and Java 17 Servlet application on loopback. Tomcat serves the current frontend production build from the root context at `http://localhost:8080`, so refreshing client routes such as `/login` or `/dashboard` returns the React entry point. Vite remains available at `http://localhost:5173` for HMR; its `/api` proxy forwards requests to the same embedded Tomcat runtime. Both services are started by the Python stdlib launcher. Requests remain same-origin in the browser, so the existing session cookie, CSRF and authorization behavior is retained.

The Maven WAR remains the backend artifact and does not package the frontend. For a local run, the launcher copies the built `usefultools-frontend/dist` files into the isolated expanded WAR under `.local/runs/<run-id>/webapp` and registers a local-only SPA route fallback. This does not alter the production Railway or Vercel deployment configuration.

The local profile is explicitly enabled by `scripts/local/dev.py`; it uses `.local/data/UsefulTools.db` and local runtime files. The Railway Dockerfile and `railway.json`, Vercel configuration, and bundled production properties remain the production path. Never copy a production database or credentials into `.local`.

## Prerequisites

- JDK 17 (the Maven project compiles with `--release 17`). Check `java -version` and `javac -version`.
- Maven 3.9 or later, available as `mvn`; check `mvn -version`.
- Node.js 24.x and npm 11.x, as required by the checked-in frontend package metadata. Check `node -v` and `npm -v`.
- Python 3.10+ (stdlib only) and Git. Check `python --version` and `git --version`.
- No separately installed Tomcat is needed: the local launcher embeds Tomcat 11 dependencies. The production image continues to use its existing Tomcat 11 setup. For a manual Tomcat installation, verify `$CATALINA_HOME\bin\version.bat` (PowerShell) or `$CATALINA_HOME/bin/version.sh` (macOS/Linux) reports Tomcat 11.

## Repository preparation

Open a terminal at the repository root (the directory containing `railway.json`). Check the current branch and working tree before building; retain any existing local changes.

```powershell
git status --short --branch
git branch --show-current
```

No branch switch, fetch, pull, commit, or push is needed to run the local environment.

## Backend and complete environment

The launcher builds the WAR with Maven, compiles a small development-only embedded Tomcat runner under `.local`, then starts Tomcat and Vite as owned processes. It binds ports 8080 and 5173 to loopback and refuses occupied ports rather than stopping another process.

From repository root, in PowerShell:

```powershell
python scripts/local/dev.py build
python scripts/local/dev.py start
python scripts/local/dev.py status
```

For a clean, explicit dependency/build/package/deploy sequence, run these commands at the repository root. `dev.py build` runs the frontend build and Maven WAR package, then prepares the embedded Tomcat runner; `start` deploys that WAR plus the built frontend into its isolated ROOT webapp and starts Tomcat and Vite.

```powershell
python scripts/local/dev.py stop
Push-Location .\usefultools-frontend
npm ci
npm run build
Pop-Location
mvn -f .\Useful-Tools\pom.xml package
python .\scripts\local\dev.py build
python .\scripts\local\dev.py start
```

Open `http://localhost:8080/` to use the Tomcat root deployment. `http://localhost:5173/` is the Vite HMR address. The generated WAR is `Useful-Tools\target\UsefulTools.war`; the launcher expands it under `.local\runs\<run-id>\webapp` and overlays the frontend there.

On macOS/Linux use the same commands with `python3`. First build downloads Maven/npm dependencies as needed. Keep the terminal open; `start` returns once both services are ready. Backend and frontend logs are under the reported `.local/runs/<run-id>/` directory. Maven output is under `Useful-Tools/target/`.

The launcher prepares `.local/local.properties` and `usefultools-frontend/.env.development.local` from the safe examples when absent. It does not replace existing copies. The backend configuration overlay accepts only `local_external_integrations=disabled` or `recaptcha`. External integrations default to disabled. To use CAPTCHA locally, provide independent test keys: put the private `RECAPTCHA_SECRET_KEY` in `.local/backend.env`, and the matching public `VITE_RECAPTCHA_SITE_KEY` in the frontend local env file. These files are ignored by Git. Do not use production keys.

The launcher runs `npm ci` from `usefultools-frontend` when the Vite install is missing, preserving the checked-in lockfile. Stop the launcher before repairing dependencies; `build` refuses to run `npm ci` while a registered local frontend may still be using `node_modules`.

Open `http://localhost:8080` for the local root deployment, or `http://localhost:5173` for Vite HMR. Stop the owned local services with `python scripts/local/dev.py stop`; inspect them with `python scripts/local/dev.py status`. If a service exits, inspect its run logs before retrying. The launcher retains logs, database and run records.

## Frontend only

For UI-only work, in a separate terminal:

```powershell
cd usefultools-frontend
npm ci
npm run dev
```

Vite reads `.env.development.local` and binds localhost:5173. `/api` uses the Vite proxy to localhost:8080, so start the backend first using the complete launcher (or keep its backend running). Stop Vite with Ctrl+C. For production build verification run `npm run build` from this directory; build output is `dist/` and is ignored. The checked-in Vercel rewrites remain responsible for production API routing. The Tomcat root deployment is assembled by `dev.py`; deploying the backend WAR alone to another Tomcat does not include the React frontend.

## Local database

Database file: `.local/data/UsefulTools.db`. The backend's existing `DatabaseInitializer` initializes the core schema; the local-only Tomcat runner applies the EmoteUtils migrations and installs its integrity-checked packaged catalog. Creation is lazy on the first SQLite connection; repeated startup is designed to retain existing user data. The launcher sets local-only database configuration and the Java configuration loader rejects a URL or path outside this dedicated file. The local profile enables backend-support and EmoteUtils for local checks; it does not create accounts or copy production rows. Existing authentication and authorization remain required for protected routes.

To back up, stop the services first, then copy the database file to a safe private location. To restore, stop services and copy the backup back to that exact local file. To reset, stop services and manually remove `.local/data/UsefulTools.db` (and its SQLite `-wal`/`-shm` companions if present), then run `start`; initialization recreates a fresh local database. This is destructive to local data. Never target a production path. For read-only inspection, use a SQLite client on `.local/data/UsefulTools.db`; do not edit a live database directly.

## Configuration reference

| Setting | Side | Purpose | Value |
| --- | --- | --- | --- |
| `VITE_API_BASE` | Frontend | API base; proxy-relative in local mode | `/api` |
| `VITE_RECAPTCHA_SITE_KEY` | Frontend | Optional public local CAPTCHA site key | Empty when integration disabled |
| `UT_PROFILE` | Backend launcher | Selects guarded local configuration | Launcher sets `local` |
| `UT_LOCAL_DIR` | Backend launcher | Dedicated runtime/data root | Launcher sets project `.local` |
| `SQLITE_DB_PATH` | Backend launcher | Isolated SQLite file | Launcher sets `.local/data/UsefulTools.db` |
| `SQLITE_DB_URL` | Backend launcher | Explicitly blank in local mode; any URL is rejected | Launcher sets blank |
| `VAULT_MASTER_KEY` | Backend | Encrypts the local password vault | Created by the launcher in `.local/vault.key`; deleting that file makes saved local vault entries unreadable |
| `RECAPTCHA_SECRET_KEY` | Backend | Optional private local CAPTCHA key | `.local/backend.env`; only when integration enabled |
| `CORS_ALLOWED_ORIGINS` | Backend | Hosted override only; local origins are set by AppConfig | Do not set for local launcher |

The launcher clears inherited production database, hosting, Java-agent, CORS and frontend API variables before launching. `VITE_API_BASE` is same-origin `/api`; Vite's dev proxy is not included in production builds.

## Verification checklist

`build` runs Maven WAR packaging, builds the embedded runtime, compiles the runner, and builds the frontend with development mode. `start` checks the frontend response, backend readiness, and an unauthenticated JSON API response through the proxy. `status` checks process ownership and API health. Verify both root delivery and a client-side route at Tomcat (`http://localhost:8080/` and `/login`), plus API responses through both Tomcat and Vite.

Then manually verify login/logout, session cookies and CSRF, role-based access, database-backed tools, and EmoteUtils catalog/categories and private-library behavior with an authorized account. Check browser console and `.local/runs/<run-id>/*.log` for failures. A fresh local database has no user accounts; account creation/login behavior needs a suitable local test path. No automated end-to-end browser/authentication result is claimed by this guide.

## Troubleshooting

- **Java incompatibility:** confirm `java -version` and `javac -version` are JDK 17 and that `JAVA_HOME` points to that JDK; remove conflicting Java options from the launcher environment.
- **Maven/build failure:** inspect the timestamped `.local/verification/*.log`; check Maven access to dependencies and run `mvn -version`.
- **Tomcat startup failure / WAR deployment:** inspect the run's `backend.log`; confirm the WAR built and the runtime classpath completed. The runner requires Tomcat 11 Jakarta APIs.
- **Port conflict:** stop the process that owns 5173 or 8080 yourself, then retry. The launcher deliberately will not kill an unknown process.
- **Missing environment variables:** standard local operation needs no production variables. Check `.local/local.properties` and the two local env templates; only the documented independent CAPTCHA keys are optional.
- **SQLite errors / missing tables:** inspect backend log and confirm `.local/data/UsefulTools.db` is writable. Stop services before reset; startup migrations initialize the schema.
- **CORS errors:** use one hostname consistently (for example, `localhost`, not a mix of `localhost` and `127.0.0.1`). The Vite proxy handles API traffic at port 5173; the Tomcat root at port 8080 serves the API same-origin.
- **Guest login shows “Could not reach the server” / Vite logs `ECONNREFUSED` or returns 502 for `/api/auth/login-guest`:** this means Vite is running but Tomcat is not reachable at `localhost:8080`. Run `python scripts/local/dev.py status`; if the local run is stopped, use `python scripts/local/dev.py start` to launch both services. If it reports port 5173 occupied, stop only the Vite process belonging to this repository (inspect its command line with `Get-CimInstance Win32_Process -Filter "name='node.exe'" | Select-Object ProcessId,CommandLine`) and retry `start`. The launcher never kills an unknown port owner. Avoid starting only `npm run dev` when testing backend-backed features. The public `POST /api/auth/login-guest` should return 200 and set the localhost session and CSRF cookies.
- **404:** APIs are under `/api` and EmoteUtils under `/api/emotes/*`. The local Tomcat root serves frontend files copied from `usefultools-frontend/dist`; run `python scripts/local/dev.py build` after frontend changes, then restart. Vite at 5173 serves its own HMR frontend. A standalone backend WAR does not contain the React app.
- **500/API unavailable:** inspect `backend.log`; check schema initialization and `status`. The launch readiness probe expects a JSON 401 for protected backend-support catalog.
- **npm install errors:** use Node 24 and npm 11, then run `npm ci` from `usefultools-frontend`.
- **Windows `EPERM` unlinking `rolldown-binding.win32-x64-msvc.node`:** npm cannot remove the existing native Rolldown binary. A live Node/Vite process, IDE process, or antivirus/indexer may hold it; the same message can also indicate an OS permission/security-policy denial. The launcher preserves npm's full log and reports the exact path, and does not retry or delete `node_modules` automatically.
  1. From the repository root, run `python scripts/local/dev.py stop`, then `python scripts/local/dev.py status` and confirm it reports stopped.
  2. Inspect likely processes: `Get-Process node -ErrorAction SilentlyContinue | Select-Object Id,Path,StartTime`. For command lines, use `Get-CimInstance Win32_Process -Filter "name='node.exe'" | Select-Object ProcessId,CommandLine`. Stop only a process whose command line identifies this repository's Vite/npm run, using `Stop-Process -Id <PID>`; leave unrelated Node processes running.
  3. If no owned Node process remains, use Resource Monitor (`resmon.exe`, CPU tab, Associated Handles search) or Sysinternals Process Explorer (Ctrl+F) to search for `rolldown-binding.win32-x64-msvc.node`. Close the specific owning application normally. If endpoint protection owns the handle, allow its scan to finish or consult the administrator; do not disable protection.
  4. From the repository root, retry `npm ci` in the frontend: `Push-Location usefultools-frontend; npm ci; Pop-Location`. Keep `package-lock.json`; do not substitute `npm install` or clear the global npm cache. Once the lock is released, `npm ci` repairs the incomplete `node_modules` tree.
  5. Verify with `npm run test` and `npm run build` from `usefultools-frontend`, then run `python scripts/local/dev.py build` and `python scripts/local/dev.py start` from the repository root.
  6. If unlink still fails with no process handle, inspect the file and parent ACLs using `Get-Acl`/`icacls` and check endpoint-protection history. The launcher reports the npm log path under `.local/verification`; preserve that log when requesting IT help. Do not run as Administrator by default and do not remove the dependency directory while a handle is open.
- **File permissions:** ensure the workspace and `.local` are writable by your user; do not run the app elevated.
- **Authentication/session issues:** use one hostname consistently (`localhost`), clear stale localhost cookies, and inspect CSRF/session responses. Do not disable auth filters for local testing.

## Production safety

The local launcher requires the guarded `local` profile and loopback runner; it refuses hosted Railway/Vercel environments, clears inherited production selectors, binds only loopback, and enforces the `.local/data/UsefulTools.db` path. Local CORS origins and external-integration settings are selected only by the local profile. Existing Railway and Vercel files and production build configuration are untouched. Never commit `.env` secrets, `.local/backend.env`, database files, logs, or copied production data. Before a production build, inspect its API configuration and use the existing production Vercel rewrite; do not set a localhost API URL in production configuration.

## Git state

The implementation is local and uncommitted. No commit, push, merge, or rebase is part of these instructions.
