const {app, BrowserWindow, WebContentsView, ipcMain, session, nativeTheme} = require('electron');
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
let controlServer, parentTimer, controlsReady=false, nativeListener=null;
const initialDestination=Object.hasOwn(destinations,process.env.QUIETSCROLL_VIDEO_START)?process.env.QUIETSCROLL_VIDEO_START:'shorts';
let navigationGeneration=0;
let window, media, timer, auto = false, ready = false, busy = false, closing = false, repeat = false, panelOpen = false, configuring = false;
function send(value) { if (window && !window.isDestroyed()) window.webContents.send('video-state', value); }
function command(value) {
  if (ready && media && !media.webContents.isDestroyed()) return media.webContents.executeJavaScript('globalThis.QuietScrollPlayer?.command(' + JSON.stringify(value) + ')').catch(() => {});
}
function navigate(destination) {
  auto=false;void command({type:'auto',value:false});ready=false;configuring=false;navigationGeneration++;
  send({auto:false,loading:true,destination});
  void media.webContents.loadURL(destinations[destination]).catch(()=>send({message:'연결을 확인해 주세요'}));
}
function stop() {
  if (closing) return;
  closing = true;
  clearInterval(timer);clearInterval(parentTimer);controlServer?.close();
  if (media && !media.webContents.isDestroyed()) { media.webContents.setAudioMuted(true); media.webContents.stop(); media.webContents.close(); }
  app.quit();
}
function nativeRequest(value) {
  if(!nativeListener||nativeListener.destroyed)return false;
  nativeListener.write('request:'+JSON.stringify(value)+'\n');
  return true;
}
if(process.env.QUIETSCROLL_VIDEO_PIPE) {
  controlServer=net.createServer(socket=>{
    socket.write(controlsReady?'ready\n':'starting\n');
    let buffer='';
    socket.setEncoding('utf8');
    socket.on('error',()=>{});
    socket.on('close',()=>{if(nativeListener===socket)nativeListener=null});
    socket.on('data',part=>{
      buffer+=part;
      if(buffer.length>8192){socket.destroy();return}
      let at;
      while((at=buffer.indexOf('\n'))>=0){
        const line=buffer.slice(0,at);buffer=buffer.slice(at+1);
        if(line==='listen'){nativeListener=socket;continue}
        if(line==='mute'&&media&&!media.webContents.isDestroyed())media.webContents.setAudioMuted(true);
        if(line==='close'){socket.end();stop();return}
        if(line==='focus'&&window&&!window.isDestroyed()){window.show();window.focus()}
        const destination=line.match(/^destination:(youtube|shorts|reels)$/);
        if(destination&&controlsReady)navigate(destination[1]);
        if(line.startsWith('download-state:')){
          try{
            const value=JSON.parse(line.slice(15));
            if(['idle','resolving','downloading','muxing','completed','failed','cancelled'].includes(value.phase))
              send({export:value});
          }catch{}
        }
      }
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
  app.setName('Voryve');
  const partition = 'persist:quietscroll-video';
  session.fromPartition(partition).webRequest.onBeforeRequest({urls:['https://*/*']}, (details, next) => {
    const u = new URL(details.url);
    const block = /(^|\.)(doubleclick\.net|googlesyndication\.com|googleadservices\.com)$/.test(u.hostname) ||
      (/(^|\.)youtube\.com$/.test(u.hostname) && /^\/(pagead\/|api\/stats\/ads)/.test(u.pathname));
    next({cancel:block});
  });
  window = new BrowserWindow({width:1060,height:820,minWidth:420,minHeight:550,title:'Voryve · 동영상',icon:path.join(app.isPackaged?path.join(process.resourcesPath,'ui'):__dirname,'voryve-icon.png'),autoHideMenuBar:true,backgroundColor:'#101113',
    webPreferences:{preload:path.join(__dirname,'preload.cjs'),nodeIntegration:false,contextIsolation:true,sandbox:true}});
  media = new WebContentsView({webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true,autoplayPolicy:'no-user-gesture-required'}});
  const remote = media.webContents;
  window.on('closed',()=>{qaLog('window-closed');stop()});
  remote.setAudioMuted(process.env.QUIETSCROLL_QA_MUTE === '1');
  remote.setUserAgent(remote.getUserAgent().replace(/\s(?:Electron|quietscroll-video)\/[^\s]+/gi,''));
  window.contentView.addChildView(media);
  // Chrome owns layout; only the trusted local renderer can position this view.
  media.setVisible(false);
  ipcMain.on('video-action',(event,value) => {
    if(event.sender!==window.webContents||!value||typeof value!=='object')return;
    if(value.type==='theme'&&['system','dark','light'].includes(value.value)){nativeTheme.themeSource=value.value;return;}
    if(value.type==='viewport'){
      const r=value.rect, [w,h]=window.getContentSize();
      if(!r||!['x','y','width','height','radius'].every(k=>Number.isFinite(r[k])))return;
      const x=Math.max(0,Math.min(w-1,Math.round(r.x))),y=Math.max(0,Math.min(h-1,Math.round(r.y)));
      media.setBounds({x,y,width:Math.max(1,Math.min(w-x,Math.round(r.width))),height:Math.max(1,Math.min(h-y,Math.round(r.height)))});
      media.setBorderRadius(Math.max(0,Math.min(32,Math.round(r.radius))));media.setVisible(!panelOpen);return;
    }
    if(value.type==='panel'&&typeof value.visible==='boolean'){
      panelOpen=value.visible;media.setVisible(!panelOpen);void command({type:'suspend',value:panelOpen});return;
    }
    if(value.type==='download'){
      let id;
      try{
        const u=new URL(remote.getURL());
        if(!/(^|\.)youtube\.com$/.test(u.hostname))return;
        id=u.pathname.match(/^\/shorts\/([A-Za-z0-9_-]{11})/)?.[1]||u.searchParams.get('v');
      }catch{}
      if(!/^[A-Za-z0-9_-]{11}$/.test(id||'')){send({message:'저장할 YouTube 영상을 열어 주세요'});return}
      if(!nativeRequest({type:'download',videoId:id,title:remote.getTitle().replace(/\s*-\s*YouTube$/,'')}))
        send({message:'음악 앱에서 동영상 모드를 열어 주세요'});
      return;
    }
    if(value.type==='cancel-download'){nativeRequest({type:'cancel'});return}
    if(value.type==='open-download'){nativeRequest({type:'open'});return}
    if(value.type==='close'){stop();return;}
    if(value.type==='destination'&&Object.hasOwn(destinations,value.value)){navigate(value.value);return;}
    if(value.type==='auto'){auto=!auto;void command({type:'auto',value:auto});send({auto});return;}
    if(['playPause','next','previous'].includes(value.type))void command({type:value.type});
    if(value.type==='repeat'){repeat=!repeat;void command({type:'repeat',value:repeat});send({repeat});}
    if(value.type==='speed'&&[0.75,1,1.25,1.5,2].includes(value.value))void command({type:'speed',value:value.value});
    if(value.type==='seek'&&Number.isFinite(value.fraction))void command({type:'seek',fraction:Math.max(0,Math.min(1,value.fraction))});
  });
  remote.on('will-navigate',(event,url) => { if (!permitted(url)) event.preventDefault(); });
  remote.setWindowOpenHandler(details => permitted(details.url) ? {action:'allow',overrideBrowserWindowOptions:{parent:window,width:480,height:720,autoHideMenuBar:true,webPreferences:{partition,nodeIntegration:false,contextIsolation:true,sandbox:true}}} : {action:'deny'});
  remote.on('did-start-navigation', event => { if(event.isMainFrame&&!event.isSameDocument){navigationGeneration++;ready=false;send({loading:true,auto});} });
  remote.on('dom-ready',async () => {
    if (!owned(remote.getURL())) { send({message:'사이트 화면에서 로그인해 주세요',auto:false}); return; }
    const configGeneration=navigationGeneration;
    configuring=true;
    try {
      await remote.executeJavaScript('globalThis.webkit={messageHandlers:{quietScroll:{postMessage:s=>{globalThis.__quietVideoState=s}}}};\n'+engine);
      if(configGeneration!==navigationGeneration)return;
      ready=true;
      await command({type:'configure',auto,speed:1,adBlock:true,suspended:panelOpen});
    } catch { send({message:'페이지 준비를 기다리고 있어요',auto}); }
    finally { if(configGeneration===navigationGeneration)configuring=false; }
  });
  window.webContents.on('render-process-gone',(_event,details)=>qaLog('renderer-gone',details));
  await window.loadURL(pathToFileURL(app.isPackaged ? path.join(process.resourcesPath,'ui','index.html') : path.join(__dirname,'index.html')).href);
  window.show();
  controlsReady=true;
  send({destination:initialDestination,loading:true,uiLanguage:process.env.QUIETSCROLL_UI_LANGUAGE||'ko'});
  qaLog('controls-ready',window.webContents.getURL());
  await remote.loadURL('about:blank');
  qaLog('created',remote.isAudioMuted());
  try { remote.debugger.attach('1.3'); await remote.debugger.sendCommand('Page.enable'); await remote.debugger.sendCommand('Page.addScriptToEvaluateOnNewDocument',{source:'globalThis.__quietAdBlockEnabled=true;\n'+adFilter}); }
  catch { send({message:'광고 필터 초기화 확인 필요',auto}); }
  qaLog('filter-ready');
  await remote.loadURL(destinations[initialDestination]).catch(()=>send({message:'연결을 확인해 주세요'}));
  qaLog('remote-ready',remote.getURL());
  timer=setInterval(async()=>{
    if(busy||closing||!ready||configuring||window.isMinimized()||!owned(remote.getURL()))return;
    busy=true;
    const snapshotGeneration=navigationGeneration,snapshotURL=remote.getURL();
    try { const state=await remote.executeJavaScript('JSON.stringify(globalThis.__quietVideoState||{})');const value=JSON.parse(state);if(snapshotGeneration!==navigationGeneration||snapshotURL!==remote.getURL()||!ready||configuring||value.type!=='state')return;auto=!!value.auto;const u=new URL(remote.getURL());const destination=u.hostname.includes('instagram')?'reels':u.pathname.startsWith('/shorts')?'shorts':'youtube';send({...value,auto,destination,loading:false}); } catch {} finally {busy=false;}
  },500);
  window.on('minimize',()=>{void command({type:'suspend',value:true});remote.executeJavaScript("document.querySelectorAll('video,audio').forEach(v=>v.pause())").catch(()=>{});});
  window.on('restore',()=>void command({type:'suspend',value:panelOpen}));

});
app.on('window-all-closed',stop);
process.on('unhandledRejection',error=>console.error('QuietScroll video startup failed',error));
