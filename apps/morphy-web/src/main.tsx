import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { getOriginServer, initServers } from './api/servers'
import './index.css'
import App from './app/App.tsx'
import { SignInPage } from './app/SignInPage.tsx'

// The ids of databases depend on which server the app came from, so that's asked first
await initServers()

// A server that wants a sign-in gets one before anything else
const signedOut = getOriginServer().auth === 'signed-out'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    {signedOut ? <SignInPage /> : <App />}
  </StrictMode>,
)
