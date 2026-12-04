'use strict';
const api=globalThis.browser||chrome,P=VoryveBrowserProtocol,status=document.getElementById('status'),button=document.getElementById('connect');
let pair,tab;
(async()=>{
  try{
    pair=P.validatePair((await api.storage.local.get('voryvePair')).voryvePair);
    [tab]=await api.tabs.query({active:true,currentWindow:true});
    const url=new URL(tab.url);
    if(tab.incognito||url.protocol!=='https:'||!P.service(pair.service).domains.includes(url.hostname)||
       (VORYVE_PLATFORM==='firefox-android'&&!/Android/.test(navigator.userAgent)))throw Error();
    document.getElementById('title').textContent=P.service(pair.service).title+' 연결';
    status.textContent='브라우저에서 로그인한 계정을 이 기기의 Voryve에 연결해요.';button.disabled=false;
  }catch{status.textContent='Voryve 앱에서 연결을 시작한 뒤 로그인해 주세요. iPhone은 Safari, Android는 Firefox용 확장 기능이 필요해요.';await api.storage.local.remove('voryvePair');}
})();
button.addEventListener('click',async()=>{
  button.disabled=true;
  try{
    P.validatePair(pair);
    // Keep the permission prompt attached to the user's direct gesture.
    if(!await api.permissions.request({origins:P.service(pair.service).origins}))throw Error();
    const href=await VoryveBrowserTransport.prepare(api,pair,tab,VORYVE_PLATFORM);
    const back=document.getElementById('return');back.href=href;back.hidden=false;button.hidden=true;
    await api.storage.local.remove('voryvePair');
    status.textContent='연결 정보를 준비했어요. 아래 버튼으로 Voryve에 돌아가세요.';
  }catch{status.textContent='로그인·사이트 접근 권한을 확인해 주세요. Safari에서는 Voryve 앱이 시작한 요청만 연결할 수 있어요. 만료됐다면 앱에서 다시 시작해 주세요.';button.disabled=false;}
});
