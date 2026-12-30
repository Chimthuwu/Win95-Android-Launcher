// The hidden screen-sharing window's line to the main process.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('host', {
  onOffer: (fn) => ipcRenderer.on('offer', (_e, id, sdp, view, iceServers) => fn(id, sdp, view, iceServers)),
  onScreen: (fn) => ipcRenderer.on('screen', (_e, view) => fn(view)),
  onField: (fn) => ipcRenderer.on('field', (_e, on) => fn(on)),
  onTell: (fn) => ipcRenderer.on('tell', (_e, msg) => fn(msg)),
  onDrop: (fn) => ipcRenderer.on('drop', () => fn()),
  answer: (id, sdp, error) => ipcRenderer.send('remote-answer', id, sdp, error),
  input: (msg) => ipcRenderer.send('remote-input', msg),
  state: (connected) => ipcRenderer.send('remote-state', connected),
});
