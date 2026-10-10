import { useState, type FormEvent } from 'react';
import { addServer, connectLocalApp, LOCAL_APP_URL, removeServer, type Server, signOut, useServers } from '../api/servers';

/** Who the app is signed in to a server as, as far as it knows. */
function account(server: Server): string | null {
  if (typeof server.auth === 'object') return `signed in as ${server.auth.email}`;
  if (!server.origin && server.token) return 'with an access token';
  return null;
}

/**
 * The servers whose databases the app shows (see servers.ts): the one it came from, which is
 * always there, and those added here, by their URL and, if they want one, an access token.
 */
export function ServersSettings() {
  const servers = useServers();
  const [url, setUrl] = useState('');
  const [token, setToken] = useState('');
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [connectError, setConnectError] = useState<string | null>(null);
  // The Morphy app on this computer, unless this is it, or it's been added already
  const canConnectLocal = !servers.some((s) => (s.origin ? s.id === 'local' : s.url === LOCAL_APP_URL));

  const connect = () => {
    setConnectError(null);
    connectLocalApp().catch((err: unknown) => setConnectError(err instanceof Error ? err.message : String(err)));
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!url.trim()) return;
    setAdding(true);
    addServer(url, token.trim() || null)
      .then(() => {
        setUrl('');
        setToken('');
        setError(null);
      })
      .catch((err: unknown) => setError(err instanceof Error ? err.message : String(err)))
      .finally(() => setAdding(false));
  };

  return (
    <div className="servers-settings">
      <p className="settings-footnote">
        The app shows the databases of all these servers. A database is named by its server's id and its own, as{' '}
        <code>local/my-games</code>.
      </p>
      <ul className="server-list">
        {servers.map((s) => (
          <li key={s.id}>
            <span className="server-list-name">{s.name}</span>
            <span className="server-id">{s.id}</span>
            <span className="server-list-url">
              {s.origin ? 'the server this app came from' : s.url}
              {account(s) && ` · ${account(s)}`}
            </span>
            {(typeof s.auth === 'object' || (!s.origin && s.token)) && (
              <button type="button" className="dialog-secondary" onClick={() => void signOut(s)}>
                Sign Out
              </button>
            )}
            {!s.origin && (
              <button type="button" className="dialog-secondary" onClick={() => removeServer(s.id)}>
                Remove
              </button>
            )}
          </li>
        ))}
      </ul>
      {canConnectLocal && (
        <div className="server-connect">
          <h3>The Morphy app on this computer</h3>
          <p className="settings-note">
            With the Morphy app running on this computer, the databases on it can be used here too.
          </p>
          <button type="button" onClick={connect}>
            Connect
          </button>
          {connectError && <p className="pane-error">{connectError}</p>}
        </div>
      )}
      <form className="server-add" onSubmit={submit}>
        <h3>Add a server</h3>
        <input
          type="text"
          value={url}
          onChange={(e) => setUrl(e.target.value)}
          placeholder="URL, e.g. https://morphy.example.com or http://127.0.0.1:47470"
          spellCheck={false}
        />
        <input
          type="password"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          placeholder="Access token, if it wants one"
          autoComplete="off"
        />
        <button type="submit" disabled={adding || !url.trim()}>
          Add
        </button>
        {error && <p className="pane-error">{error}</p>}
        <p className="settings-note">
          The server must let this app's pages use it. The one on your computer has its access token in the
          access-token file of its folder.
        </p>
      </form>
    </div>
  );
}
