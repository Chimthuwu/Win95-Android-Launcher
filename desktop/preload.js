// What the page needs from the desktop app: where the phone can download the APK, and finding the phone.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('win95Desktop', {
  installInfo: () => ipcRenderer.invoke('install-info'),
  /** Phones on this network running the launcher's PC connection, as "ip:port". */
  findPhones: () => ipcRenderer.invoke('find-phones'),
});
