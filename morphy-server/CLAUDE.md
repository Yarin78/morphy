# morphy-server

Spring Boot REST API that wraps the morphy-cbh library, exposing ChessBase database operations over HTTP.

## Build & Run

```bash
cd morphy-server
mvn spring-boot:run        # Start on port 8080
mvn spring-boot:run -Dspring-boot.run.profiles=local   # As on the user's machine (see below)
mvn test                   # Run tests
```

## Tech Stack

- **Spring Boot 3.4.1** with embedded Tomcat
- **Java 21**
- Configuration in `application.properties`

## Configuration

- **Port**: 8080
- **Database config**: Loaded from `test-databases/databases.json` at startup. Each entry has a `displayName` and a `path` (the format follows from its extension), and optionally `readOnly` and `createIfMissing`. Databases open on first access; a missing one is created empty only with `createIfMissing`, and otherwise fails to open
- **Position indexes**: Defined in `test-databases/position-indexes.json` (and the git-ignored `position-indexes.local.json` next to it; property `app.position-indexes.config`), in parallel to the databases. Each entry, keyed by its id, has a short `name` (its pill in the Games pane), a `database` id, optionally a `filter` of the games it holds (in the game search's language, e.g. `"tournament.time:normal rating:2300..,mode=both"`) and optionally a `path` (default: next to the database, `<name>.<id>.positions`). A database can have several; an index of several databases is meant for later
- **Freshness check**: 600,000ms (10 min) - reopens stale database connections
- **Allowed paths**: Configurable for security when registering/creating databases

### The `local` profile (`--spring.profiles.active=local`)

The server on the user's own machine, which the desktop app runs and the web app can use as a companion (`application-local.properties`, `se.yarin.morphy.server.local`):
- **Home** (`app.home`, default `~/Library/Application Support/Morphy`, `AppHome`): `databases.json` (created on first start with one empty database, "My Games"), `position-indexes.json`, `recent-files.json`, `access-token`, `logs/`, and `run/` (a lock, so only one server uses a home at a time, and `server.json` with the `port`, `pid` and `url` of the running server, removed when it stops). Relative database paths are relative to the home
- **Listens** on 127.0.0.1, port 47470 by default; `--server.port=0` takes any free port, which `run/server.json` tells
- **Access token** (`LocalAccess`, `LocalAccessFilter`): `app.local.token` if given, otherwise the home's `access-token`. Every request but `/api/health` and CORS preflights needs it: as `Authorization: Bearer`, or as the cookie `morphy_token_<port>`, which a page's URL with `?token=` sets (redirecting to itself without it). The Host header must be 127.0.0.1, localhost or [::1] on the server's port (against DNS rebinding). The server logs the URL to open it at
- **Opened files**: `POST /api/databases/open` opens database files by their path (`app.databases.open-files`)
- **Pairing** (`PairingController`, `PairedSites`): a site's web app sends the browser to `GET /pair?origin=&return=`, a page (the only one without the token, and not frameable) asking the user whether the site may use the server; allowed, the site is remembered in the home's `paired-sites.json`, its pages may call the API (CORS), and the browser goes back with the token in the URL's fragment (`#morphy-token=…&morphy-server=…`). `GET`/`DELETE /api/paired-sites` lists and unpairs them. The origin must be https (or http on the machine), and the page to go back to on it
- **Web app**: a jar built with the `with-ui` Maven profile (`mvn package -pl morphy-server -am -Pwith-ui`, after `npm install` in `apps/`) serves the web app from `static/`

### The `public` profile (`--spring.profiles.active=public`)

The public server, `application-public.properties` and `se.yarin.morphy.server.auth` (`SecurityConfig`):
- **Sign-in** with Google (Spring Security's OAuth2 login, the code flow), only for the emails in `app.auth.allowed-emails` (a JSON array, read again when it changes; `AllowedEmails`, `AllowedOidcUserService`). Signed in, the user gets the server's own token (`AuthTokens`, a JWT signed with `app.auth.token-secret`, good for 30 days) in the `morphy_auth` cookie, and goes back to the web app (`app.auth.web-app-url`); `AuthTokenFilter` signs every request in by that cookie or a bearer token, and checks the list again. A refused sign-in goes to the web app with why in `login-error`
- **The API** needs a sign-in, except `/api/health`, `/api/server` and `/api/auth/**`, and answers 401 without one; it's **read-only**: only GETs, except that the admins (`app.auth.admins`) may build and update position indexes and use `/debug` (403 otherwise)
- `GET /api/auth/me` (who is signed in, or 401), `POST /api/auth/logout` (forgets the cookie), `GET /auth/token?return=<url>` (signs in if need be, then sends the browser back to the URL with a token in its fragment, `#morphy-token=…&morphy-server=…`; only to pages on the user's machine and `app.auth.token-return-origins`)
- Its secrets (the Google client, the token secret) come from the environment or `config/application-public.properties` where it runs (see `morphy-server/config-example/`). Behind nginx, `server.forward-headers-strategy=framework` makes it see the address the browser used

Every other profile lets every request through Spring Security (`SecurityConfig.openServer`).

Every response is cross-origin isolated (`CrossOriginIsolationFilter`), as the web app's multi-threaded engine needs. The sites whose pages may call the API are those of `app.cors.allowed-origins` and the paired ones (`WebConfig`, applied by Spring Security, private network preflights included); any page may call `/api/health`.

## Architecture

Standard 3-tier Spring MVC:
1. **Controllers** (`@RestController`) - HTTP request handlers
2. **Services** (`@Service`) - Business logic, transaction management, DTO conversion
3. **DatabaseService** - Database lifecycle: lazy opening, freshness checks, connection pooling

All database access through explicit transactions:
```java
databaseService.withReadTransaction(databaseId, txn -> { ... })
databaseService.withWriteTransaction(databaseId, txn -> { ... })
```

See @GAME_DTO_USAGE.md for DTO conversion details.

## API Endpoints

### Database Management
- `GET /api/databases` - List all databases, each with its `source`: `config`, or `file` for a file opened by its path (listed after the configured ones, most recently opened first); and `canOpenFiles`, whether the server opens files by their path
- `GET /api/databases/{id}` - Get database details
- `POST /api/databases/open` - Open a database file by its `path` (optionally `readOnly`) without adding it to the configuration; only in the local profile (403 otherwise). Its id is `file-` and the first 16 hex digits of the SHA-256 of its real path, so the same file always gets the same id; a configured database's id can't start with `file-`. Opened files are remembered in `app.databases.recent-files` (the last 50); registering one makes it a configured database instead
- `POST /api/databases` - Create new database
- `POST /api/databases/register` - Register existing database
- `POST /api/databases/{id}/refresh` - Force reload
- `DELETE /api/databases/{id}` - Unregister, or forget an opened file (files preserved)

### Games (`/api/databases/{id}/games`)
- `GET /` - List games (cursor-based pagination)
- `GET /{gameId}` - Get single game (with `?includeMoves=true`)
- `GET /count` - Total game count
- `GET|POST /search` - Advanced search with filter DSL, sorting, pagination, debug query plans
- `POST /` - Add game
- `PUT /{gameId}` - Replace game

### Position indexes (`/api/position-indexes`)
- `GET /` - The defined indexes, each with its status: `ready`, `missing`, `stale` (its database changed since it was built, or it was built with another filter), `building` (with the build's progress) or `failed`
- `GET /{id}` - One index and its status
- `GET /{id}/search?fen=&sortBy=&offset=&limit=&includeMoves=` - A page of the games of the index that reached a position, and with the first page a summary: the games, their results, and the moves played from it with their statistics (`PositionsService`, on the morphy-positions index, kept open once used). The response names the database the games are of. Sorted by `relevance` (the default, most relevant first: the players' average rating less `RELEVANCE_ELO_PER_YEAR`, 50, for every year before the index's newest game), `id`, `playedDate`, `playedYear`, `whiteElo`, `blackElo`, `eloAvg` or `eloMax`; others are refused. 400 for an unknown index. An index that is missing, unreadable or of another filter isn't needed: every game is played through for the position instead (`PositionScanner`), the last few scans kept for paging; one out of date is used anyway. The response's `index` tells which: `ready`, `stale` (with `missingGames`, the games added since the build) or `missing` (with why)
- `POST /{id}/build` - Builds the index in the background (202, with its status); builds and updates run one at a time, in the order asked for. The batches go in the index's `.building` directory
- `POST /{id}/update` - Adds the games added to the database since the index was built or last updated, as a segment of their own (compacting when there are too many), in the background like a build; builds the index if there is none or it's of another filter

### Entities (Players, Tournaments, Annotators, Sources, Teams, GameTags)
Each entity type has: list, get by ID, count, search, update endpoints under `/api/databases/{id}/{entity-type}/`.

### Logs
- `GET /api/logs?after={seq}` - The recent log events (kept in memory, the last 5000) after the one numbered `seq`: those logged while handling the caller's requests, and those of no request (startup, databases opening)

Every request may send `X-Request-Id` and `X-Session-Id`; `RequestIdFilter` puts them in the MDC, so everything logged while handling the request carries them, and `/api/logs` returns only the caller's session's events. A request without an id gets one, returned in the `X-Request-Id` response header. Exceptions are left to `GlobalExceptionHandler`, which logs them (with the ids) and answers `{"error": "..."}` with the message and its causes; controllers don't catch them themselves.

### Metadata
- `GET /api/health` - Health check
- `GET /api/server` - Which server this is: its `id` (`app.server.id`; `morphy`, or `local` in the local profile), which the web app qualifies the ids of its databases and indexes with (`local/my-games`), and its `name`
- `GET /api/filters/{entity-type}` - Available filter fields per entity type
