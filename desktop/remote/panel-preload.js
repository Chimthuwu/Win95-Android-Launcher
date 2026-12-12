// The "your phone is controlling this PC" banner's one button.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('remote', {
  disconnect: () => ipcRenderer.invoke('remote-disconnect'),
});
