// The hidden screen-sharing window's line to the main process.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('host', {
  onOffer: (fn) => ipcRenderer.on('offer', (_e, id, sdp, sourceId, iceServers) => fn(id, sdp, sourceId, iceServers)),
  onDrop: (fn) => ipcRenderer.on('drop', () => fn()),
  answer: (id, sdp, error) => ipcRenderer.send('remote-answer', id, sdp, error),
  input: (msg) => ipcRenderer.send('remote-input', msg),
  state: (connected) => ipcRenderer.send('remote-state', connected),
});
