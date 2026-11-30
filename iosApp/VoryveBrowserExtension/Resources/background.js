'use strict';
if(!globalThis.VoryveBrowserProtocol&&typeof importScripts==='function')importScripts('protocol.js');
const api=globalThis.browser||chrome,protocol=globalThis.VoryveBrowserProtocol;
api.runtime.onMessage.addListener((message,sender)=>{
  if(message?.type!=='voryve-pair')return;
  return (async()=>{
    try{
      const url=new URL(sender.url);
      if(url.origin+url.pathname!==protocol.CONNECT||sender.id!==api.runtime.id)throw Error();
      const pair=protocol.validatePair(message.pair);
      await api.storage.local.set({voryvePair:pair});
      return {paired:true,url:protocol.service(pair.service).url};
    }catch{return {paired:false};}
  })();
});
