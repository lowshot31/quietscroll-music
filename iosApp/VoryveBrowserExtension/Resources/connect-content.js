(async()=>{
  'use strict';
  try{
    const pair=VoryveBrowserProtocol.parsePairURL(location.href);
    // Clear the capability from browser history before loading another origin.
    history.replaceState(null,'',location.pathname);
    const api=globalThis.browser||chrome;
    const response=await api.runtime.sendMessage({type:'voryve-pair',pair});
    if(response?.paired&&response.url===VoryveBrowserProtocol.service(pair.service).url)location.replace(response.url);
  }catch{history.replaceState(null,'',location.pathname);}
})();
