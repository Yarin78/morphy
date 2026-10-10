// The servers the app uses. The first is the one the app came from (its "origin"): the public
// site's server in a browser, the server on the user's machine in the desktop app. The others are
// those the user added in the settings, kept in localStorage: the public server from the desktop
// app, the companion on the user's machine from the public site.
//
// A database, or a position index, is named by its server's id and its own id on that server,
// as `local/my-games` or `morphy/bigbase` (a "ref"). Every id the app gets from a server is
// qualified with the server's id by the API client, so the rest of the app only sees refs.

import { useSyncExternalStore } from 'react';

export interface Server {
  /** The id its databases' refs start with, e.g. 'local' or 'morphy' */
  id: string;
  /** Its name, to show */
  name: string;
  /** The base URL of its API: '/api' for the origin, otherwise absolute */
  apiBase: string;
  /** The URL the user gave, for an added server; null for the origin */
  url: string | null;
  /** The access token to send it, if it wants one */
  token: string | null;
  /** Whether it's the server the app came from */
  origin: boolean;
  /**
   * Who is signed in to it, for the origin: 'none' if it has no sign-in, 'signed-out' if it wants
   * one, else the user; undefined for an added server (which says so by answering 401)
   */
  auth?: 'none' | 'signed-out' | SignedInUser;
}

/** Who is signed in to a server, as `GET /api/auth/me` answers */
export interface SignedInUser {
  email: string;
  name: string;
  admin: boolean;
}

/** What `GET /api/server` answers */
export interface ServerInfo {
  id: string;
  name: string;
}

interface SavedServer {
  id: string;
  name: string;
  url: string;
  token: string | null;
}

const STORAGE_KEY = 'morphy-servers';
const SERVER_ID = /^[A-Za-z0-9][A-Za-z0-9_-]*$/;
// The origin's id if it can't be asked (the server is down)
const DEFAULT_ORIGIN: ServerInfo = { id: 'morphy', name: 'Morphy' };

let servers: readonly Server[] = [originServer(DEFAULT_ORIGIN)];
const listeners = new Set<() => void>();

function originServer(info: ServerInfo): Server {
  return { id: info.id, name: info.name, apiBase: '/api', url: null, token: null, origin: true };
}

function addedServer(saved: SavedServer): Server {
  return { ...saved, apiBase: `${saved.url}/api`, origin: false };
}

function loadSaved(): SavedServer[] {
  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '[]') as SavedServer[];
    return Array.isArray(saved) ? saved.filter((s) => SERVER_ID.test(s.id) && typeof s.url === 'string') : [];
  } catch {
    return [];
  }
}

function setServers(next: readonly Server[]) {
  servers = next;
  const saved: SavedServer[] = next
    .filter((s) => !s.origin)
    .map((s) => ({ id: s.id, name: s.name, url: s.url ?? '', token: s.token }));
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(saved));
  } catch {
    // ignore, they're then for this session only
  }
  listeners.forEach((l) => l());
}

/** Who is signed in to the origin, if it has a sign-in at all. */
async function originAuth(): Promise<Server['auth']> {
  try {
    const res = await fetch('/api/auth/me');
    if (res.status === 401) return 'signed-out';
    if (res.ok) return (await res.json()) as SignedInUser;
  } catch {
    // the origin is down
  }
  return 'none';
}

/**
 * Finds out which server the app came from, and whether it wants a sign-in, and loads the others,
 * with the token one of them handed back, if the app was just sent back with one (see signIn). To
 * be awaited before the app renders, as refs depend on the origin's id.
 */
export async function initServers(): Promise<void> {
  let origin = DEFAULT_ORIGIN;
  try {
    const res = await fetch('/api/server');
    if (res.ok) {
      const info = (await res.json()) as ServerInfo;
      if (SERVER_ID.test(info.id)) origin = info;
    }
  } catch {
    // the origin is down; its databases won't load either
  }
  const auth = await originAuth();
  servers = [
    { ...originServer(origin), auth },
    ...loadSaved()
      .filter((s) => s.id !== origin.id)
      .map(addedServer),
  ];
  await takeHandedToken();
  listeners.forEach((l) => l());
}

/**
 * Takes the token a server handed back in the URL's fragment, after the user signed in to it
 * (see signIn) or paired the app with it (see connectLocalApp), and removes it from the URL. The
 * server it names gets it; one not added yet (as when pairing) is added.
 */
async function takeHandedToken() {
  const fragment = new URLSearchParams(window.location.hash.slice(1));
  const token = fragment.get('morphy-token');
  const from = fragment.get('morphy-server');
  if (!token || !from) return;
  window.history.replaceState(null, '', window.location.pathname + window.location.search);
  const url = normalizeServerUrl(from);
  if (servers.some((s) => s.url === url)) {
    setServers(servers.map((s) => (s.url === url ? { ...s, token } : s)));
    return;
  }
  try {
    await addServer(url, token);
  } catch (err) {
    console.error(`Adding the server ${url} failed:`, err);
  }
}

/** Where the Morphy app on the user's machine (the desktop app) has its server */
export const LOCAL_APP_URL = 'http://127.0.0.1:47470';

/**
 * Connects the app to the Morphy app on the user's machine, so that it shows the databases there
 * too: if it's running, the page goes to its pairing page, where the user lets this site use it,
 * and comes back with its access token (see takeHandedToken). Fails if it isn't running.
 */
export async function connectLocalApp(): Promise<void> {
  try {
    const res = await fetch(`${LOCAL_APP_URL}/api/health`);
    if (!res.ok) throw new Error(`answered ${res.status}`);
  } catch {
    throw new Error('The Morphy app isn\'t running on this computer. Start it, then try again.');
  }
  const back = window.location.origin + window.location.pathname;
  const params = new URLSearchParams({ origin: window.location.origin, return: back });
  window.location.href = `${LOCAL_APP_URL}/pair?${params}`;
}

/**
 * Signs in to a server: the page goes to the server's sign-in (with Google), and comes back. The
 * origin then has its cookie; an added server hands back a token, which takeHandedToken takes.
 */
export function signIn(server: Server) {
  if (server.origin) {
    window.location.href = '/oauth2/authorization/google';
    return;
  }
  const back = window.location.origin + window.location.pathname;
  window.location.href = `${server.url}/auth/token?return=${encodeURIComponent(back)}`;
}

/** Signs out of a server: of the origin, it forgets the cookie; of an added one, the token. */
export async function signOut(server: Server) {
  if (server.origin) {
    await fetch('/api/auth/logout', { method: 'POST' });
    window.location.reload();
    return;
  }
  setServers(servers.map((s) => (s.id === server.id ? { ...s, token: null } : s)));
}

export function getServers(): readonly Server[] {
  return servers;
}

export function subscribeServers(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** The servers, re-rendering when they change. */
export function useServers(): readonly Server[] {
  return useSyncExternalStore(subscribeServers, getServers);
}

/** The server the app came from. */
export function getOriginServer(): Server {
  return servers[0];
}

export function getServer(id: string): Server | undefined {
  return servers.find((s) => s.id === id);
}

/** A ref: a database's or a position index's id, qualified with its server's. */
export function qualify(serverId: string, id: string): string {
  return `${serverId}/${id}`;
}

/** A ref's server id and the id on the server. */
export function splitRef(ref: string): { serverId: string; id: string } {
  const slash = ref.indexOf('/');
  if (slash < 0) return { serverId: getOriginServer().id, id: ref };
  return { serverId: ref.slice(0, slash), id: ref.slice(slash + 1) };
}

/**
 * A ref as the app kept it before there were several servers: a plain id, which was the origin's.
 * Kept state (open documents, drafts) is read through this.
 */
export function legacyRef(ref: string): string {
  return ref.includes('/') ? ref : qualify(getOriginServer().id, ref);
}

// The hosts of servers on the user's own machine, which speak plain http
const LOCAL_HOST = /^(localhost|127\.0\.0\.1|\[::1\])(:\d+)?(\/|$)/i;

/**
 * A URL as the user typed it, as an added server keeps it: no trailing slash or /api. Without a
 * scheme, it's http for a server on the user's machine, https for any other.
 */
export function normalizeServerUrl(url: string): string {
  let normalized = url.trim().replace(/\/+$/, '');
  if (!/^https?:\/\//i.test(normalized)) {
    normalized = `${LOCAL_HOST.test(normalized) ? 'http' : 'https'}://${normalized}`;
  }
  return normalized.replace(/\/api$/, '');
}

/**
 * Adds a server, after asking it which it is (`GET /api/server`); it then has the id it gives
 * itself, or that id with a number if another server has it. The server must let this site's
 * pages call it (CORS), and accept the token, if one is given.
 */
export async function addServer(url: string, token: string | null): Promise<Server> {
  const normalized = normalizeServerUrl(url);
  let info: ServerInfo;
  try {
    const res = await fetch(`${normalized}/api/server`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (res.status === 401) throw new Error('The server wants an access token, or another one');
    if (!res.ok) throw new Error(`The server answered ${res.status}`);
    info = (await res.json()) as ServerInfo;
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    throw new Error(
      message === 'Failed to fetch'
        ? `Can't reach ${normalized}: it's down, or it doesn't let this site's pages use it`
        : message
    );
  }
  if (!SERVER_ID.test(info.id)) throw new Error(`The server's id isn't a valid one: ${info.id}`);
  if (servers.some((s) => s.url === normalized)) throw new Error(`${normalized} has been added already`);
  let id = info.id;
  for (let n = 2; servers.some((s) => s.id === id); n++) id = `${info.id}${n}`;
  const server = addedServer({ id, name: info.name, url: normalized, token: token || null });
  setServers([...servers, server]);
  return server;
}

/** Removes an added server; the origin stays. */
export function removeServer(id: string) {
  setServers(servers.filter((s) => s.origin || s.id !== id));
}
