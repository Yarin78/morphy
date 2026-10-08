import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { initServers } from './api/servers'
import './index.css'
import App from './app/App.tsx'

// The ids of databases depend on which server the app came from, so that's asked first
await initServers()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
