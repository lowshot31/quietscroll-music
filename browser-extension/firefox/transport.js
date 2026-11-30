(function(root){
  'use strict';
  const P=root.VoryveBrowserProtocol;
  async function requestFor(pair){
    P.validatePair(pair);
    const digest=new Uint8Array(await crypto.subtle.digest('SHA-256',P.bytes64(pair.key)));
    return {state:pair.state,service:pair.service,expires:pair.expires,keyDigest:Array.from(digest,b=>b.toString(16).padStart(2,'0')).join('')};
  }
  function androidReturn(callback){
    const u=new URL(callback);
    if(u.protocol!=='voryve:'||u.hostname!=='browser-login'||u.pathname||u.hash||u.searchParams.get('v')!=='1'||
       !/^[A-Za-z0-9_-]{32}$/.test(u.searchParams.get('state')||'')||
       !/^[A-Za-z0-9_-]{40,64000}$/.test(u.searchParams.get('payload')||'')||
       [...u.searchParams.keys()].length!==3)throw Error('INVALID_CONNECTION');
    // Firefox strips the component while resolving app links; package remains bound.
    return 'intent://browser-login'+u.search+'#Intent;scheme=voryve;package=com.personal.quietscroll;end';
  }
  async function prepare(api,pair,tab,platform){
    P.validatePair(pair);
    const url=new URL(tab.url);
    if(tab.incognito||url.protocol!=='https:'||!P.service(pair.service).domains.includes(url.hostname))throw Error('INVALID_CONNECTION');
    if(platform!=='safari'&&platform!=='firefox-android')throw Error('UNSUPPORTED_BROWSER');
    const request=await requestFor(pair);
    if(platform==='safari'){
      const proof=await api.runtime.sendNativeMessage('com.personal.quietscroll',{action:'verify',request});
      if(proof?.ok!==true)throw Error('NO_HOST_REQUEST'); // Before ANY cookie read.
    }
    const stores=await api.cookies.getAllCookieStores(),store=stores.find(s=>s.tabIds?.includes(tab.id));
    const cookies=[];
    for(const domain of P.service(pair.service).domains)cookies.push(...await api.cookies.getAll({domain,...(store?{storeId:store.id}:{})}));
    const unique=[...new Map(cookies.map(c=>[c.name+'|'+c.domain+'|'+c.path,c])).values()];
    const callback=await P.encrypt(P.collectAllowed(unique,pair),pair);
    if(platform==='firefox-android')return androidReturn(callback);
    const result=await api.runtime.sendNativeMessage('com.personal.quietscroll',{action:'deliver',request,payload:new URL(callback).searchParams.get('payload')});
    if(result?.ok!==true)throw Error('DELIVERY_FAILED');
    // No session material in this link, even if another installed app claims the scheme.
    return 'voryve://browser-login?v=1&state='+pair.state;
  }
  root.VoryveBrowserTransport={requestFor,androidReturn,prepare};
})(globalThis);
