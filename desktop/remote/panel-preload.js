// The Remote Control panel and the "your phone is controlling this PC" banner.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('remote', {
  status: () => ipcRenderer.invoke('remote-status'),
  onStatus: (fn) => ipcRenderer.on('remote-status', (_e, s) => fn(s)),
  enable: (on) => ipcRenderer.invoke('remote-enable', !!on),
  newCode: () => ipcRenderer.invoke('remote-new-code'),
  disconnect: () => ipcRenderer.invoke('remote-disconnect'),
});
