import { useEffect } from 'react';
import { openDatabaseFile } from '../api/client';
import { getOriginServer } from '../api/servers';
import { useDocuments } from './documentsStore';
import { showError } from './errorStore';

/**
 * What the desktop app gives the web app, through its preload script
 * (apps/morphy-desktop/src/preload.cjs). Undefined in a browser.
 */
export interface MorphyDesktop {
  /** Shows the file dialog for a database file; its path, or null if none was chosen. */
  chooseDatabaseFile(): Promise<string | null>;
  /**
   * Calls back with each database file to open: from the File menu, Open Recent, Finder or the
   * Dock. Returns the function that stops it.
   */
  onOpenDatabasePath(callback: (path: string) => void): () => void;
}

declare global {
  interface Window {
    morphyDesktop?: MorphyDesktop;
  }
}

/** The desktop app's native side, when the web app runs in it. */
export function desktop(): MorphyDesktop | undefined {
  return window.morphyDesktop;
}

/** Opens the database files the desktop app asks to, each as a database document. */
export function useDesktopOpenFiles() {
  const { dispatch } = useDocuments();
  useEffect(() => {
    const api = desktop();
    if (!api) return;
    return api.onOpenDatabasePath((path) => {
      // The desktop app's own server is the one it came from
      openDatabaseFile(getOriginServer().id, path, false)
        .then((db) => dispatch({ type: 'openDatabase', databaseId: db.id, name: db.displayName }))
        .catch((err: unknown) => showError(`Opening ${path} failed`, err));
    });
  }, [dispatch]);
}
