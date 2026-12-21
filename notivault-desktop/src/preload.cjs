const { contextBridge, ipcRenderer } = require('electron');

const call = (ch) => (...a) => ipcRenderer.invoke(ch, ...a);
const on = (ch) => (fn) => ipcRenderer.on(ch, (_e, d) => fn(d));

contextBridge.exposeInMainWorld('vault', {
  state: call('vault:state'),
  unlock: call('vault:unlock'),
  list: call('vault:list'),
  apps: call('vault:apps'),
  remove: call('vault:delete'),
  deleteAll: call('vault:deleteAll'),
  copy: call('vault:copy'),
  settings: call('vault:settings'),
  set: call('vault:set'),
  exclude: call('vault:exclude'),
  setPin: call('vault:setPin'),
  openDataFolder: call('vault:openDataFolder'),
  onNew: on('vault:new'),
  onStatus: on('vault:status'),
  onLocked: on('vault:locked'),
  onSettings: on('vault:settings'),
});
