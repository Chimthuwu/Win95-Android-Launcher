// What the page needs from the desktop app: where the phone can download the APK, and finding the phone.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('win95Desktop', {
  installInfo: () => ipcRenderer.invoke('install-info'),
  /** Phones on this network running the launcher's PC connection, as "ip:port". */
  findPhones: () => ipcRenderer.invoke('find-phones'),
  /** A newer version of this app, downloaded and waiting (update.js). */
  update: {
    status: () => ipcRenderer.invoke('update-status'),
    onReady: (fn) => ipcRenderer.on('update-ready', (_e, version) => fn(version)),
    restart: () => ipcRenderer.invoke('update-restart'),
  },
  /** "Control Phone" (phone.js): the phone's screen in a window on this PC. */
  phone: {
    start: (address) => ipcRenderer.invoke('phone-start', String(address || '')),
    pair: (address, code) => ipcRenderer.invoke('phone-pair', String(address || ''), String(code || '')),
    onProgress: (fn) => ipcRenderer.on('phone-progress', (_e, text) => fn(text)),
  },
  /** Phone remote control (remote/agent.js): its settings, and the phone once it has linked. */
  remote: {
    status: () => ipcRenderer.invoke('remote-status'),
    onStatus: (fn) => ipcRenderer.on('remote-status', (_e, s) => fn(s)),
    enable: (on) => ipcRenderer.invoke('remote-enable', !!on),
    newCode: () => ipcRenderer.invoke('remote-new-code'),
    anywhere: (on) => ipcRenderer.invoke('remote-anywhere', !!on),
    removeDevice: (id) => ipcRenderer.invoke('remote-remove-device', id),
    phone: () => ipcRenderer.invoke('remote-phone'),
    onPhone: (fn) => ipcRenderer.on('remote-phone', (_e, p) => fn(p)),
  },
});
