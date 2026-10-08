// What the desktop app gives the web app, as window.morphyDesktop (see the web app's
// src/app/desktop.ts). Sandboxed preload scripts are CommonJS.

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('morphyDesktop', {
  /** Shows the file dialog for a database file; its path, or null if none was chosen. */
  chooseDatabaseFile: () => ipcRenderer.invoke('choose-database-file'),

  /**
   * Calls back with each database file to open: from File → Open, Open Recent, Finder or the
   * Dock, including those opened before the web app was ready. Returns the function that stops it.
   */
  onOpenDatabasePath: (callback) => {
    const listener = (_event, path) => callback(path);
    ipcRenderer.on('open-database-path', listener);
    ipcRenderer.send('renderer-ready');
    return () => ipcRenderer.removeListener('open-database-path', listener);
  },
});
