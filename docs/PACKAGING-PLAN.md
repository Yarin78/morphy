# Packaging plan: web, companion, desktop, mobile

## Goal

One React app (`apps/morphy-web`) and one Spring Boot backend (`morphy-server`, today's `morphy-service`), packaged
four ways:

| Packaging | Backend | Servers the UI talks to | Login |
|---|---|---|---|
| **Public web** (the staging site, on the deploy host) | `public` profile behind nginx | `morphy` (same origin) | Google, allow-listed emails (for now) |
| **Companion** | `local` profile, jpackage'd, no window | `morphy` + `local` (127.0.0.1) | `local`: pairing token. `morphy`: as above |
| **Desktop** (Electron) | `local` profile, bundled JRE | `local`, optionally `morphy` and others | None unless a remote is added |
| **Mobile** (Capacitor) | none | `morphy` (later: cloud databases) | Google |

Decisions already made:
- Mobile never has local databases, so no Java on the phone.
- The desktop app works standalone with only local databases and no login. Connecting to a remote server is an
  optional setting, and only that needs a login.
- Games can be copied between servers (e.g. from `morphy/bigbase` into `local/my_white_openings`).
- The public server is read-only until cloud databases exist.
- The staging site, on the deploy host, is the only site for now: staging and early beta testers. Later it keeps the latest
  unstable version, and a second site (hopefully `morphychess.com`) gets stable releases. Nothing should assume a
  single site: server URLs, OAuth redirect URIs and CORS origins all come from config.
- The first desktop release is macOS only.
- `morphy-service` is renamed to `morphy-server`.

## Core design

**The frontend routes, and the servers don't know about each other.** The UI holds a list of *servers*
(`{ id, name, baseUrl, auth }`) and addresses a database as `<server>/<database>`, e.g. `local/my_white_openings` or
`morphy/bigbase`. Position indexes are addressed the same way. The server-side ids in `databases.json` don't change;
the prefix exists only in the client. A copy between servers is a GET from one server and a POST to the other, made by
the client.

**One backend jar, two Spring profiles:**

- `public`:
  - read-only enforced globally;
  - no register/create/delete endpoints, no debug endpoints;
  - index builds and updates run on the server (CLI or scheduled job), not through HTTP;
  - Google login and an email allow-list;
  - config in a server directory.
- `local`:
  - binds to `127.0.0.1`;
  - config and databases in the user's data directory (`~/Library/Application Support/Morphy/`,
    `%APPDATA%\Morphy\`);
  - guarded by a token, a `Host` header check (against DNS rebinding) and a CORS allow-list (the public site's
    origin);
  - serves the built UI itself, with the COOP/COEP headers.

**Servers come from runtime config, not from the build.** A small `servers` config reaches the UI one of three ways:

- served next to `index.html` (web);
- returned by the local backend (`GET /api/client-config`, desktop and companion-served UI);
- edited by the user in Settings → Servers (kept in localStorage, or in the local backend's data directory in the
  desktop app).

## Database ids and opening files

A server has two kinds of databases:

- **My databases**: those in `databases.json`, with ids the user chooses (`my_white_openings`).
- **Opened files**: any database file on the local server's file system, opened without adding it to
  `databases.json`. Only the `local` profile has these; `public` never opens arbitrary paths.

**The path is not the id.** An id like `file/Users/yarin/chess/mydb.2cbh` would have to go in URL paths
(`/api/databases/{id}/games`), and Tomcat and Spring Security reject encoded slashes and backslashes (`%2F`, `%5C`)
by default. Windows paths (`C:\…`, case-insensitive) and symlinks would make the same file show up under different
ids.

Instead the server derives the id from the path:

- `POST /api/databases/open { path }` canonicalizes the path (`toRealPath`) and answers the database with the id
  `file-<hash>`: the first 16 hex digits of the SHA-256 of the canonical path. It is URL-safe and
  deterministic, so the same file always gets the same id, across restarts and from any client. That keeps UI state
  that names it (open documents, drafts) valid.
- The server keeps the opened files, id ↔ path, in `app.home/recent-files.json`. They reopen lazily like any other
  database, and a missing file answers 404 for that database only.
- `GET /api/databases` returns both kinds, each with a `source` (`config` | `file`) and its `path`. The
  `displayName` of an opened file is its file name.
- "Add to My databases" promotes an opened file: it is added to `databases.json` under an id the user picks. The
  existing `POST /api/databases/register` does this.

Client-side, the qualified id is `local/file-2a5d3cb0…`, so there's still a single `server/db` form. The Databases pane
shows My databases, then Recent files. A path is shown only in tooltips and the database's info.

How a file gets opened:

- Desktop: File → Open (a native dialog through the preload API), drag and drop onto the window, and Finder file
  associations (`.2cbh`, `.cbh`, `.pgn`) through Electron's `open-file` event.
- Companion with the public site: a browser can't hand over a file's path, so the companion offers
  `POST /api/dialogs/open-file`, which shows a native dialog on the user's machine and opens the chosen file. Typing
  a path also works.

## Phases

The order puts a standalone desktop app early, since it only needs the `local` profile. The multi-server work comes
after it.

### Phase 1: `local` profile and a self-contained jar (done)

Backend:
- Rename `morphy-service` to `morphy-server`, as its own commit first:
  - the module directory and the artifact;
  - the Java package `se.yarin.morphy.service` → `se.yarin.morphy.server`;
  - `spring.application.name`, the log file names, the health endpoint's name;
  - every doc and comment that names it (root `CLAUDE.md`, the module's `CLAUDE.md` and README, `apps/` READMEs and
    comments, `POSITION-INDEX.md`).
- Add `application-local.properties`:
  - `server.address=127.0.0.1`;
  - `app.home` (the data directory, created on first start with a `databases.json` holding one empty `.2cbh`, e.g.
    "My Games", and an empty `position-indexes.json`).
  - Database and index paths are resolved against `app.home`.
  - `allowed-paths` and `allowed-create-paths` default to `app.home` and the user's home directory.
- Serve the built UI from the jar:
  - Maven copies `apps/morphy-web/dist` into `static/` (behind a profile or property, so plain service builds don't
    need npm).
  - Add an SPA fallback to `index.html`.
  - Send COOP/COEP headers on every response, including `/engines/`.
- Add an access token filter: `app.local.token` (generated by whoever launches the backend, or stored in `app.home`
  on first start). It is accepted as `Authorization: Bearer` or as an HttpOnly cookie set by `GET /?token=…`, so the
  same-origin UI only needs the token once.
- Add a `Host` header check (only `127.0.0.1:<port>` and `localhost:<port>`) and a CORS allow-list from
  `app.cors.allowed-origins`.
- Opened files: `POST /api/databases/open` and `recent-files.json` (see "Database ids and opening files").
- Allow `server.port=0`, and write the actual port and the token to `app.home/run/server.json` on start, so a
  launcher can find them.

Done when `java -jar morphy-service.jar --spring.profiles.active=local` on a clean machine opens a working UI at the
printed URL, with one empty database, and other origins and Host headers are rejected.

### Phase 2: Electron desktop app (standalone) (done)

New `apps/morphy-desktop` (a workspace in `apps/package.json`), using Electron and electron-builder.
- **Bundled runtime:** a jlinked JRE (modules from `jdeps`) plus the jar, in `extraResources`. The Maven build
  produces both, and an npm script copies them.
- **Main process:**
  - Generates a token and starts `java -jar … --spring.profiles.active=local --server.port=0 --app.local.token=…`.
  - Waits for `run/server.json`, then loads `http://127.0.0.1:<port>/?token=…` in the window.
  - The UI is same-origin with its backend, so it needs no CORS, and it's the same UI the companion serves.
  - Stops the backend when the app quits, and shows a clear error window if Java fails to start (with the log path).
  - Allows one instance only (`requestSingleInstanceLock`), since the databases can't be shared between two backends.
- **Menus:** the usual app menus. Open/create database dialogs go through Electron's native file dialogs, exposed to
  the UI by a preload API, and fall back to typing a path in the web build.
- **Packaging:** `.dmg` (arm64 + x64) first, Windows `.exe` (NSIS) next. Signing and notarization require an Apple
  Developer account, so unsigned builds come first (see "Apple Developer Program" below). Auto-update comes later
  (electron-updater).
- Signing details when the time comes: the hardened runtime, with the entitlements the JVM needs
  (`com.apple.security.cs.allow-jit`, `allow-unsigned-executable-memory`, `disable-library-validation`), and every
  binary in the bundled JRE signed too.
- File menu: Open (native dialog), Open Recent, and Finder file associations for `.2cbh`, `.cbh` and `.pgn`.

As built, it differs from the above in a few ways:

- The server keeps its own token in the home, and the app opens the URL from `run/server.json`
  rather than making a token per start.
- The server is on port 47470, the companion's, so the web app's local storage (per origin) stays
  the same across starts; if a server for the home already runs, the app uses it.
- Native Stockfish would make the app smaller and the engine faster: the two full WebAssembly
  builds are about 200 MB of the 546 MB app.

Done when the `.dmg` installs, runs with no Java on the machine, creates "My Games", and saves and searches games
there, with multi-threaded Stockfish working.

### Phase 3: Multi-server frontend (done)

All HTTP already goes through `apps/morphy-web/src/api/client.ts`, which helps. Database ids appear in ~45 files, in
UI state and in what's persisted (`DocumentsProvider`, `drafts`, the navigator, saved searches).
- Add `api/servers.ts`: the server registry, loaded from the runtime config (above) plus the user's own additions.
  Each server has a status (online, needs login, unreachable).
- `client.ts`: every call takes a server, or a qualified database id that it splits. It uses the server's base URL
  and credentials and sends `credentials: 'include'` or a bearer token. `ApiError` records which server failed.
- Qualified ids (`server/db`) everywhere in UI state; a `DatabaseRef` type, or a branded string, catches missed
  spots at compile time. Persisted state from before this change is dropped, which is fine since the project is
  internal.
- Databases pane: grouped by server, with offline or login-needed servers shown as such. The same goes for the Games
  pane's index pills.
- Save/copy dialog: lists the writable databases of every server.
- Logs pane: polls `/api/logs` of each server, and entries are tagged with their server.
- Settings → Servers: add a server (name and URL), remove one, sign in or out.

As built:

- A server says which it is (`GET /api/server`: `morphy`, or `local` in the local profile); the web app asks its
  origin before it renders, and an added server when it's added, which takes the id the server gives itself.
- The servers are kept in localStorage, added by URL and an optional access token (Settings → Servers). Pairing and
  login come in phases 4 and 6.
- The rest of the app was left as it was: the API client qualifies every id in the answers and routes every call by
  the ref, and the lists of databases and indexes are fetched again when the servers change. Kept state with plain
  ids (open documents, drafts, the picked index) is read as the origin's.
- Unanswered calls to an added server are warnings in the logs, not errors: it may just not be running.

Done when, in dev, two backends (8080 as `local`, 8081 as `morphy`) appear side by side, a game is copied from one to
the other, and a stopped backend only greys out its own databases.

### Phase 4: `public` profile and Google auth (done)

Backend:
- Spring Security for the `public` profile only; `local` keeps its token filter.
- Login with Spring `oauth2Login`, using a Google OAuth web client and the server-side code flow (a redirect, not a
  popup, because a page with `COOP: same-origin` can't use Google's popup).
- After login, the email is checked against `allowed-emails.json` in the server config directory. It is re-read when
  it changes, so no redeploy is needed.
- The session is an HttpOnly cookie for the same-origin web UI. Cross-origin clients (desktop, companion-served UI,
  mobile) get a bearer token instead, through a handoff: `GET /api/auth/token?return=<loopback or app URL>` runs the
  login and redirects back with a one-time code, which the client exchanges for a long-lived token (the portal's
  `SessionTokenService` HS256 JWT can be reused).
- `GET /api/auth/me`: who is signed in, or 401.
- An anonymous mode (`app.auth.required=false`) for later, when the public site opens up.
- Read-only enforcement: writes answer 403, and register/create/delete and `/debug` are off. Building indexes over
  HTTP is admin-only (an emails list) or off.
- CORS: allow the companion-served UI's origin (`http://127.0.0.1:<port>`, `http://localhost:<port>`) with
  credentials. The companion's port is fixed (see Phase 6), so these can be listed exactly.

Frontend:
- A 401 from a server marks it "needs login". For the same-origin server, signing in navigates to its login. For
  other servers it opens the handoff: a popup window in the browser, or the system browser from Electron, which
  returns to the local backend's `/auth/callback` and passes the token to the UI.

As built:

- No server session: after the sign-in, the server's own token (a JWT) is in an HttpOnly cookie, and other clients
  send it as a bearer token, so signing in survives restarts and works the same for both. The list of allowed
  emails is checked on every request.
- The token handoff (`/auth/token`) puts the token straight in the fragment of the URL it sends the browser back
  to, without a one-time code: the fragment never reaches a server. The web app takes it for the added server it
  names.
- The web app shows a sign-in page instead of the app while its own server wants a sign-in, and a "Sign In"
  button for an added server that answers 401.

Done when an allow-listed account can sign in on the web build, other accounts get a clear "not allowed" page, and
writes are refused.

### Phase 5: Deploy the public server (done)

The scripts and configuration for deploying are kept out of the repository (a git-ignored `deploy/`), as they name
the machine and the site. What they do:

- Build the web app and the server jar (without the web app in it), copy them to the deploy host, and restart the
  server, which launchd keeps running: the public profile, on a port of its own on 127.0.0.1, run from the site's
  directory, so its `config/` there is read (secrets, allowed emails, databases, position indexes; see
  `morphy-server/config-example/`). The position indexes go in the site's directory too.
- nginx serves the web app's files, with the cross-origin isolation headers on every one of them (a location
  that adds headers of its own must repeat them) and gzip for the engines, and passes `/api/`, `/oauth2/`,
  `/login/oauth2/` and `/auth/` to the server with the X-Forwarded headers, which the Google sign-in's redirect URI
  is built from.
- The TLS certificate comes from certbot, like the other sites on the host; until there is one, a plain http server
  block lets certbot answer its challenge. nginx runs as the user, so the private key must be readable by its group.
- The Google OAuth client has the site's `/login/oauth2/code/google` as a redirect URI.

### Phase 6: Companion (done)

- The same jar and jlinked JRE as the desktop app, packaged with `jpackage` as a background app (macOS: a login item
  with a menu-bar icon, using a small `SystemTray` with Open / Quit, or no UI at first).
- A **fixed port** (e.g. 47470), so the public site can find it by probing `http://127.0.0.1:47470/api/health`.
- **Pairing:** the companion's menu "Connect to morphychess.com" opens the public site at `/#pair=<token>`. The web app
  stores the token and adds the `local` server; it never appears in a URL sent over the network. The companion can
  also serve the UI itself, which is the same as the desktop app minus Electron.
- Test early in each browser: Chrome's Local Network Access permission prompt, Firefox, and Safari's mixed-content
  rules for an https page calling `http://127.0.0.1`.

As built, differently from the above:

- The desktop app is the companion, rather than a second app: its server already runs on 47470. Closing its window
  leaves it in the menu bar, its server running; it can open at login, without a window. The menu bar icon lists the
  paired sites, to unpair them.
- Pairing starts from the site, not the companion: Settings → Servers → Connect checks that the app runs (any page may
  call `/api/health`), then sends the browser to the app's `/pair` page, which asks the user, and sends it back with
  the token in the fragment, as the public server hands out its tokens. The site is then a paired site, which the
  server lets call its API (CORS); no site is built into the app.

### Phase 7: Desktop and companion connect to remotes

The pieces exist after phases 3–6, so this is integration work:
- Settings → Servers in the desktop app.
- The system-browser login handoff.
- Tokens stored with Electron `safeStorage`.
- A default suggestion of the `morphy` server, not configured until the user adds it.

### Phase 8: Mobile (later)

- `apps/morphy-mobile` using Capacitor around the web build, with `morphy` as the only server (cloud databases
  later).
- Layouts for small screens: the dockview layout needs a mobile mode, which is probably the bulk of the work.
- Login: the system browser (`ASWebAuthenticationSession` / Custom Tabs) with a `morphy://auth` deep link, then the
  same token handoff.
- Stockfish: the single-threaded build when the webview isn't cross-origin isolated.

## Apple Developer Program

The desktop app and the companion don't need it to run. The program ($99/year) is what lets them open without
warnings:

- **Without it:** builds are ad-hoc signed, which electron-builder does by default and Apple silicon requires. A
  downloaded copy is then blocked by Gatekeeper on first open. On current macOS the user has to try opening it,
  then go to System Settings → Privacy & Security → "Open Anyway". Fine for you and a few technical beta testers,
  and a build you made yourself and never downloaded opens normally.
- **With it:** a Developer ID certificate and notarization, so the app opens like any other. This is needed before
  handing the app to non-technical testers, and for auto-update to be painless.
- **For iOS it's needed regardless,** even for TestFlight.

Recommendation: enroll when the desktop app goes to testers beyond yourself, not now. Enrollment as an individual
uses your Apple Account and can take a day or two to be approved.

## Open decisions

- Whether `morphychess.com` can be had. Nothing is blocked on it, since sites come from config.
- When to join the Apple Developer Program (see above).
