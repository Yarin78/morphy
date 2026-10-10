// The app's icon in the menu bar, which keeps it there while its window is closed: the server on
// this machine keeps running, for the sites paired with it (the Morphy web app on a public site,
// which shows the databases on this machine too). Its menu opens the window, lists the paired
// sites, to unpair them, sets whether the app opens at login, and quits.

import { app, dialog, Menu, nativeImage, Tray } from 'electron';
import { join } from 'node:path';

/**
 * @param {{
 *   openWindow: () => void,
 *   serverUrl: () => string | null,
 * }} actions
 */
export function createTray({ openWindow, serverUrl }) {
  const icon = nativeImage.createFromPath(join(import.meta.dirname, 'icons', 'trayTemplate.png'));
  icon.setTemplateImage(true);
  const tray = new Tray(icon);
  tray.setToolTip('Morphy');

  const showMenu = async () => {
    const sites = await pairedSites(serverUrl());
    const menu = Menu.buildFromTemplate([
      { label: 'Open Morphy', click: openWindow },
      { type: 'separator' },
      {
        label: 'Paired Sites',
        submenu:
          sites === null
            ? [{ label: 'The server is starting…', enabled: false }]
            : sites.length === 0
              ? [{ label: 'None: connect from a site’s Settings → Servers', enabled: false }]
              : sites.map((origin) => ({
                  label: origin,
                  submenu: [{ label: 'Unpair…', click: () => unpair(serverUrl(), origin) }],
                })),
      },
      {
        label: 'Open at Login',
        type: 'checkbox',
        checked: app.getLoginItemSettings().openAtLogin,
        click: (item) => app.setLoginItemSettings({ openAtLogin: item.checked }),
      },
      { type: 'separator' },
      { label: 'Quit Morphy', click: () => app.quit() },
    ]);
    tray.popUpContextMenu(menu);
  };
  tray.on('click', showMenu);
  tray.on('right-click', showMenu);
  return tray;
}

/** The server's API and its access token, from the URL the app opens it at. */
function api(url) {
  const parsed = new URL(url);
  return { base: `${parsed.origin}/api`, token: parsed.searchParams.get('token') };
}

/** The sites paired with the server, or null if it can't be asked. */
async function pairedSites(url) {
  if (!url) return null;
  const { base, token } = api(url);
  try {
    const res = await fetch(`${base}/paired-sites`, { headers: { Authorization: `Bearer ${token}` } });
    return res.ok ? await res.json() : null;
  } catch {
    return null;
  }
}

async function unpair(url, origin) {
  const { response } = await dialog.showMessageBox({
    type: 'question',
    buttons: ['Unpair', 'Cancel'],
    defaultId: 0,
    cancelId: 1,
    message: `Unpair ${origin}?`,
    detail: 'Its pages will no longer be able to use the databases on this computer.',
  });
  if (response !== 0 || !url) return;
  const { base, token } = api(url);
  await fetch(`${base}/paired-sites?${new URLSearchParams({ origin })}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` },
  });
}
