(function(root){
  'use strict';
  const CONNECT='https://lowshot31.github.io/quietscroll-music/connect/';
  const SERVICES={
    youtube:{title:'YouTube',url:'https://music.youtube.com/',domains:['youtube.com','www.youtube.com','m.youtube.com','music.youtube.com'],origins:['https://*.youtube.com/*'],required:['SAPISID','__Secure-3PAPISID','__Secure-1PAPISID'],names:['SID','HSID','SSID','APISID','SAPISID','LOGIN_INFO','SIDCC','__Secure-1PSID','__Secure-3PSID','__Secure-1PAPISID','__Secure-3PAPISID','__Secure-1PSIDTS','__Secure-3PSIDTS','__Secure-1PSIDCC','__Secure-3PSIDCC','YSC','PREF','VISITOR_INFO1_LIVE','CONSENT','SOCS','__Secure-YEC']},
    instagram:{title:'Instagram',url:'https://www.instagram.com/',domains:['instagram.com','www.instagram.com'],origins:['https://*.instagram.com/*'],required:['sessionid'],names:['sessionid','csrftoken','ds_user_id','mid','ig_did','ig_nrcb','rur','datr','wd']}
  };
  const fail=()=>{throw new Error('INVALID_CONNECTION')};
  function bytes64(text){if(typeof text!=='string'||!/^[A-Za-z0-9_-]+$/.test(text))fail();return Uint8Array.from(atob(text.replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));}
  function base64(bytes){return btoa(Array.from(bytes,b=>String.fromCharCode(b)).join('')).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');}
  function service(id){if(!Object.hasOwn(SERVICES,id))fail();return SERVICES[id];}
  function validatePair(pair,now=Math.floor(Date.now()/1000)){
    service(pair.service);
    if(pair.v!==1||bytes64(pair.key).length!==32||bytes64(pair.state).length!==24||!Number.isInteger(pair.expires)||pair.expires<=now||pair.expires>now+300)fail();
    return {v:1,service:pair.service,state:pair.state,key:pair.key,expires:pair.expires};
  }
  function parsePairURL(value,now){const u=new URL(value);if(u.origin+u.pathname!==CONNECT||u.search)fail();const p=new URLSearchParams(u.hash.slice(1));if([...p.keys()].length!==5||new Set(p.keys()).size!==5)fail();return validatePair({v:Number(p.get('v')),service:p.get('service'),state:p.get('state'),key:p.get('key'),expires:Number(p.get('expires'))},now);}
  function validateCookie(cookie,id,now){
    const s=service(id),domain=typeof cookie.domain==='string'?cookie.domain.toLowerCase().replace(/^\./,''):'';
    if(!s.domains.includes(domain)||!s.names.includes(cookie.name)||typeof cookie.value!=='string'||!cookie.value||cookie.value.length>8192||/[^\x21-\x7e]|;/.test(cookie.value)||cookie.path!=='/'||typeof cookie.secure!=='boolean'||typeof cookie.httpOnly!=='boolean'||typeof cookie.hostOnly!=='boolean'||(cookie.name.startsWith('__Secure-')&&!cookie.secure))fail();
    const expiry=cookie.expirationDate??null;
    if(expiry!==null&&(!Number.isFinite(expiry)||expiry<=now))fail();
    return {name:cookie.name,value:cookie.value,domain:cookie.domain.toLowerCase(),path:'/',secure:cookie.secure,httpOnly:cookie.httpOnly,hostOnly:cookie.hostOnly,expirationDate:expiry};
  }
  function validatePayload(payload,pair,now=Math.floor(Date.now()/1000)){
    validatePair(pair,now);
    if(payload.v!==1||payload.service!==pair.service||!Number.isInteger(payload.created)||payload.created>now+15||payload.created< pair.expires-300||!Array.isArray(payload.cookies)||!payload.cookies.length||payload.cookies.length>64)fail();
    const cookies=payload.cookies.map(c=>validateCookie(c,pair.service,now)),keys=cookies.map(c=>c.name+'|'+c.domain+'|'+c.path);
    if(new Set(keys).size!==keys.length||!cookies.some(c=>service(pair.service).required.includes(c.name)))fail();
    if(new TextEncoder().encode(JSON.stringify({v:1,service:pair.service,created:payload.created,cookies})).length>32768)fail();
    return {v:1,service:pair.service,created:payload.created,cookies};
  }
  function collectAllowed(raw,pair,now=Math.floor(Date.now()/1000)){
    const s=service(pair.service),cookies=raw.filter(c=>s.names.includes(c.name)&&s.domains.includes(c.domain.toLowerCase().replace(/^\./,''))&&c.path==='/'&&(c.expirationDate==null||c.expirationDate>now));
    return validatePayload({v:1,service:pair.service,created:now,cookies},pair,now);
  }
  const aad=pair=>new TextEncoder().encode('voryve-browser-login:1:'+pair.state+':'+pair.service);
  async function encrypt(payload,pair,now,iv){
    const clean=validatePayload(payload,pair,now),key=await crypto.subtle.importKey('raw',bytes64(pair.key),'AES-GCM',false,['encrypt']);
    iv=iv||crypto.getRandomValues(new Uint8Array(12));
    const ciphertext=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:aad(pair),tagLength:128},key,new TextEncoder().encode(JSON.stringify(clean))));
    const combined=new Uint8Array(iv.length+ciphertext.length);combined.set(iv);combined.set(ciphertext,iv.length);
    return 'voryve://browser-login?v=1&state='+pair.state+'&payload='+base64(combined);
  }
  const api={CONNECT,SERVICES,service,parsePairURL,validatePair,validatePayload,collectAllowed,encrypt,bytes64,base64,aad};
  root.VoryveBrowserProtocol=api;if(typeof module!=='undefined')module.exports=api;
})(globalThis);
