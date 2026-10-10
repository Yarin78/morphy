# Morphy Web

A multi-page Vite app: the main Morphy app plus two test pages that exercise
the morphy-server API and the `game-view` package in isolation.

## Prerequisites

- morphy-server running on `http://localhost:8080`
- Node.js 18+

## Run

```bash
# From the apps/ workspace root
cd apps
npm install
cd morphy-web
npm run dev
```

The app runs on `http://localhost:5173` and proxies `/api` requests to the
morphy-server; `MORPHY_API=http://localhost:8090 npm run dev` proxies them to
another.

## Servers

The app can show the databases of several servers (`src/api/servers.ts`): the
one it came from (its origin, which `GET /api/server` names), and those added in
Settings → Servers, kept in localStorage. A database or position index is named
by its server's id and its own (a "ref"): `local/my-games`, `morphy/bigbase`.
The API client (`src/api/client.ts`) sends each call to the server of the ref
it's about, and qualifies every id in the answers, so the rest of the app only
sees refs. State kept before there were several servers has plain ids, which
`legacyRef` takes as the origin's. An added server must allow the app's origin
(`app.cors.allowed-origins`), and a local one wants its access token.

## Chess engine

The Engine pane runs Stockfish 19 in the browser: the WebAssembly build from the
`stockfish` package (GPL-3.0), served at `/engines/` by a small Vite plugin in
`vite.config.ts` and copied into `dist/engines/` by a build. The multi-threaded
engine needs the page to be cross-origin isolated, so the dev and preview servers
send `Cross-Origin-Opener-Policy: same-origin` and
`Cross-Origin-Embedder-Policy: require-corp`; whatever serves the built app must
send them too. The engine code (`src/engine`) speaks UCI over a transport, so a
remote engine can be added as another transport.

A second engine, the lite single-threaded build in a worker of its own, guesses
the piece meant when a move is made by pressing the square it goes to
(`src/engine/moveGuesser.ts`): the best of the moves to that square, by a 0.1 s
search.

## Games of a position

The Games pane below a board searches a position index by the position on the
board. The service defines the indexes (`GET /api/position-indexes`, from its
`position-indexes.json`): each holds the games of a database, or those matching a
filter (only classical games, say), so a database can have several. They're
picked from as pills at the top right of the pane (the one picked last is kept);
without an index the service plays through every game instead, which takes some
seconds, and the top row says "No index"; an index out of date is still used, and
the top row says so, with how many games it lacks. Either way a link there builds
the index in the service (or, when it only lacks the games added since, updates it
with them) and shows how that goes.
The top row shows how many games reached the position and how the side to move
scored. Below it, the moves played from the position on the left: how often each
was played, its score, whether it's played more or less of late than the other
moves (its share of the recent games against its share of all), the year it was
last played, and some of the strongest players who played it; a move clicked is
played on the board. On the right, the games that reached it, listed as a
database's game results; one double-clicked opens at the position.

Both come from one call, `searchPosition`
(`GET /api/position-indexes/{id}/search?fen=...`): a page of the games, and with
the first page what was played from the position; the games open in the index's
database, and the response says whether the index was used and how up to date
it is.
The games come most relevant first: strong players and recent games, the
players' average rating less 50 for every year back (the service's
`RELEVANCE_ELO_PER_YEAR`). A column sorts them otherwise, by what the index keeps
of them: id, date, year and ratings. Scores count the games with a result.

## Pages

- `/` — the Morphy app (`src/app`). A navigator on the left lists the open
  documents: Home, All Databases, Logs, and any opened databases and
  boards; its Settings opens the settings dialog (`src/app/settings.ts`),
  whose settings apply to every document. Each document has its own Dockview grid of panes, which fills the
  rest of the screen while the document is active. A database document has a
  Search pane (`src/search`) on the left: tabs for games, players, events
  and the other entities, a form with the common filters, searched as it's
  changed, more filters a click away, or the query typed in full; the results below, in columns picked from
  those of the search tester and resized by dragging their edges (kept in
  localStorage, the same in every database). The Preview pane on the
  right shows the game picked on a board with its notation (↑↓ pick a game, ←→
  move through it), or the entity picked, with a way to its games. An entity
  double-clicked, or opened from the preview, gets a document of its own, listed
  under its kind in the navigator (Players, Events, ...): its details above its
  games, the game picked previewed beside them.
  Double-clicking a game opens it in a board document (`src/game`, shared with
  the board tester). The open documents and their layouts are kept in
  localStorage.
- `/search-tester` (or `/search-tester.html`) — debug and test the game/entity
  search API, with the query plans and the raw request and response.
  1. Select a database from the dropdown (e.g. `world-ch` when using the test database)
  2. Use the filter query language or typed parameters to build your search
  3. Click **Search** to execute
  4. View results and the debug panel for raw request/response
  5. Click a game's id to open it in the board tester, in a new tab
- `/board-tester` (or `/board-tester.html`) — a single chess board + header + move-notation view,
  driven by `?db=<databaseId>&game=<gameId>` query params:
  - no params → an empty, unbound board
  - `?db=X` → an empty board bound to `X`; saving creates a new game
  - `?db=X&game=Y` → loads that game; saving replaces it
  - `?game=Y` with no `db` → invalid, redirected to the empty state

## Filter Query Language

Examples (from morphy-server docs):

- `result:1-0` — White wins
- `rating:2600..2800,mode=any` — Either player 2600–2800
- `player.name:Carlsen,position=white` — White player name contains "Carlsen"
- `result:1-0 AND eco:B90` — Combined filters
