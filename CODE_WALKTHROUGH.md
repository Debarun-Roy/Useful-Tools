# UsefulTools – Codebase Walkthrough

## Project Overview

UsefulTools is a browser-based collection of utilities with a React client and a Java Servlet application. The frontend is built with Vite; the backend is packaged as a WAR for Tomcat and persists application data in SQLite. The current branch, `feature/EmoteUtils`, adds an EmoteUtils catalog and private user library to the existing application.

Users navigate utility pages in React. Pages that need server data call the shared API under `/api`; the servlet application applies request filters, handles business logic and accesses SQLite. EmoteUtils combines a Unicode-aware catalog with account-owned entries. Its route is protected, and private operations are enforced by the backend as well as represented in frontend state.

Repository: [Useful-Tools on feature/EmoteUtils](https://github.com/Debarun-Roy/Useful-Tools/tree/feature/EmoteUtils)

## Architecture

```mermaid
flowchart LR
  Browser[React + Vite] -->|/api requests, cookies| Filters[Servlet filters]
  Filters --> Servlet[Java Servlet endpoints]
  Servlet --> Services[Application services and DAOs]
  Services --> SQLite[(SQLite)]
  Browser -->|local page state and validation| EmoteUI[EmoteUtils components]
  EmoteUI -->|catalog and private library API| Servlet
```

The flow shows EmoteUtils requests. The UI also performs local query and draft operations; persisted catalog and private-library data are served by Java endpoints.

| Path | Responsibility |
| --- | --- |
| `usefultools-frontend/src` | React entry point, routes, reusable components, API utilities and pages |
| `Useful-Tools/src/main/java` | Servlet controllers, domain/service code, common infrastructure and DAOs |
| `Useful-Tools/src/main/resources` | SQL resources and packaged data such as the emote Unicode policy |
| `Useful-Tools/src/main/webapp/WEB-INF` | Servlet/filter mappings and web configuration |
| `Useful-Tools/src/test/java`, `usefultools-frontend/tests` | Backend and frontend tests |
| `docs/03_EmoteUtils/catalog` | Catalog source assets referenced by Maven |

Frontend startup is `usefultools-frontend/src/main.jsx`; `App.jsx` configures routes, including lazy-loaded, protected `/emote-utils`. Backend mappings are in `Useful-Tools/src/main/webapp/WEB-INF/web.xml`.

## Backend

The backend is a Java 17 Maven web application using Jakarta Servlets on Tomcat 11. `web.xml` declares servlet mappings and filter order. Shared filters cover CORS, authentication, CSRF and security headers; EmoteUtils adds `EmoteFilter`, and `EmoteServlet` dispatches its requests.

The servlet is mapped at `/api/emotes/*`:

| Path | Methods | Behavior |
| --- | --- | --- |
| `/api/emotes/categories` | GET | Categories for the active catalog, optionally filtered by type |
| `/api/emotes/catalog` | GET | Bounded catalog page and metadata |
| `/api/emotes/mine` | GET, POST | List or create the authenticated user's private entries |
| `/api/emotes/mine/{id}` | PUT, DELETE | Update or remove an owned entry, using revision information |

`EmoteQuery` rejects unknown and duplicate parameters, validates types and booleans, bounds page size and offset, and decodes percent-encoded UTF-8. Catalog responses contain items, total, limit, offset, hasMore and catalogVersion. Stale requested versions return a conflict. Failures map to status/code responses rather than exposing SQL exception text.

Private writes are guarded by `PrivateValidation` and `PrivateService`. The servlet bounds request bodies, requires JSON for writes, checks methods and content encoding, applies a per-owner write rate limit, and uses revision values for update/delete concurrency. Guests may read the public catalog but cannot use the private library. Private service operations resolve the account owner and use transactions. Validation uses packaged Unicode range data and checks values and fields. The application uses session authentication; the shared frontend API client sends credentials.

## EmoteUtils feature

EmoteUtils lets users browse and search emoji, ASCII emoticons, kaomoji and symbols, and keep a private, account-owned collection. `EmoteUtilsPage.jsx` is the user-facing page; `PrivateLibrary.jsx` separates private collection interactions. `query.js` handles URL query parsing and serialization; `privateValidation.js` provides draft validation and Unicode text helpers; `draftMemory.js` handles draft remember, resume, expiry, clear and login flows. The page also contains a Unicode 17 data resource.

Catalog data is database-backed, not a React-only list. The Java service selects the active validated catalog version, validates categories and subgroups, filters and pages results, and returns version metadata. `001-catalog.sql` defines versions, active version, hierarchical categories, entries and tags. Constraints and triggers prevent activating an unvalidated catalog; indexes support page ordering and qualification filtering. Catalog import, seed, migration and DAO responsibilities are split across `CatalogImport`, `CatalogSeed`, `EmoteMigration` and `CatalogDao`.

Private entries use `emote_user_entry`, keyed by UUID and linked to `user_table(username)`. The schema stores name, value, hash, kind, category, tags JSON, timestamps and revision. Owner plus value hash is unique, preventing duplicate values per account. The feature integrates with existing account sessions but has a dedicated data model and service path. Unicode values are processed as code points rather than assumed to be single UTF-16 characters.

The UI provides immediate validation and draft handling; the server repeats validation at the trust boundary. Ownership and write validity are not left to browser checks. The catalog and private entries persist in SQLite; no external emote API is called by the request path.

## Database and persistence

SQLite connections use shared `DatabaseUtils`; `EmoteDb` configures foreign keys and a busy timeout and provides explicit transaction handling with rollback on failure. Callers use try-with-resources for connections and statements. Emote migrations and catalog SQL are in backend resources. Only a validated catalog version can become active. Private user entries reference the existing user table.

Database location is configuration-driven, including `SQLITE_DB_PATH` in the container setup. The Dockerfile expects a pre-provisioned database on persistent storage and exits if the file is missing. Production database contents and deployment state cannot be inferred from source.

## Frontend

The client uses React 19, React Router 7 and Vite. `App.jsx` lazy-loads pages and wraps protected pages in `ProtectedRoute`. Shared API behavior is in `src/api/apiClient.js`; `apiBase.js` resolves `VITE_API_BASE` with same-origin `/api` fallback and local-origin handling. EmoteUtils uses this shared client.

State is split between page state, URL query state and reusable contexts/hooks. EmoteUtils keeps filters serializable in the URL; its private-library component handles library actions, while draft helpers keep draft operations separate from rendering. Frontend tests cover query canonicalization, private Unicode validation and draft isolation.

## Configuration and deployment

`Useful-Tools/pom.xml` targets Java release 17, creates `UsefulTools.war`, and declares Servlet, Gson and SQLite JDBC dependencies. The Dockerfile builds with Maven on Temurin 17 and runs the WAR on Tomcat 11. Root `railway.json` selects the Dockerfile builder and points to `Useful-Tools/Dockerfile`, documenting a Railway-oriented backend container configuration.

The frontend package declares Node.js 24 and npm 11 and provides `dev`, `build`, `preview`, `test` and `lint` scripts. A Vercel project/deployment configuration was not found in the inspected repository files, so production hosting settings and environment values cannot be verified here. Do not place secret values in frontend environment variables.

## Key implementation files

| File | Responsibility and engineering relevance |
| --- | --- |
| [EmoteServlet.java](https://github.com/Debarun-Roy/Useful-Tools/blob/feature/EmoteUtils/Useful-Tools/src/main/java/emotes/EmoteServlet.java) | Routes catalog and private operations, checks methods, bounds request bodies and maps failures to HTTP responses. |
| [EmoteService.java](https://github.com/Debarun-Roy/Useful-Tools/blob/feature/EmoteUtils/Useful-Tools/src/main/java/emotes/EmoteService.java) | Applies catalog access, version, category and search rules and builds paginated response data. |
| [PrivateService.java](https://github.com/Debarun-Roy/Useful-Tools/blob/feature/EmoteUtils/Useful-Tools/src/main/java/emotes/PrivateService.java) | Encapsulates owner-scoped private persistence and transactional operations. |
| [EmoteUtilsPage.jsx](https://github.com/Debarun-Roy/Useful-Tools/blob/feature/EmoteUtils/usefultools-frontend/src/pages/EmoteUtilsPage/EmoteUtilsPage.jsx) | Main user-facing catalog experience and integration point for query and private-library behavior. |
| [PrivateValidation.java](https://github.com/Debarun-Roy/Useful-Tools/blob/feature/EmoteUtils/Useful-Tools/src/main/java/emotes/PrivateValidation.java) | Server-side Unicode and field validation at the API boundary. |

Other feature files include `EmoteQuery.java`, `EmoteDb.java`, `EmoteMigration.java`, `PrivateLibrary.jsx`, `privateValidation.js`, `draftMemory.js`, `query.js`, `EmoteTest.java` and `PrivateTest.java`. Linked source paths above exist in this checkout.

## Running the Project

### Prerequisites

Java 17 is configured for the Maven backend. The frontend package declares Node.js 24 and npm 11. The backend container uses Tomcat 11. SQLite is accessed through JDBC; a separate SQLite CLI is not required for application requests.

### Backend setup

From the repository root:

```bash
cd Useful-Tools
mvn clean package
```

Deploy `target/UsefulTools.war` to Tomcat 11. Configure the database path using supported backend configuration; the checked-in container defaults to `/databases/UsefulTools.db` and requires a provisioned file before startup. The repository does not provide a universal local database seed command or production database contents. Verify deployment with an `/api` request using a valid session.

### Frontend setup

```bash
cd usefultools-frontend
npm install
npm run dev
```

The client uses `VITE_API_BASE` where configured and otherwise resolves to `/api`; local origins are handled by `apiBase.js`. Align backend/frontend origins with CORS and cookie settings. Sign in and open `/emote-utils` to verify protected page and catalog requests.

### Deployment overview

`railway.json` invokes the repository Dockerfile. The image builds the Java WAR and runs Tomcat, expecting persistent database provisioning. No production Railway values or credentials are verified in source. The repository has Vite scripts but no checked-in Vercel project configuration, so production Vercel settings cannot be verified.

## Branch-specific changes and verification limits

The local `main` branch was available for read-only comparison. This branch includes EmoteUtils Java catalog/private services, migrations, SQL resources, React page/helpers and focused tests, along with other changes beyond EmoteUtils. This walkthrough describes the checked-out feature implementation rather than treating the branch as an EmoteUtils-only diff. Production host settings and provisioned database contents are outside the repository and are not claimed as verified.
