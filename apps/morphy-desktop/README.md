# morphy-desktop

Morphy as a macOS app: an Electron window showing the web app (`morphy-web`), served by
`morphy-server` in its `local` profile, running on the user's machine with a Java runtime bundled
in the app. No login, no network: the databases are the user's own.

It's also the companion of the public site: closing its window leaves it in the menu bar, with its
server running, and a site's web app paired with it (Settings → Servers → Connect) shows the
databases on this machine too.

## Running and building

From `apps/` once: `npm install`. Then, in this directory:

```bash
npm run prepare-resources   # build/: the server jar (with the web app) and a jlinked Java runtime
npm start                   # the app from source, with the JDK on the machine and Maven's jar
npm run smoke               # starts, checks the web app, saves a screenshot to the temp dir, quits
npm run dist                # prepare-resources, then dist/Morphy-<version>-arm64.dmg
```

`npm start` uses `JAVA_HOME` (or `java` on the PATH) and
`morphy-server/target/morphy-server-0.1-SNAPSHOT.jar`; `MORPHY_JAVA` and `MORPHY_SERVER_JAR`
override them (e.g. to try the jlinked runtime in `build/jre`). `MORPHY_HOME` uses another home
than the user's, to try things out without touching it.

The runtime is jlinked for the build machine's architecture, so a build on Apple silicon gives an
arm64 app. The app is ad-hoc signed: it runs where it was built, but a downloaded copy has to be
allowed in System Settings → Privacy & Security first, until it's signed with a Developer ID and
notarized (see `docs/PACKAGING-PLAN.md`).

## How it works

- `src/server.mjs` — the server. The home is `~/Library/Application Support/Morphy`, the same as
  the companion's; if a server already runs for it (`run/server.json`, a live pid, a healthy
  `/api/health`), the app uses that one. Otherwise it starts one on port 47470, so that the web
  app's local storage, which is per origin, is the same from one start to the next; if the port is
  taken by something else, on any free port. It waits for the server to write `run/server.json`,
  and loads the URL in it (which has the access token). A server the app started is stopped when
  it quits; one it found running is left running.
- `src/main.mjs` — the window, single instance, links to other sites opened in the browser, and the
  database files to open (File → Open, Open Recent, Finder, the Dock), passed on to the web app.
  Electron's own files go in the home's `Desktop` folder. Closing the window keeps the app running
  in the menu bar (and out of the Dock); opened at login (or with `--background`), it starts there.
- `src/tray.mjs` — the menu bar icon (`src/icons/trayTemplate.png`, a pawn): Open Morphy, the
  paired sites (to unpair them, through the server's `/api/paired-sites`), Open at Login, Quit.
- `src/preload.cjs` — `window.morphyDesktop` for the web app (see `morphy-web/src/app/desktop.ts`):
  `chooseDatabaseFile()` and `onOpenDatabasePath(callback)`. IPC is only answered for pages of the
  server's origin.
- `scripts/prepare-resources.mjs` — builds the jar with Maven (`-Pwith-ui`) and the runtime with
  jlink, with the modules jdeps finds the server needing.
- `electron-builder.yml` — the app, its file associations (`.2cbh`, `.cbh`, `.pgn`) and the DMG.
