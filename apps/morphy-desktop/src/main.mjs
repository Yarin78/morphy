// The desktop app: a window showing the web app, served by morphy-server running on this machine
// (see server.mjs). The window gets a few native things through the preload script: a file dialog
// to open a database file with, and the database files opened from the File menu, from Finder or
// dropped on the Dock icon.
//
// Closing the window leaves the app in the menu bar (see tray.mjs), with its server running: the
// companion of the sites paired with it, whose web app shows the databases on this machine too.
// Opened at login, it starts there, without a window.

import { app, BrowserWindow, dialog, ipcMain, Menu, shell } from 'electron';
import { writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { buildMenu } from './menu.mjs';
import { ensureServer, stopServer } from './server.mjs';
import { createTray } from './tray.mjs';

// The server's home: the user's databases and their configuration, the same one the companion
// uses (MORPHY_HOME sets another, for trying things out). Electron's own files (the web app's
// local storage, caches) go in a folder of their own within it.
const home = process.env.MORPHY_HOME ?? join(app.getPath('appData'), 'Morphy');
app.setPath('userData', join(home, 'Desktop'));

const DATABASE_EXTENSIONS = ['2cbh', 'cbh', 'pgn'];

// Set when MORPHY_SMOKE_TEST is: the app starts, shows the web app, saves a screenshot of it and
// what it found to the given directory (or the system's temp directory), and quits
const smokeTest = process.env.MORPHY_SMOKE_TEST;

/** @type {import('electron').BrowserWindow | null} */
let mainWindow = null;
/** @type {{ url: string, port: number, child?: import('node:child_process').ChildProcess } | null} */
let server = null;
/** Database files to open once the web app listens for them */
const pendingPaths = [];
let rendererReady = false;

const firstInstance = app.requestSingleInstanceLock();
if (!firstInstance) {
  // The app is running already; it gets focused instead (second-instance)
  app.quit();
}

app.on('second-instance', () => openWindow());

// The Dock icon clicked, with the window closed
app.on('activate', () => openWindow());

/** Shows the window, making it again if it was closed. */
function openWindow() {
  if (mainWindow) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
    return;
  }
  createWindow();
  if (server) mainWindow.loadURL(server.url);
}

// macOS: a database file opened from Finder, the Dock or Open Recent. It can come before the app
// is ready, when it's what launched the app.
app.on('open-file', (event, path) => {
  event.preventDefault();
  openDatabasePath(path);
});

/** Opens a database file in the web app, once it's ready for it. */
function openDatabasePath(path) {
  app.addRecentDocument(path);
  if (rendererReady && mainWindow) {
    mainWindow.webContents.send('open-database-path', path);
    mainWindow.show();
  } else {
    pendingPaths.push(path);
    if (app.isReady()) openWindow();
  }
}

async function chooseDatabaseFile() {
  const result = await dialog.showOpenDialog(mainWindow, {
    title: 'Open Database',
    properties: ['openFile'],
    filters: [{ name: 'Chess databases', extensions: DATABASE_EXTENSIONS }],
  });
  if (result.canceled || result.filePaths.length === 0) return null;
  app.addRecentDocument(result.filePaths[0]);
  return result.filePaths[0];
}

/** Whether an IPC message comes from the web app as the server serves it, and nothing else. */
function fromServer(event) {
  return server !== null && new URL(event.senderFrame.url).origin === new URL(server.url).origin;
}

ipcMain.handle('choose-database-file', (event) => (fromServer(event) ? chooseDatabaseFile() : null));

ipcMain.on('renderer-ready', (event) => {
  if (!fromServer(event)) return;
  rendererReady = true;
  for (const path of pendingPaths.splice(0)) openDatabasePath(path);
});

const STARTING_PAGE =
  'data:text/html;charset=utf-8,' +
  encodeURIComponent(`<!doctype html><title>Morphy</title>
<body style="margin:0;height:100vh;display:grid;place-items:center;font:14px -apple-system,sans-serif;color:#888;background:#faf8f5">
Starting Morphy…</body>`);

function createWindow() {
  app.dock?.show();
  closingWindow = false;
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: 800,
    minHeight: 500,
    title: 'Morphy',
    show: !smokeTest,
    webPreferences: {
      preload: join(import.meta.dirname, 'preload.cjs'),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
    },
  });

  // Links to anything but the app open in the browser, never in the app's window
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (server && new URL(url).origin === new URL(server.url).origin) {
      return { action: 'allow' };
    }
    if (/^https?:/.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (server && new URL(url).origin !== new URL(server.url).origin) {
      event.preventDefault();
      if (/^https?:/.test(url)) shell.openExternal(url);
    }
  });
  // The web app refuses to be left while boards have unsaved changes (beforeunload), which a
  // browser asks the user about, but Electron just doesn't leave: the app wouldn't quit. So the
  // app asks instead. The changes are kept as drafts, and come back with their boards.
  mainWindow.webContents.on('will-prevent-unload', (event) => {
    const leaving = quitting ? 'Quit' : closingWindow ? 'Close' : 'Reload';
    const choice = dialog.showMessageBoxSync(mainWindow, {
      type: 'warning',
      buttons: [leaving, 'Cancel'],
      defaultId: 0,
      cancelId: 1,
      message: "Some boards have changes that aren't saved to a database",
      detail: 'They are kept, and are back on those boards when you open them again.',
    });
    if (choice === 0) {
      event.preventDefault(); // leave anyway
    } else {
      quitting = false;
      closingWindow = false;
    }
  });
  mainWindow.on('close', () => (closingWindow = true));
  // A reload starts the web app over; it says again when it listens for files to open
  mainWindow.webContents.on('did-start-navigation', ({ isMainFrame, isSameDocument }) => {
    if (isMainFrame && !isSameDocument) rendererReady = false;
  });
  mainWindow.on('closed', () => {
    mainWindow = null;
    rendererReady = false;
    // Only in the menu bar from now on, until the window is opened again
    if (!quitting) app.dock?.hide();
  });

  mainWindow.loadURL(STARTING_PAGE);
}

async function runSmokeTest() {
  const dir = smokeTest === '1' ? app.getPath('temp') : smokeTest;
  await new Promise((r) => setTimeout(r, 3000));
  const found = await mainWindow.webContents.executeJavaScript(`(async () => ({
    url: location.href,
    title: document.title,
    crossOriginIsolated: window.crossOriginIsolated,
    desktopApi: typeof window.morphyDesktop,
    databases: await fetch('/api/databases').then((r) => r.json()),
  }))()`);
  const image = await mainWindow.webContents.capturePage();
  writeFileSync(join(dir, 'morphy-smoke.png'), image.toPNG());
  const report = { server: server.url.replace(/token=.*/, 'token=…'), found };
  writeFileSync(join(dir, 'morphy-smoke.json'), JSON.stringify(report, null, 2));
  console.log(`Smoke test: wrote morphy-smoke.png and morphy-smoke.json to ${dir}`);
  app.quit();
}

app.whenReady().then(async () => {
  if (!firstInstance) return;
  Menu.setApplicationMenu(
    buildMenu({
      openDatabase: async () => {
        const path = await chooseDatabaseFile();
        if (path) openDatabasePath(path);
      },
    })
  );
  createTray({ openWindow, serverUrl: () => server?.url ?? null });
  // Opened at login, the app starts in the menu bar, as the companion of the sites paired with it
  const background = app.getLoginItemSettings().wasOpenedAtLogin || process.argv.includes('--background');
  if (background && !smokeTest) {
    app.dock?.hide();
  } else {
    createWindow();
  }
  try {
    server = await ensureServer({ home, packaged: app.isPackaged });
  } catch (e) {
    dialog.showErrorBox("Morphy couldn't start its server", e.message);
    app.exit(1);
    return;
  }
  if (!mainWindow) return;
  await mainWindow.loadURL(server.url);
  if (smokeTest) {
    runSmokeTest().catch((e) => {
      console.error('Smoke test failed:', e);
      process.exitCode = 1;
      app.quit();
    });
  }
});

// Whether the app is quitting, or the window closing, rather than the page reloading, when the web
// app asks to stay
let quitting = false;
let closingWindow = false;
app.on('before-quit', () => (quitting = true));

// The window closed, the app stays in the menu bar, its server running
app.on('window-all-closed', () => {});

// The server the app started is stopped with it, letting it close its databases first
let stopping = false;
app.on('will-quit', (event) => {
  const child = server?.child;
  if (!child || stopping) return;
  event.preventDefault();
  stopping = true;
  stopServer(child).finally(() => app.quit());
});
