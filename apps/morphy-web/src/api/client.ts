import type {
  DatabaseList,
  DatabaseResponse,
  DebugSearchResponse,
  FilterOptionsResponse,
  GameDto,
  PositionIndexResponse,
  PositionSearchRequest,
  PositionSearchResponse,
  ServerDatabases,
} from './types';
import { callFinished, callStarted, newRequestId, SESSION_ID } from '../logs/logStore';
import { getServer, getServers, qualify, splitRef, type Server } from './servers';

// Every call goes to one of the servers (see servers.ts): the server of the database or index
// it's about, named by its ref ('local/my-games'). The ids in the answers are qualified with the
// server's id, so the rest of the app only sees refs.

/** Thrown for a failed call: a non-2xx answer (with its status), or none at all (status 0). */
export class ApiError extends Error {
  readonly status: number;
  /** What the call was for, e.g. 'Create game' */
  readonly what: string;
  /** The service's own message about the failure, if it gave one */
  readonly serverMessage: string | null;
  /** The id the call was sent with, to find it and the service's events about it in the logs */
  readonly requestId: string;

  constructor(status: number, what: string, serverMessage: string | null, requestId: string) {
    super(`${what} failed: ${serverMessage ?? (status ? `HTTP ${status}` : 'no answer from the service')}`);
    this.status = status;
    this.what = what;
    this.serverMessage = serverMessage;
    this.requestId = requestId;
  }
}

/** The service's message in an error answer: the error field of its JSON, or the text itself. */
function serverMessageOf(text: string): string | null {
  try {
    const body = JSON.parse(text) as { error?: unknown; message?: unknown };
    if (typeof body.error === 'string' && body.error) return body.error;
    if (typeof body.message === 'string' && body.message) return body.message;
  } catch {
    // not JSON
  }
  return text.trim() || null;
}

/** The server a ref is on; an ApiError if there's no such server (it was removed). */
function serverOf(ref: string): { server: Server; id: string } {
  const { serverId, id } = splitRef(ref);
  const server = getServer(serverId);
  if (!server) throw new ApiError(0, `Using ${ref}`, `There is no server '${serverId}'`, newRequestId());
  return { server, id };
}

/**
 * Makes an API call to a server, with the ids that tie it to the server's log events and the
 * server's access token, if it has one, and records it in the logs, whether it succeeds or not.
 *
 * @param path the path below the server's API, e.g. '/databases'
 */
async function call<T>(
  server: Server,
  method: 'GET' | 'POST' | 'PUT' | 'DELETE',
  path: string,
  what: string,
  body?: unknown
): Promise<T> {
  const url = `${server.apiBase}${path}`;
  const requestId = newRequestId();
  const started = performance.now();
  callStarted({ requestId, time: new Date().toISOString(), method, url, what, server: server.id });
  let res: Response;
  try {
    res = await fetch(url, {
      method,
      headers: {
        'X-Request-Id': requestId,
        'X-Session-Id': SESSION_ID,
        ...(server.token ? { Authorization: `Bearer ${server.token}` } : {}),
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    callFinished(requestId, 0, performance.now() - started, message);
    throw new ApiError(0, what, server.origin ? null : `no answer from ${server.name}`, requestId);
  }
  const duration = performance.now() - started;
  if (!res.ok) {
    const text = await res.text();
    callFinished(requestId, res.status, duration, text);
    throw new ApiError(res.status, what, serverMessageOf(text), requestId);
  }
  callFinished(requestId, res.status, duration);
  return res.status === 204 ? (undefined as T) : res.json();
}

/** A call about a database, on its server. */
function databaseCall<T>(
  ref: string,
  method: 'GET' | 'POST' | 'PUT' | 'DELETE',
  path: string,
  what: string,
  body?: unknown
): Promise<T> {
  const { server, id } = serverOf(ref);
  return call(server, method, `/databases/${encodeURIComponent(id)}${path}`, what, body);
}

function toParams(request: object): URLSearchParams {
  const params = new URLSearchParams();
  Object.entries(request).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      params.append(key, String(value));
    }
  });
  return params;
}

/** A database as a server lists it, with its ref and its server. */
function databaseOf(server: Server, db: DatabaseResponse): DatabaseResponse {
  return { ...db, id: qualify(server.id, db.id), serverId: server.id, serverName: server.name };
}

/** The databases of one server; a server that can't be reached has none, and the error. */
async function fetchServerDatabases(server: Server): Promise<ServerDatabases> {
  try {
    const res = await call<{ databases: DatabaseResponse[]; canOpenFiles: boolean }>(
      server,
      'GET',
      '/databases',
      `Fetch the databases of ${server.name}`
    );
    return {
      server,
      databases: res.databases.map((db) => databaseOf(server, db)),
      canOpenFiles: res.canOpenFiles,
      error: null,
    };
  } catch (err) {
    return { server, databases: [], canOpenFiles: false, error: err instanceof ApiError ? err : null };
  }
}

/**
 * The databases of every server, in the order of the servers. A server that can't be reached
 * doesn't fail it: it's listed with its error and no databases.
 */
export async function fetchDatabases(): Promise<DatabaseList> {
  const servers = await Promise.all(getServers().map(fetchServerDatabases));
  return { databases: servers.flatMap((s) => s.databases), servers };
}

/**
 * Opens a database file by its path, on a server that does (see `canOpenFiles`). Its id follows
 * from the path, so opening the same file again gives the same database.
 */
export async function openDatabaseFile(serverId: string, path: string, readOnly: boolean): Promise<DatabaseResponse> {
  const server = getServer(serverId);
  if (!server) throw new Error(`There is no server '${serverId}'`);
  const db = await call<DatabaseResponse>(server, 'POST', '/databases/open', 'Open database file', { path, readOnly });
  return databaseOf(server, db);
}

/**
 * Removes a database from the server's list: a file opened by its path is forgotten, a configured
 * one is removed from the configuration. Its files are kept.
 */
export async function removeDatabase(databaseId: string): Promise<void> {
  return databaseCall(databaseId, 'DELETE', '', 'Remove database');
}

/** A position index as its server answers it, with its ref and its database's. */
function indexOf(server: Server, index: PositionIndexResponse): PositionIndexResponse {
  return { ...index, id: qualify(server.id, index.id), databaseId: qualify(server.id, index.databaseId) };
}

/** A call about a position index, on its server; the index it answers, qualified. */
async function indexCall(ref: string, method: 'GET' | 'POST', path: string, what: string): Promise<PositionIndexResponse> {
  const { server, id } = serverOf(ref);
  const body = method === 'POST' ? {} : undefined;
  const index = await call<PositionIndexResponse>(
    server,
    method,
    `/position-indexes/${encodeURIComponent(id)}${path}`,
    what,
    body
  );
  return indexOf(server, index);
}

/**
 * The position indexes of every server, and whether each can be searched. Those of a server that
 * can't be reached are left out.
 */
export async function fetchPositionIndexes(): Promise<PositionIndexResponse[]> {
  const perServer = await Promise.all(
    getServers().map((server) =>
      call<PositionIndexResponse[]>(server, 'GET', '/position-indexes', `Fetch the position indexes of ${server.name}`)
        .then((indexes) => indexes.map((index) => indexOf(server, index)))
        .catch(() => [])
    )
  );
  return perServer.flat();
}

export async function fetchPositionIndex(indexId: string): Promise<PositionIndexResponse> {
  return indexCall(indexId, 'GET', '', 'Fetch position index');
}

/** Starts building a position index in the service; its status tells how it goes. */
export async function buildPositionIndex(indexId: string): Promise<PositionIndexResponse> {
  return indexCall(indexId, 'POST', '/build', 'Build position index');
}

/**
 * Starts adding the games added to an index's database since it was built or last updated; its
 * status tells how it goes.
 */
export async function updatePositionIndex(indexId: string): Promise<PositionIndexResponse> {
  return indexCall(indexId, 'POST', '/update', 'Update position index');
}

/**
 * The filter fields and sort fields of a database, for games or one entity kind.
 *
 * @param path the API path segment: games, players, tournaments, annotators, sources, teams or
 *     gametags
 */
export async function fetchFilterOptions(
  databaseId: string,
  path: string
): Promise<FilterOptionsResponse> {
  return databaseCall(databaseId, 'GET', `/filters/${path}`, 'Fetch filter options');
}

/**
 * A normal search of games or one entity kind; `R` is the search response of that path.
 *
 * @param path the API path segment, as for {@link fetchFilterOptions}
 */
export async function search<R>(databaseId: string, path: string, request: object): Promise<R> {
  const params = toParams(request);
  return databaseCall(databaseId, 'GET', `/${path}/search?${params}`, 'Search');
}

/**
 * A debug search: the normal search result plus the query plans and the raw records behind every
 * returned item. Databases without diagnostics answer 501.
 */
export async function debugSearch<R>(
  databaseId: string,
  path: string,
  request: object,
  executeAllPlans: boolean
): Promise<DebugSearchResponse<R>> {
  const params = toParams({ ...request, executeAllPlans });
  return databaseCall(databaseId, 'GET', `/debug/${path}/search?${params}`, 'Debug search');
}

/** Fetches a single game (with moves, no text) - used by board-tester to load a game. */
export async function fetchGame(databaseId: string, gameId: number): Promise<GameDto> {
  return databaseCall(databaseId, 'GET', `/games/${gameId}?includeMoves=true&includeText=false`, 'Fetch game');
}

/**
 * Adds a new game to the database. Entities the game refers to by id must already exist;
 * entities referred to only by name are found, or created if they don't exist.
 */
export async function createGame(databaseId: string, game: GameDto): Promise<GameDto> {
  return databaseCall(databaseId, 'POST', '/games', 'Create game', game);
}

/** Replaces an existing game. Entity references resolve as in {@link createGame}. */
export async function replaceGame(
  databaseId: string,
  gameId: number,
  game: GameDto
): Promise<GameDto> {
  return databaseCall(databaseId, 'PUT', `/games/${gameId}`, 'Replace game', game);
}

/** The kinds of entity a game refers to, by the API path segment of each. */
export type EntityPath = 'players' | 'annotators' | 'tournaments' | 'sources' | 'teams' | 'gametags';

/** Fetches one entity. */
export async function fetchEntity<T>(databaseId: string, path: EntityPath, id: number): Promise<T> {
  return databaseCall(databaseId, 'GET', `/${path}/${id}`, `Fetch ${path}`);
}

/**
 * Replaces an entity's fields, for every game that refers to it. The whole entity is replaced: a
 * field left out is cleared, except a player's FIDE id, which is kept; 0 clears it.
 */
export async function updateEntity<T extends { id: number | null }>(
  databaseId: string,
  path: EntityPath,
  entity: T
): Promise<T> {
  return databaseCall(databaseId, 'PUT', `/${path}/${entity.id}`, `Update ${path}`, entity);
}

/**
 * The games of a position index that reached a position, a page of them, with what was played
 * from it on the first page. An index that is missing or out of date answers 409, saying so.
 */
export async function searchPosition(indexId: string, request: PositionSearchRequest): Promise<PositionSearchResponse> {
  const { server, id } = serverOf(indexId);
  const res = await call<PositionSearchResponse>(
    server,
    'GET',
    `/position-indexes/${encodeURIComponent(id)}/search?${toParams(request)}`,
    'Search position'
  );
  return { ...res, indexId: qualify(server.id, res.indexId), databaseId: qualify(server.id, res.databaseId) };
}
