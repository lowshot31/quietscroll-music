'use strict';
const paths={folder:'M3 6h7l2 3h9v11H3V6Z',mark:'M5 4h9a5 5 0 0 1 5 5v6a5 5 0 0 1-5 5H5V4Zm4 5 5 3-5 3V9Zm8 9 4 3',music:'M9 18V5l11-2v13M9 8l11-2M9 18c0 2-6 4-6 1s6-4 6-1Zm11-2c0 2-6 4-6 1s6-4 6-1Z',youtube:'M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Zm6 4 5 3-5 3V9Z',shorts:'m15 2-9 5a4 4 0 0 0 0 7l2 1-2 1a3 3 0 0 0 3 6l9-5a4 4 0 0 0 0-7l-2-1 2-1a3 3 0 0 0-3-6ZM10 9l5 3-5 3V9Z',reels:'M7 3h10a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4ZM3 9h18M8 3l4 6m3-6 4 6m-9 4 5 3-5 3v-6Z',more:'M5 12h.01M12 12h.01M19 12h.01',play:'m9 5 11 7-11 7V5Z',pause:'M8 5v14M16 5v14',next:'m5 5 11 7-11 7V5ZM19 5v14',previous:'m19 5-11 7 11 7V5ZM5 5v14',auto:'M12 3v13m-5-5 5 5 5-5M5 21h14',sliders:'M4 7h16M4 17h16M8 4v6m8 4v6',close:'m6 6 12 12M18 6 6 18'};
function icon(node,name){node.replaceChildren();const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');const p=document.createElementNS(svg.namespaceURI,'path');p.setAttribute('d',paths[name]);svg.append(p);node.append(svg);}
document.querySelectorAll('[data-icon]').forEach(n=>icon(n,n.dataset.icon));
const $=id=>document.getElementById(id),api=window.quietVideo;
let state={auto:false,loading:true},destination='shorts',scrubbing=false,exportAt=0;
function clock(seconds){seconds=Math.max(0,Math.floor(Number(seconds)||0));return Math.floor(seconds/60)+':'+String(seconds%60).padStart(2,'0');}
function choose(value){destination=value;document.querySelectorAll('[data-destination]').forEach(n=>{if(n.dataset.destination===value)n.setAttribute('aria-current','page');else n.removeAttribute('aria-current')});$('destination-title').textContent={youtube:'YouTube',shorts:'Shorts',reels:'Reels'}[value];render();}
function render(){
 const feed=destination!=='youtube',available=!!state.canAuto;
 const ko=(state.uiLanguage||'ko').startsWith('ko'),e=state.export||{},busy=['resolving','downloading','muxing'].includes(e.phase);
 $('download').disabled=destination==='reels'||!state.active||busy;
 $('download').hidden=busy;$('cancel-download').hidden=!busy;
 $('open-download').hidden=e.phase!=='completed'||!e.path;
 for(const [id,label] of Object.entries(ko?{download:'영상 파일 다운로드','cancel-download':'다운로드 취소','open-download':'저장한 영상 폴더 열기'}:
   {download:'Download video file','cancel-download':'Cancel download','open-download':'Open saved videos folder'}))$(id).setAttribute('aria-label',label);
 const exportVisible=busy||(Date.now()-exportAt<10000&&['completed','failed','cancelled'].includes(e.phase));
 document.querySelector('.status-row').classList.toggle('export-visible',exportVisible);
 document.querySelector('.status-row').style.setProperty('--export-progress',(Math.max(0,Math.min(1,Number(e.progress)||0))*100)+'%');

 $('auto').setAttribute('aria-pressed',String(!!state.auto));$('auto').setAttribute('aria-label',state.auto?'자동 넘김 켜짐':'자동 넘김 꺼짐');$('auto').disabled=!feed||(!available&&!state.auto);
 $('auto-state').textContent=!feed?'쇼츠·릴스 전용':state.auto?(state.autoState==='running'?'작동 중':'켜짐 · 대기'):available?'시작':'영상 준비 중';
 $('status').textContent=state.message||state.status||(state.blocked?'화면을 확인해 주세요':state.loading?'영상을 불러오는 중':state.auto?'영상이 끝나면 자동으로 넘겨요':'내 속도로 시청하세요');
 if(!ko){
   $('status').textContent=state.loading?'Loading video…':state.blocked?'Check the video page':state.auto?'Auto-scroll enabled':'Watch at your own pace';
   $('auto-state').textContent=!feed?'Shorts and Reels':state.auto?'Enabled':available?'Start':'Preparing video';
   $('auto').querySelector('strong').textContent='Auto-scroll';
 }else $('auto').querySelector('strong').textContent='자동 스크롤';
 if(exportVisible){
   const labels=ko?{resolving:'영상 준비 중',downloading:'영상 다운로드',muxing:'MP4 파일 정리 중',completed:'영상 저장 완료',cancelled:'다운로드 취소됨',failed:'영상 저장 실패'}:
     {resolving:'Preparing download',downloading:'Downloading video',muxing:'Saving MP4',completed:'Video saved',cancelled:'Download cancelled',failed:'Video download failed'};
   $('status').textContent=(labels[e.phase]||'')+(busy?' · '+Math.round((Number(e.progress)||0)*100)+'%':'')+(e.phase==='failed'&&ko&&e.message?' · '+e.message:'');
 }
 $('elapsed').textContent=clock(state.currentTime);$('duration').textContent=state.duration>0?clock(state.duration):'--:--';
 if(!scrubbing){$('seek').value=String(Math.round((Number(state.progress)||0)*1000));$('seek').style.setProperty('--progress',Number($('seek').value)/10+'%');}
 $('seek').disabled=!state.canSeek;
 $('play').disabled=!state.active;icon($('play').firstElementChild,state.paused?'play':'pause');
 document.querySelector('[data-action=next]').disabled=!feed||!available||!!state.blocked;
 $('repeat').setAttribute('aria-pressed',String(!!state.repeat));
}
document.addEventListener('click',e=>{
 const theme=e.target.closest('button[data-theme]');if(theme){setTheme(theme.dataset.theme);return;}
 const button=e.target.closest('button');if(!button)return;
 if(button.dataset.destination){state={...state,auto:false,loading:true};choose(button.dataset.destination);api.action({type:'destination',value:button.dataset.destination});return;}
 if(button.dataset.action==='settings'){api.action({type:'panel',visible:true});$('settings').showModal();return;}
 if(button.dataset.action)api.action({type:button.dataset.action});
});
$('dismiss').addEventListener('click',()=>$('settings').close());
$('settings').addEventListener('close',()=>api.action({type:'panel',visible:false}));
$('speed').addEventListener('change',e=>api.action({type:'speed',value:Number(e.target.value)}));
$('seek').addEventListener('input',()=>{scrubbing=true;$('seek').style.setProperty('--progress',Number($('seek').value)/10+'%');$('elapsed').textContent=clock(Number($('seek').value)/1000*state.duration);});
$('seek').addEventListener('change',()=>{api.action({type:'seek',fraction:Number($('seek').value)/1000});scrubbing=false;});
$('seek').addEventListener('pointercancel',()=>{scrubbing=false;render()});
api.onState(value=>{if(value.export)exportAt=Date.now();if(Object.hasOwn(value,'active'))state.message=null;state={...state,...value};if(value.destination&&value.destination!==destination)choose(value.destination);render()});
const systemTheme=matchMedia('(prefers-color-scheme:light)');let theme='dark';
try{theme=localStorage.getItem('quietscroll-video-theme')||'dark'}catch{}
function setTheme(value){theme=['system','dark','light'].includes(value)?value:'system';document.documentElement.dataset.theme=theme==='system'?(systemTheme.matches?'light':'dark'):theme;document.querySelectorAll('[data-theme]').forEach(n=>n.setAttribute('aria-pressed',String(n.dataset.theme===theme)));api.action({type:'theme',value:theme});try{localStorage.setItem('quietscroll-video-theme',theme)}catch{}}
systemTheme.addEventListener('change',()=>setTheme(theme));setTheme(theme);
// The native view follows the content slot, including sidebar and compact layouts.
let lastViewport='';
function reportViewport(){const r=$('viewport').getBoundingClientRect(),rect={x:r.x,y:r.y,width:r.width,height:r.height,radius:innerWidth>850?22:18},key=JSON.stringify(rect);if(key===lastViewport)return;lastViewport=key;api.action({type:'viewport',rect});}
new ResizeObserver(reportViewport).observe($('viewport'));window.addEventListener('resize',reportViewport);reportViewport();render();
