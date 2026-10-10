import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { fetchDatabases, openDatabaseFile, removeDatabase } from '../../api/client';
import type { DatabaseList, DatabaseResponse, ServerDatabases } from '../../api/types';
import { getOriginServer, signIn, useServers } from '../../api/servers';
import { desktop } from '../desktop';
import { useDocuments } from '../documentsStore';

function formatOf(path: string): string {
  if (path.endsWith('.2cbh')) return 'ChessBase (new)';
  if (path.endsWith('.cbh')) return 'ChessBase';
  if (path.endsWith('.pgn')) return 'PGN';
  return '';
}

function messageOf(err: unknown): string {
  return err instanceof Error ? err.message : String(err);
}

/**
 * The databases of every server (see servers.ts), server by server: those of its configuration,
 * then the files opened by their path, most recent first (only a server on the user's own machine
 * opens files). Clicking one opens it.
 */
export function DatabasesPane() {
  const servers = useServers();
  const [list, setList] = useState<DatabaseList | null>(null);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(() => {
    fetchDatabases()
      .then((res) => {
        setList(res);
        setError(null);
      })
      .catch((err: unknown) => setError(messageOf(err)));
  }, []);

  // Again when servers are added or removed
  useEffect(reload, [reload, servers]);

  const forget = (db: DatabaseResponse) => {
    removeDatabase(db.id)
      .then(reload)
      .catch((err: unknown) => setError(messageOf(err)));
  };

  return (
    <div className="pane-page">
      <h1>All Databases</h1>
      {error && <p className="pane-error">{error}</p>}
      {!list && !error && <p className="pane-muted">Loading…</p>}
      {list?.servers.map((s) => (
        <ServerSection key={s.server.id} databases={s} titled={list.servers.length > 1} onChanged={reload} onForget={forget} />
      ))}
    </div>
  );
}

function ServerSection({
  databases,
  titled,
  onChanged,
  onForget,
}: {
  databases: ServerDatabases;
  /** Whether it's one of several, shown under the server's name */
  titled: boolean;
  onChanged: () => void;
  onForget: (db: DatabaseResponse) => void;
}) {
  const { server, error, canOpenFiles } = databases;
  const configured = databases.databases.filter((db) => db.source !== 'file');
  const files = databases.databases.filter((db) => db.source === 'file');
  return (
    <section className="server-section">
      {titled && (
        <h2>
          {server.name} <span className="server-id">{server.id}</span>
        </h2>
      )}
      {error?.status === 401 ? (
        <p className="pane-muted">
          {server.name} wants you to sign in.{' '}
          <button type="button" className="search-button primary" onClick={() => signIn(server)}>
            Sign In
          </button>
        </p>
      ) : error ? (
        <p className="pane-error">{error.serverMessage ?? error.message}</p>
      ) : (
        configured.length === 0 && <p className="pane-muted">No databases are configured.</p>
      )}
      {configured.length > 0 && <DatabaseTable databases={configured} />}
      {canOpenFiles && (
        <>
          <h3>Recent files</h3>
          <OpenFileForm serverId={server.id} onOpened={onChanged} />
          {files.length > 0 && <DatabaseTable databases={files} onForget={onForget} />}
        </>
      )}
    </section>
  );
}

function DatabaseTable({
  databases,
  onForget,
}: {
  databases: DatabaseResponse[];
  onForget?: (db: DatabaseResponse) => void;
}) {
  const { dispatch } = useDocuments();
  return (
    <table className="database-table">
      <thead>
        <tr>
          <th>Name</th>
          <th>Format</th>
          <th>Path</th>
          {onForget && <th />}
        </tr>
      </thead>
      <tbody>
        {databases.map((db) => (
          <tr
            key={db.id}
            onClick={() => dispatch({ type: 'openDatabase', databaseId: db.id, name: db.displayName })}
            title="Open the database"
          >
            <td className="database-name">{db.displayName}</td>
            <td className="database-format">
              {formatOf(db.path)}
              {db.readOnly && <span className="database-readonly">read-only</span>}
            </td>
            <td className="database-path">{db.path}</td>
            {onForget && (
              <td className="database-forget">
                <button
                  type="button"
                  title="Remove from the recent files (the file is kept)"
                  onClick={(e) => {
                    e.stopPropagation();
                    onForget(db);
                  }}
                >
                  ×
                </button>
              </td>
            )}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/**
 * Opens a database file by the path typed in (or, in the desktop app, chosen in a file dialog), and
 * then the database itself.
 */
function OpenFileForm({ serverId, onOpened }: { serverId: string; onOpened: () => void }) {
  const { dispatch } = useDocuments();
  const [path, setPath] = useState('');
  const [readOnly, setReadOnly] = useState(false);
  const [opening, setOpening] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const open = (path: string) => {
    setOpening(true);
    openDatabaseFile(serverId, path, readOnly)
      .then((db) => {
        setPath('');
        setError(null);
        onOpened();
        dispatch({ type: 'openDatabase', databaseId: db.id, name: db.displayName });
      })
      .catch((err: unknown) => setError(messageOf(err)))
      .finally(() => setOpening(false));
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (path.trim()) open(path.trim());
  };

  // In the desktop app, a file of its own server can be chosen in the usual file dialog
  const api = serverId === getOriginServer().id ? desktop() : undefined;
  const browse = api
    ? () => {
        api
          .chooseDatabaseFile()
          .then((chosen) => chosen && open(chosen))
          .catch((err: unknown) => setError(messageOf(err)));
      }
    : null;

  return (
    <form className="open-file-form" onSubmit={submit}>
      <input
        type="text"
        value={path}
        onChange={(e) => setPath(e.target.value)}
        placeholder="Path of a database file (.2cbh, .cbh, .pgn)"
        spellCheck={false}
      />
      <label>
        <input type="checkbox" checked={readOnly} onChange={(e) => setReadOnly(e.target.checked)} />
        Read-only
      </label>
      <button type="submit" className="search-button primary" disabled={opening || !path.trim()}>
        Open
      </button>
      {browse && (
        <button type="button" className="search-button" disabled={opening} onClick={browse}>
          Choose File…
        </button>
      )}
      {error && <p className="pane-error">{error}</p>}
    </form>
  );
}
