import { getOriginServer, signIn } from '../api/servers';

/**
 * Shown instead of the app while the server it came from wants a sign-in (the public server, for
 * those on its list). A refused sign-in comes back with why, in the login-error parameter.
 */
export function SignInPage() {
  const refused = new URLSearchParams(window.location.search).get('login-error');
  const server = getOriginServer();
  return (
    <div className="sign-in-page">
      <div className="sign-in-box">
        <img src="/morphy-icon.png" alt="" width={72} height={72} />
        <h1>Morphy</h1>
        <p className="pane-muted">Sign in to use {server.name}.</p>
        {refused && <p className="pane-error">{refused}</p>}
        <button type="button" className="search-button primary" onClick={() => signIn(server)}>
          Sign in with Google
        </button>
      </div>
    </div>
  );
}
