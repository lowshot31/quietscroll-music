const {contextBridge, ipcRenderer} = require('electron');
contextBridge.exposeInMainWorld('quietVideo', {
  action: message => ipcRenderer.send('video-action', message),
  onState: listener => ipcRenderer.on('video-state', (_event, value) => listener(value)),
});
