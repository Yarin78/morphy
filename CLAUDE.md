# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build Commands

```bash
mvn clean install          # Build all modules
mvn test                   # Run all tests
mvn test -pl morphy-cbh    # Run tests for core library only
mvn test -Dtest=ClassName  # Run single test class
mvn package -pl morphy-cli # Build CLI JAR with dependencies
```

## Project Overview

Morphy is a Java 21 library and CLI for reading/writing ChessBase databases (.cbh binary format). It uses Maven 3.6+ with these modules:

- **morphy-api**: Vendor-neutral layer shared by every format — the format-independent chess core (`se.yarin.chess`), the neutral DTO records (`se.yarin.morphy.model`), and the `Database` facade interface (`se.yarin.morphy.api`); it also holds the PGN-file `Database` (`se.yarin.morphy.pgn`)
- **morphy-chessbase**: ChessBase concepts shared by the v1 and v2 formats but independent of either on-disk layout (`se.yarin.morphy.chessbase`): the annotation models and their PGN codecs, `Nation`, `Medal`, `GameHeaderFlags`, the guiding text model, `GameDtoImporter`, `GameMovesDtos` (moves + annotations as DTOs) and `GameMovesPgn` (annotations in PGN comments), and the `DatabaseLocks` behind transactions. Each format module keeps its own binary serializers for these
- **morphy-cbh**: The ChessBase v1 (`.cbh`) reader/writer and database API; `DatabaseCbh` is the v1 engine, and `DatabaseCbhFacade` wraps it as the `Database` facade, using the v1↔DTO converters (`se.yarin.morphy.convert`)
- **morphy-cb2**: The ChessBase v2 (`.2cbh`) reader/writer; `Database2Cbh` is the v2 engine (read and write transactions over the six files), and `Database2CbhFacade` wraps it as the `Database` facade
- **morphy-positions**: The position index of a reference database: from each position in its games to the games that reached it and the moves they played, with their statistics; built from any format through the facade's `GameScanning` extension, kept next to the database as immutable segments that updates add to and compactions merge
- **morphy-cli**: Command-line interface using Picocli
- **morphy-tools**: Development utilities
- **morphy-server**: Spring Boot backend exposing the DTOs over HTTP for the NodeJS frontend

Module dependencies point downward only: everything depends on **morphy-api**, the v1/v2 modules also depend on **morphy-chessbase**, morphy-positions depends on morphy-api alone, and the format modules never depend on each other (morphy-cb2 uses morphy-cbh in tests only, to compare the two formats). A `DatabaseProvider` SPI + `Databases.open` factory dispatch to the right format by file extension.

This is an internal project! There is no need to keep things around for backward compatibility, unless explicitly told to do so.

## Architecture

Layered design:

1. **Chess Core** (`se.yarin.chess`, in morphy-api): Format-independent chess logic (Position, Move, GameModel)
2. **Neutral model** (`se.yarin.morphy.model` + `se.yarin.morphy.api`, in morphy-api): immutable DTO records and the `Database` facade — the vendor-neutral interface used by the CLI, the service (and its NodeJS frontend), and every format
3. **Database API** (`se.yarin.morphy`, in morphy-cbh): Transaction-based v1 access (Database, transactions, entities, queries)
4. **Storage Layer** (`se.yarin.morphy.storage`): Low-level file I/O abstraction

Key patterns:
- **Immutability**: All entities use `@Value.Immutable` from Immutables library. Generated classes have `Immutable` prefix.
- **Transactions**: All database access happens through explicit read/write transactions with try-with-resources.
- **Position immutability**: `Position.doMove()` returns a new Position, never modifies the existing one.

## Key Entry Points

- `Database` (morphy-api) - Vendor-neutral facade interface; open any format via `Databases.open(file)`
- `GameDto` (`se.yarin.morphy.model`) - The neutral game representation crossing the facade: moves as plain PGN movetext, and their annotations next to it as typed `AnnotationDto` records, each tied to a move by its index in the movetext (−1 = the game). `GameMovesDtoCodec` converts moves to and from this form
- `DatabaseCbh.java` (morphy-cbh) - The v1 engine: indexes, transactions, the query planner
- `DatabaseCbhFacade.java` (morphy-cbh) - The `Database` facade over a `DatabaseCbh`, returned by `Databases.open` for `.cbh` files; also offers `CbhDiagnostics` via `extension(...)`
- `Database2Cbh.java` (morphy-cb2) - The v2 engine: `ReadTransaction`/`WriteTransaction` over the file classes in `se.yarin.morphy.cb2.*` (one package per file kind); `Database2CbhFacade` is its `Database` facade
- `GameScanning` (morphy-api) - A facade extension reading every game's moves and header facts fast, from several threads, optionally only the games matching a filter (checked on the headers before any moves are read); `forEachMainLine` plays through main lines with a `MainLine` cursor, which v2 does off the move words on a `HashingBoard`. What the position index is built from (`PositionIndexBuilder`, morphy-positions)
- `DatabasePgn.java` (morphy-api) - The `Database` over a plain `.pgn` file, with a `.pgi` offset index in ChessBase's format (rebuilt when missing or stale); no entities, search is a full scan; adds append, replaces rewrite the file
- `DatabaseReadTransaction` / `DatabaseWriteTransaction` - All v1 database operations
- `Position.java` - Immutable board state with Zobrist hashing
- `GameModel.java` - The Java representation of a chess game: a `GameHeaderModel` (typed header fields, optional entity ids, extra PGN tags) plus a `GameMovesModel` (the move tree). Used by PGN, the format codecs, the CLI and tools; `GameDto` is the wire/view format at the boundary
- `GameHeaderModel` entity ids (`whiteId`, `eventId`, …) bind a game to existing entities in one database; when unset, the writer finds or creates the entity by name. Call `clearEntityIds()` before writing a header to a different database

## Coding Conventions

- **Google Java Format** for all code
- **Java 21 features**: records, switch expressions, pattern matching
- **Null safety**: Use `@NotNull`/`@Nullable` from JetBrains Annotations
- **Resource management**: Always use try-with-resources for AutoCloseable
- **Imports**: Always use import statements for classes rather than fully-qualified names in code (e.g., write `GameQueryBuilder` with an import, not `se.yarin.morphy.queries.filter.GameQueryBuilder` inline)

## ChessBase File Format

A database consists of multiple files with same base name:
- **Mandatory**: `.cbh` (headers), `.cbg` (moves), `.cba` (annotations), `.cbp` (players), `.cbt` (tournaments), `.cbc` (annotators), `.cbs` (sources)
- **Optional**: `.cbj` (extended headers), `.cbe` (teams), `.cbl` (tags)

## Documentation

Each module and key package has its own `CLAUDE.md` with detailed guidance.

Library documentation in `morphy-cbh/docs/`:
- `ARCHITECTURE.md` - System design
- `USER-GUIDE.md` - Library usage
- `DEVELOPER-GUIDE.md` - Contributing guide

Position indexes (morphy-positions, the service's position search): `morphy-positions/docs/POSITION-INDEX.md` - the index files, building, lookups and the classes involved, with diagrams

File format documentation in `format/`, one directory per format:
- `format/v1/` - the `.cbh` family, which this library implements
- `format/v1/notes/` - the evidence behind the v1 specification (not in the repository, see below)
- `format/v2/` - the `.2cbh` family, the reference to implement against
- `format/v2/notes/` - the evidence behind the v2 specification (not in the repository)
- `format/CLAUDE.md` - **read this before editing anything under `format/`**; it also says where the notes are

## Apps

`apps/` is an npm workspace with the web app (`morphy-web`, React + Vite) and the desktop app
(`morphy-desktop`, Electron around the web app and morphy-server's `local` profile). How Morphy is
packaged as a web site, companion, desktop and mobile app is planned in `docs/PACKAGING-PLAN.md`.

## Python tooling

`morphy-py/` holds a Python reader for the v2 format: the `cb2` package, plus
the `inspect` and `hexit` command line tools. It is separate from the Maven
build. Sample databases live in `test-databases/`.
