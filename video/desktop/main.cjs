const {app, BrowserWindow, WebContentsView, ipcMain, session} = require('electron');
const net = require('node:net');
const fs = require('node:fs');
const path = require('node:path');
const {pathToFileURL} = require('node:url');
if(process.env.QUIETSCROLL_QA_MUTE==='1' && process.env.QUIETSCROLL_QA_PROFILE) app.setPath('userData',process.env.QUIETSCROLL_QA_PROFILE);
const resources = app.isPackaged ? path.join(process.resourcesPath, 'video') : path.join(__dirname, '../resources');
const source = name => fs.readFileSync(path.join(resources, name + '.js'), 'utf8');
const engine = ['player-core', 'site-adapters', 'player-bridge'].map(source).join('\n');
const adFilter = source('youtube-adblock');
const destinations = {youtube: 'https://m.youtube.com/', shorts: 'https://m.youtube.com/shorts/', reels: 'https://www.instagram.com/reels/'};
const owned = value => { try { return ['youtube.com','www.youtube.com','m.youtube.com','instagram.com','www.instagram.com'].includes(new URL(value).hostname); } catch { return false; } };
const permitted = value => { try { const u = new URL(value); return u.protocol === 'https:' && (owned(value) || ['accounts.google.com','www.google.com','consent.google.com','accounts.youtube.com','www.facebook.com'].includes(u.hostname)); } catch { return false; } };
let controlServer, parentTimer;
let window, media, timer, auto = false, ready = false, busy = false, closing = false, repeat = false;
function send(value) { if (window && !window.isDestroyed()) window.webContents.send('video-state', value); }
function command(value) {
  if (ready && media && !media.webContents.isDestroyed()) return media.webContents.executeJavaScript('globalThis.QuietScrollPlayer?.command(' + JSON.stringify(value) + ')').catch(() => {});
}
function stop() {
  if (closing) return;
  closing = true;
  clearInterval(timer);clearInterval(parentTimer);controlServer?.close();
  if (media && !media.webContents.isDestroyed()) { media.webContents.setAudioMuted(true); media.webContents.stop(); media.webContents.close(); }
  app.quit();
}
if(process.env.QUIETSCROLL_VIDEO_PIPE) {
  controlServer=net.createServer(socket=>{
    let buffer='';
    socket.setEncoding('utf8');
    socket.on('error',()=>{});
    socket.on('data',part=>{
      buffer+=part;
      if(buffer.length>64){socket.destroy();return;}
      if(buffer.includes('mute\n') && media && !media.webContents.isDestroyed())media.webContents.setAudioMuted(true);
      if(buffer.includes('close\n')){socket.end();stop();}
    });
  });
  controlServer.on('error',error=>{console.error('Video control channel failed',error.code);stop()});
  controlServer.listen(process.env.QUIETSCROLL_VIDEO_PIPE);
}
if(process.env.QUIETSCROLL_VIDEO_MANAGED==='1' && process.env.QUIETSCROLL_PARENT_PID) {
  parentTimer=setInterval(()=>{try{process.kill(Number(process.env.QUIETSCROLL_PARENT_PID),0)}catch{stop()}},3000);
}
const qaLog=(...args)=>{if(process.env.QUIETSCROLL_QA_MUTE==='1')console.log('[quietscroll-qa]',...args)};
app.whenReady().then(async () => {
  qaLog('ready');
  app.setName('QuietScroll');
  const partition = 'persist:quietscroll-video';
  session.fromPartition(partition).webRequest.onBeforeRequest({urls:['https://*/*']}, (details, next) => {
    const u = new URL(details.url);
    const block = /(^|\.)(doubleclick\.net|googlesyndication\.com|googleadservices\.com)$/.test(u.hostname) ||
      (/(^|\.)youtube\.com$/.test(u.hostname) && /^\/(pagead\/|api\/stats\/ads)/.test(u.pathname));
    next({cancel:block});
  });
  window = new BrowserWindow({width:1060,height:820,minWidth:420,minHeight:550,title:'QuietScroll · 동영상',autoHideMenuBar:true,backgroundColor:'#101113',
    webPreferences:{preload:path.join(__dirname,'preload.cjs'),nodeIntegration:false,contextIsolation:true,sandbox:true}});
  media = new WebContentsView({webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true,autoplayPolicy:'no-user-gesture-required'}});
  const remote = media.webContents;
  window.on('closed',()=>{qaLog('window-closed');stop()});
  remote.setAudioMuted(process.env.QUIETSCROLL_QA_MUTE === '1');
  remote.setUserAgent(remote.getUserAgent().replace(/\s(?:Electron|quietscroll-video)\/[^\s]+/gi,''));
  window.contentView.addChildView(media);
  const layout = () => { const [w,h] = window.getContentSize(); media.setBounds({x:0,y:72,width:w,height:Math.max(1,h-132)}); };
  window.on('resize',layout); layout();
  remote.on('will-navigate',(event,url) => { if (!permitted(url)) event.preventDefault(); });
  remote.setWindowOpenHandler(details => permitted(details.url) ? {action:'allow',overrideBrowserWindowOptions:{parent:window,width:480,height:720,autoHideMenuBar:true,webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true}}} : {action:'deny'});
  remote.on('did-start-navigation', event => { if(event.isMainFrame&&!event.isSameDocument){ready=false;send({loading:true,auto});} });
  remote.on('dom-ready',async () => {
    if (!owned(remote.getURL())) { send({message:'사이트 화면에서 로그인해 주세요',auto:false}); return; }
    try {
      await remote.executeJavaScript('globalThis.webkit={messageHandlers:{quietScroll:{postMessage:s=>{globalThis.__quietVideoState=s}}}};\n'+engine);
      ready=true;
      await command({type:'configure',auto,speed:1,adBlock:true,suspended:false});
    } catch { send({message:'페이지 준비를 기다리고 있어요',auto}); }
  });
  window.webContents.on('render-process-gone',(_event,details)=>qaLog('renderer-gone',details));
  await window.loadURL(pathToFileURL(app.isPackaged ? path.join(process.resourcesPath,'ui','index.html') : path.join(__dirname,'index.html')).href);
  qaLog('controls-ready',window.webContents.getURL());
  await remote.loadURL('about:blank');
  qaLog('created',remote.isAudioMuted());
  try { remote.debugger.attach('1.3'); await remote.debugger.sendCommand('Page.enable'); await remote.debugger.sendCommand('Page.addScriptToEvaluateOnNewDocument',{source:'globalThis.__quietAdBlockEnabled=true;\n'+adFilter}); }
  catch { send({message:'광고 필터 초기화 확인 필요',auto}); }
  ipcMain.on('video-action',(event,value) => {
    if(event.sender!==window.webContents||!value||typeof value!=='object')return;
    if(value.type==='close'){stop();return;}
    if(value.type==='destination'&&Object.hasOwn(destinations,value.value)){auto=false;void command({type:'auto',value:false});void remote.loadURL(destinations[value.value]).catch(()=>send({message:'연결을 확인해 주세요'}));return;}
    if(value.type==='auto'){auto=!auto;void command({type:'auto',value:auto});send({auto});return;}
    if(['playPause','next','previous'].includes(value.type))void command({type:value.type});
    if(value.type==='repeat'){repeat=!repeat;void command({type:'repeat',value:repeat});}
    if(value.type==='speed'&&[0.75,1,1.25,1.5,2].includes(value.value))void command({type:'speed',value:value.value});
    if(value.type==='seek'&&Number.isFinite(value.fraction))void command({type:'seek',fraction:Math.max(0,Math.min(1,value.fraction))});
  });
  qaLog('filter-ready');
  await remote.loadURL(destinations.shorts).catch(()=>send({message:'연결을 확인해 주세요'}));
  qaLog('remote-ready',remote.getURL());
  timer=setInterval(async()=>{
    if(busy||closing||!ready||window.isMinimized()||!owned(remote.getURL()))return;
    busy=true;
    try { const state=await remote.executeJavaScript('JSON.stringify(globalThis.__quietVideoState||{})');const value=JSON.parse(state);auto=!!value.auto;send({...value,auto}); } catch {} finally {busy=false;}
  },500);
  window.on('minimize',()=>{void command({type:'suspend',value:true});remote.executeJavaScript("document.querySelectorAll('video,audio').forEach(v=>v.pause())").catch(()=>{});});
  window.on('restore',()=>void command({type:'suspend',value:false}));

});
app.on('window-all-closed',stop);
process.on('unhandledRejection',error=>console.error('QuietScroll video startup failed',error));
