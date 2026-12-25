// What the page needs from the desktop app: where the phone can download the APK, and finding the phone.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('win95Desktop', {
  installInfo: () => ipcRenderer.invoke('install-info'),
  /** Phones on this network running the launcher's PC connection, as "ip:port". */
  findPhones: () => ipcRenderer.invoke('find-phones'),
  /** A newer version of this app: { state, version, bytes, total } (update.js). */
  update: {
    status: () => ipcRenderer.invoke('update-status'),
    onState: (fn) => ipcRenderer.on('update-state', (_e, s) => fn(s)),
    restart: () => ipcRenderer.invoke('update-restart'),
  },
  /** "Control Phone" (phone.js): the phone's screen in a window on this PC. */
  phone: {
    start: (address) => ipcRenderer.invoke('phone-start', String(address || '')),
    /** A QR code for Android's "Pair device with QR code", and what came of it once it is scanned. */
    qrCode: () => ipcRenderer.invoke('phone-qr'),
    qrScanned: () => ipcRenderer.invoke('phone-qr-scanned'),
    qrGone: () => ipcRenderer.invoke('phone-qr-gone'),
    pair: (address, code) => ipcRenderer.invoke('phone-pair', String(address || ''), String(code || '')),
    onProgress: (fn) => ipcRenderer.on('phone-progress', (_e, text) => fn(text)),
  },
  /** My Briefcase automatic sync (briefcase/sync.js, in the main process): status and target. */
  briefcase: {
    status: () => ipcRenderer.invoke('briefcase-status'),
    setTarget: (address, token) => ipcRenderer.invoke('briefcase-set-target', String(address || ''), String(token || '')),
    clearTarget: () => ipcRenderer.invoke('briefcase-clear-target'),
    forget: () => ipcRenderer.invoke('briefcase-clear-target'),
    openFolder: () => ipcRenderer.invoke('briefcase-open'),
    onStatus: (fn) => ipcRenderer.on('briefcase-status', (_e, s) => fn(s)),
  },
  /** My Suitcase desktop shortcut + sign-in startup (briefcase/suitcase.js). */
  suitcase: {
    status: () => ipcRenderer.invoke('suitcase-status'),
    setShortcutEnabled: (on) => ipcRenderer.invoke('suitcase-set-shortcut', !!on),
    create: () => ipcRenderer.invoke('suitcase-create'),
    createAlternate: () => ipcRenderer.invoke('suitcase-create-alt'),
    remove: () => ipcRenderer.invoke('suitcase-remove'),
    setStartup: (on) => ipcRenderer.invoke('suitcase-set-startup', !!on),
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
