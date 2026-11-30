const { chromium } = require(process.env.PLAYWRIGHT_MODULE || '../video/desktop/node_modules/playwright');
const path = require('node:path');
const fs = require('node:fs');
const assert = require('node:assert/strict');
(async () => {
  const root = path.resolve(__dirname, '..');
  const out = path.join(root,'build','video-smoke');
  fs.mkdirSync(out,{recursive:true});
  const {spawn}=require('node:child_process');
  const pipe='\\\\.\\pipe\\QuietScrollVideo-qa-'+require('node:crypto').randomUUID();
  const child=spawn(path.join(root,'build','video-helper','win-unpacked','QuietScrollVideo.exe'),
    ['--remote-debugging-address=127.0.0.1','--remote-debugging-port=0','--user-data-dir='+path.join(out,'profile')],
    {env:{...process.env,QUIETSCROLL_QA_MUTE:'1',QUIETSCROLL_VIDEO_MANAGED:'1',QUIETSCROLL_VIDEO_PIPE:pipe,QUIETSCROLL_PARENT_PID:String(process.pid),QUIETSCROLL_QA_PROFILE:path.join(out,'profile')},stdio:['pipe','pipe','pipe']});
  let debug='';
  const endpoint=await new Promise((resolve,reject)=>{
    const timeout=setTimeout(()=>reject(Error('No local DevTools endpoint')),20000);
    child.stdout.on('data',data=>console.log(String(data).trim()));
    child.stderr.on('data',data=>{debug+=String(data);console.error(String(data).trim());const found=debug.match(/DevTools listening on (ws:\/\/[^\s]+)/);if(found){clearTimeout(timeout);resolve(found[1]);}});
    child.once('error',reject);
    child.once('exit',code=>{clearTimeout(timeout);reject(Error('Video process exited '+code));});
  });
  await new Promise(r=>setTimeout(r,1500));
  const browser=await chromium.connectOverCDP(endpoint,{timeout:15000});
  try {
    const context=browser.contexts()[0];
    const page=await (async()=>{for(let n=0;n<50;n++){const p=context.pages().find(p=>p.url().startsWith('file:'));if(p)return p;await new Promise(r=>setTimeout(r,100));}throw Error('No video controls page: '+context.pages().map(p=>p.url()).join(',')+' '+debug.slice(-1800));})();
    page.setDefaultTimeout(15000);
    await page.getByRole('button',{name:'자동 넘김 꺼짐'}).waitFor();
    const surfaces=context.pages().map(p=>({url:p.url()}));
    const remote=context.pages().find(p=>p.url().includes('youtube.com'));
    assert(remote,'YouTube video surface was created');
    let nodeAccess;
    for(let attempt=0;attempt<3;attempt++){
      try {nodeAccess=await remote.evaluate(()=>typeof require);break;}
      catch {await remote.waitForLoadState('domcontentloaded');}
    }
    assert.equal(nodeAccess,'undefined');
    await page.getByRole('button',{name:'YouTube',exact:true}).click();
    await page.waitForTimeout(1500);
    await page.getByRole('button',{name:'Shorts',exact:true}).click();
    await page.waitForTimeout(4000);
    await page.screenshot({path:path.join(out,'video-wide.png')});
    const content=context.pages().find(p=>p.url().includes('youtube.com'));
    await content.screenshot({path:path.join(out,'youtube-surface.png')});
    await page.getByRole('button',{name:'재생 또는 일시정지'}).click();
    let progressed=false;
    for(let attempt=0;attempt<15;attempt++){
      try {progressed=await content.evaluate(()=>Array.from(document.querySelectorAll('video')).some(v=>v.currentTime>0.1&&Number.isFinite(v.duration)&&v.duration>0));}
      catch {}
      if(progressed)break;
      await page.waitForTimeout(1000);
    }
    const mediaState=await content.evaluate(()=>({title:document.title,videos:document.querySelectorAll('video').length,state:globalThis.__quietVideoState||null}));
    let autoAdvanced=false;
    if(progressed){
      const initial=mediaState.state?.clipURL;
      await page.getByRole('button',{name:'자동 넘김 꺼짐',exact:true}).click();
      await content.evaluate(()=>{const v=globalThis.QuietScrollSites?.video();if(v&&Number.isFinite(v.duration))v.currentTime=Math.max(0,v.duration-1.5)});
      for(let attempt=0;attempt<12;attempt++){
        await page.waitForTimeout(1000);
        try {autoAdvanced=await content.evaluate(initial=>{const s=globalThis.__quietVideoState;return !!s?.clipURL&&s.clipURL!==initial},initial);}
        catch {}
        if(autoAdvanced)break;
      }
      assert(autoAdvanced,'A playing Short must advance automatically after its end');
    }
    console.log(JSON.stringify({mediaState,livePlaybackProgressed:progressed,autoAdvanced}));

    const session=await context.newCDPSession(page);
    await session.send('Emulation.setDeviceMetricsOverride',{width:430,height:700,deviceScaleFactor:1,mobile:false});
    await page.waitForTimeout(500);
    const overflow=await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth);
    assert.equal(overflow,false,'430px controls must not overflow horizontally');
    await page.screenshot({path:path.join(out,'video-compact.png')});
    fs.writeFileSync(path.join(out,'result.json'),JSON.stringify({passed:true,silent:true,surfaces,mediaState,livePlaybackProgressed:progressed,autoAdvanced,compactOverflow:overflow},null,2));
    await page.getByRole('button',{name:'‹ 음악',exact:true}).click();
  } finally {
    const socket=require('node:net').connect(pipe);
    socket.on('error',()=>{});
    socket.on('connect',()=>socket.end('mute\nclose\n'));
    await Promise.race([new Promise(r=>child.once('exit',r)),new Promise(r=>setTimeout(r,3000))]);
    if(child.exitCode===null)child.kill();
    await browser.close().catch(()=>{});
  }
})().catch(e=>{console.error(e);process.exitCode=1});
