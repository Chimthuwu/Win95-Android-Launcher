// Stands in for the Android app's window.Win95Pc in remote-e2e.js.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('Win95Pc', {
  offer: (sdp) => ipcRenderer.send('fake-offer', sdp),
  close: () => ipcRenderer.send('fake-close'),
});
