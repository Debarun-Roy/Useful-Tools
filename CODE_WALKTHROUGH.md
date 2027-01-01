# UsefulTools – Codebase Walkthrough

## Project Overview

UsefulTools is a full-stack collection of browser-based utilities. Its React interface exposes calculators, number analysis, unit conversion, text and developer tools, account/profile screens, and a password vault. Some operations are performed entirely in the browser; others call Java servlets for calculation, validation, account features, reference data, and persistence.

The frontend is a Vite application in `usefultools-frontend/`. The backend is a Maven WAR project in `Useful-Tools/`, using Jakarta Servlets on Tomcat and SQLite through JDBC. A typical server-backed flow is: a page collects user input, a shared API client sends an HTTP request under `/api`, servlet filters apply cross-cutting checks, a mapped servlet validates/processes the request and may call a DAO, and the servlet serializes a JSON response. For persisted features, DAOs execute SQL against SQLite.

This codebase demonstrates practical HTTP integration, structured JSON exchange, SQL-backed persistence, and deployment configuration. It does not implement AI, LLM, or machine-learning features.

## Architecture

```mermaid
flowchart LR
  U[Browser] --> R[React 19 app\nVite development server / built assets]
  R -->|fetch /api/*, JSON or form data| F[Servlet filter chain\nCORS, auth, CSRF, role, metrics]
  F --> S[Jakarta servlet endpoints\nTomcat 11]
  S -->|service / utility calls| B[Java business logic and DAOs]
  B -->|JDBC| DB[(SQLite file)]
  B --> S
  S -->|JSON response envelope| R
  R -. local development proxy .-> T[Tomcat :8080]
  R -. deployed /api rewrite .-> RW[Vercel rewrite]
  RW -.-> S
  S -. Railway Dockerfile .-> VOL[(Railway-mounted /databases volume)]
  DB --- VOL
```

The diagram reflects the configured request paths: Vite proxies `/api` to the local Tomcat context during development; the frontend's Vercel configuration rewrites `/api/:path*` to the Railway service. Railway builds from `Useful-Tools/Dockerfile`, which packages a WAR into Tomcat and prepares `/databases` for SQLite. Durable persistence depends on the Railway service having a volume mounted at that path; the repository's Dockerfile describes the mount target but cannot establish or verify the live Railway volume settings.

The backend's `web.xml` orders filters for cookie attributes and security headers, CORS, authentication, guest/admin restrictions, CSRF, and metrics. Servlets use `@WebServlet` paths. JSON serialization uses Gson. Maven targets Java 17; the Docker image uses Tomcat 11 with JDK 17. The frontend uses React 19, React Router 7, and Vite 8 as declared in `package.json`.

## Backend Design

### Servlet Controllers and Request Handling

Servlet classes under `Useful-Tools/src/main/java` are grouped by feature and generally map directly to `/api/...` routes using `@WebServlet`. Examples include `calculator.controller.SimpleCalculatorController`, `unitconverter.controller.UnitsListController`, and authentication, favorites, activity, feedback, formatter, and admin controllers. `web.xml` registers the filter chain separately so its order is explicit.

Controllers read query parameters, form fields, or JSON bodies depending on the endpoint. They set response content type/encoding, choose HTTP status codes, and serialize results with Gson. `common.ApiResponse` supplies the common `{ success, data, error, errorCode }` envelope used by many endpoints. Feature-specific behavior is delegated to services, utilities, or DAOs where the implementation provides them; some simpler servlets also contain their request-specific logic directly.

### Business Logic

The calculator package separates endpoint classes from services such as `CalculatorService`, `FinancialCalculatorService`, and `ComplexNumberService`; supporting expression parsing and operation implementations live in utility, registry, function, and operator packages. Persistence code is generally in `dao` packages. `common.DatabaseUtils` centralizes SQLite JDBC connection acquisition and configuration lookup. The structure is feature-oriented rather than a single universal service/repository framework.

### API Design

Representative routes verified from servlet annotations and handlers:

| Endpoint | HTTP Method | Purpose | Implementation |
|---|---|---|---|
| `/api/calculator/simple` | POST | Evaluate a standard calculator expression | `calculator.controller.SimpleCalculatorController` (inherited request handling in `AbstractCalculatorController`) |
| `/api/calculator/validate` | GET | Validate an expression, optionally by mode | `calculator.controller.ValidateExpressionController` |
| `/api/units/list` | GET | Return unit conversion reference rows | `unitconverter.controller.UnitsListController` |
| `/api/activity/log` | POST | Record user activity | `activity.controller.ActivityLogController` |
| `/api/user/profile` | GET | Return profile data | `user.controller.UserProfileController` |
| `/api/passwords/update` | PUT | Update a vault entry | `passwordgenerator.controller.UpdateVaultEntryController` |

A concrete unit-data request follows this path: `UnitConverterPage` calls `fetchUnits()` from `apiClient.js`; that helper invokes `request('/units/list')`, which resolves to `/api/units/list`. Tomcat runs the request through the configured filters, dispatches it to `UnitsListController.doGet`, and the controller calls `UnitsDAO.getAllUnits()`. The DAO queries SQLite and returns rows as maps; the servlet wraps them in `ApiResponse.ok(...)`, Gson serializes the envelope, and the page uses the returned metadata for grouping and client-side conversion.

### Error Handling

The implementation includes input checks in feature controllers/services, standardized success/error envelopes through `ApiResponse`, HTTP status selection, and filter-level rejection for authentication, role, CSRF, rate-limit, and guest restrictions. Many database paths use try-with-resources; other older DAO paths manually close resources or catch SQL exceptions and log stack traces. The shared frontend client parses response text as JSON and converts non-JSON bodies to an error-shaped object; callers can respond to failed HTTP requests and unauthorized sessions.

Safeguards are not uniform across every legacy controller or DAO: some database failures are printed and converted to empty/default results, and the code does not provide one centralized exception-to-HTTP mapping for all endpoints. This is an observable consistency opportunity, not a claim that all failures are currently handled identically.

## Frontend Integration

`src/main.jsx` mounts the app with React `createRoot`, `StrictMode`, and the reCAPTCHA provider. `src/App.jsx` composes browser routing, authentication and theme providers, public account routes, protected tool routes, admin routes, and lazy-loaded feature pages. `src/auth/AuthContext.jsx` and `src/components/ProtectedRoute.jsx` coordinate session-aware navigation.

`src/api/apiClient.js` is the main HTTP integration module. It centralizes fetch options, JSON/form encoding, response parsing, credentials, CSRF headers, and API helper functions. `src/api/apiBase.js` resolves `VITE_API_BASE` with a `/api` fallback and guards against unexpected cross-origin configuration. The Vite dev server is configured on port 3000 and proxies `/api` to `http://localhost:8080/UsefulTools`. The frontend also reads `VITE_RECAPTCHA_SITE_KEY` in `main.jsx`. Vercel's rewrite configuration routes production `/api` calls to the configured Railway backend URL.

For example, the unit converter page loads reference data on mount through `fetchUnits()`. The shared client issues a GET; the page processes the returned data into its UI and performs conversion arithmetic locally using each unit's factor and offset. React components use local state and hooks for interaction; application-wide auth and theme state use context. Loading and error behavior exists in individual pages and shared client handling, though it is feature-specific rather than one uniform data-fetching framework.

## Database Design

SQLite is accessed through `common.DatabaseUtils`, which loads the JDBC driver and resolves the URL in this order: `SQLITE_DB_URL`, `SQLITE_DB_PATH` (prefixed with `jdbc:sqlite:`), then the required `sqlite3_url` property. The deployed default points at `/databases/UsefulTools.db`. Connection acquisition creates parent directories when needed. The Dockerfile loads `schema.sql` into that path only when the file does not already exist, then starts Tomcat. That file holds table definitions only, so a new deployment starts with no accounts or user data; the application also creates several feature tables as needed. `DatabaseInitializer`, a servlet context listener, creates selected tables at startup and seeds `units` from bundled `src/main/resources/units.sql` only when it is empty.

The database is file-backed, not an external managed database service. In Railway, the file survives container replacement only if the service is configured with a persistent volume at `/databases`; that live setting is not included in the repository and should be confirmed in Railway before relying on durability.

Representative schemas visible in initialization SQL and DAO statements:

| Table | Key columns / purpose |
|---|---|
| `units` | `unit_id`, `label`, `category`, `unit_type`, `symbol`, `factor`, `offset`; shared conversion reference data, unique by unit and type |
| `calc_history` | `id`, `username`, `expression`, `result`, `calculated_at`; per-user calculator history |
| `expr_table` | `expression` primary key and `result`; legacy expression/result storage retained by `ComputeDAO` |
| `regex_patterns` | `id`, `username`, `pattern`, optional description/category/example, timestamps; unique per user and pattern |
| `user_activity` | Created by `ActivityDAO` for user activity records; exact operations are implemented in that DAO |
| `user_favorites` | Created by `FavoritesDAO` for user tool favorites and ordering |

The project contains additional account, vault, financial calculation, feedback, metrics, and admin-related tables, created in their corresponding DAOs or in the imported `schema.sql`. This summary is representative, not an exhaustive normalized data model; no foreign-key relationship should be inferred from the listed tables without checking each definition.

For calculator history, `ComputeDAO` creates the history schema if absent, inserts expression/result/timestamp for a username available through `UserContext`, and fetches a user-scoped, newest-first paginated result using prepared statements. In `UnitsDAO`, a read query returns ordered reference rows; conversion itself happens in the frontend. DAO resource handling varies: try-with-resources is used in many newer methods, while some older methods do not close every statement/result set with the same discipline.

## Code Organisation

The repository root contains two application projects and shared deployment configuration. The backend follows Maven's standard `src/main/java`, `src/main/resources`, and `src/main/webapp` layout. Java packages group code by feature (`calculator`, `passwordgenerator`, `numberanalyzer`, `formatter`, `favorites`, `activity`, `unitconverter`) alongside cross-cutting `common` classes. Within features, `controller`, `service`, `dao`, `utilities`, and related packages indicate responsibility boundaries. The React application keeps pages, reusable components, hooks, auth, theme, API helpers, and utilities under `usefultools-frontend/src`.

```text
Useful-Tools/
  pom.xml
  Dockerfile
  src/main/java/
    common/                 # API response, config, DB access, filters, DAOs
    calculator/             # servlets, services, expression logic, DAOs
    passwordgenerator/      # auth/vault controllers, DAOs, utilities
    numberanalyzer/         # analyzer controllers and services
    unitconverter/          # units endpoint and DAO
  src/main/resources/units.sql
  src/main/webapp/WEB-INF/web.xml
usefultools-frontend/
  package.json
  vite.config.js
  vercel.json
  src/main.jsx
  src/App.jsx
  src/api/                  # API base and shared client
  src/auth/                 # auth context/hooks
  src/pages/                # routed tool and account pages
  src/components/           # shared UI
railway.json
```

Naming and directory conventions make feature ownership and request-to-DAO paths discoverable. There is meaningful separation in areas such as calculator services and DAOs, with `ApiResponse` and `DatabaseUtils` providing shared helpers. The repository also contains legacy variations in resource management and error handling, and configuration documentation is split between code comments and deployment files. These are maintainability observations based on the implementation, not claims of automated enforcement.

## Selected Implementation

Repository: [Debarun-Roy/Useful-Tools](https://github.com/Debarun-Roy/Useful-Tools). The source links below use the verified `main` branch paths.

1. [`Useful-Tools/src/main/java/calculator/controller/AbstractCalculatorController.java`](https://github.com/Debarun-Roy/Useful-Tools/blob/main/Useful-Tools/src/main/java/calculator/controller/AbstractCalculatorController.java) — Shared POST request handling for calculator controllers. It demonstrates parsing, evaluation delegation, response handling, and reuse across concrete calculator endpoints.
2. [`Useful-Tools/src/main/java/calculator/service/CalculatorService.java`](https://github.com/Debarun-Roy/Useful-Tools/blob/main/Useful-Tools/src/main/java/calculator/service/CalculatorService.java) — Calculator evaluation logic behind the controller boundary, supported by the expression parsing and registry utilities. Useful example of isolating domain work from HTTP handling.
3. [`Useful-Tools/src/main/java/calculator/dao/ComputeDAO.java`](https://github.com/Debarun-Roy/Useful-Tools/blob/main/Useful-Tools/src/main/java/calculator/dao/ComputeDAO.java) — SQLite schema setup, prepared-statement inserts, user-scoped history queries, pagination, and JDBC resource handling.
4. [`Useful-Tools/src/main/java/unitconverter/controller/UnitsListController.java`](https://github.com/Debarun-Roy/Useful-Tools/blob/main/Useful-Tools/src/main/java/unitconverter/controller/UnitsListController.java) — A compact servlet example showing a GET endpoint, DAO integration, a JSON response envelope, and explicit success/failure status handling.
5. [`Useful-Tools/src/main/java/common/DatabaseUtils.java`](https://github.com/Debarun-Roy/Useful-Tools/blob/main/Useful-Tools/src/main/java/common/DatabaseUtils.java) — Centralizes SQLite connection creation and environment/property-based path resolution. It is infrastructure code supporting database integration across features.

## Running the Project

### Prerequisites

- JDK 17, matching the Maven compiler target and Docker build image.
- Maven 3.9-compatible tooling to build the WAR (the container uses Maven 3.9).
- Apache Tomcat 11 for local servlet runtime, matching the deployment image.
- Node.js/npm compatible with the declared Vite 8 toolchain. The repository does not pin a Node version.
- SQLite is bundled as a JDBC dependency; the container additionally installs the `sqlite3` command-line tool to load the empty structure in `schema.sql` when available.

### Backend Setup

From `Useful-Tools/`, build the WAR:

```bash
mvn clean package
```

The artifact is `target/UsefulTools.war`. Deploy it to Tomcat's `webapps` directory; the WAR name yields the `/UsefulTools` context path in a standard local Tomcat setup. The configured properties resource is `src/main/java/passwordgenerator/properties/config.properties` and is copied by the Maven resource rules. For a local database path, `DatabaseUtils` supports `SQLITE_DB_URL` or `SQLITE_DB_PATH`; if neither is set, it uses the packaged `sqlite3_url` property. Keep the database file in a writable local path. On startup, the context listener creates selected schemas and seeds units if empty.

With Tomcat listening on port 8080 and the application deployed at `/UsefulTools`, verify a read endpoint at `http://localhost:8080/UsefulTools/api/units/list`. A successful response is JSON using the API response envelope.

### Frontend Setup

From `usefultools-frontend/`:

```bash
npm install
npm run dev
```

Vite uses port 3000 and proxies `/api` to `http://localhost:8080/UsefulTools`, so run the backend at that context path for the checked-in development configuration. Open the Vite URL shown in the terminal. `VITE_API_BASE` can supply an API base, while `VITE_RECAPTCHA_SITE_KEY` is read by the React entry point; no secret values are documented here. `npm run build` creates the production frontend bundle. Verify communication by opening a server-backed page such as the unit converter and observing the `/api/units/list` request in the browser network panel.

### Deployment Overview

Railway's root `railway.json` selects the Dockerfile builder and `Useful-Tools/Dockerfile` with `Useful-Tools` as build context. The Dockerfile builds the WAR with Maven, places it as Tomcat's root application, exposes port 8080, and conditionally loads the empty structure in `schema.sql` into `/databases/UsefulTools.db`. Railway volume attachment and environment-variable values are external service settings and are not verifiable from this repository.

The frontend's `usefultools-frontend/vercel.json` rewrites `/api/:path*` to the configured Railway backend and routes other paths to `index.html` for the React app. Vercel project build settings and production environment values are not supplied in the repository, so deployment credentials or dashboard steps cannot be specified from source alone.

