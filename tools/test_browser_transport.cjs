'use strict';
const assert=require('node:assert/strict');
require('../browser-extension/shared/protocol.js');require('../browser-extension/shared/transport.js');
const P=VoryveBrowserProtocol,T=VoryveBrowserTransport;
(async()=>{
 const pair={v:1,service:'youtube',state:P.base64(crypto.getRandomValues(new Uint8Array(24))),key:P.base64(crypto.getRandomValues(new Uint8Array(32))),expires:Math.floor(Date.now()/1000)+300};
 const tab={id:10,url:'https://music.youtube.com/',incognito:false};
 let reads=0,messages=[];
 const cookie={name:'SAPISID',value:'synthetic-only',domain:'.youtube.com',path:'/',secure:true,httpOnly:false,hostOnly:false};
 const api={runtime:{sendNativeMessage:async(_,m)=>{messages.push(m);return {ok:false}}},
   cookies:{getAllCookieStores:async()=>{reads++;return [{id:'0',tabIds:[10]}]},getAll:async()=>{reads++;return [cookie]}}};
 await assert.rejects(()=>T.prepare(api,pair,tab,'safari'));
 assert.equal(reads,0,'Forged pairing must fail host proof before any cookie read');
 assert.equal(messages[0].action,'verify');
 let expected=await T.requestFor(pair);
 api.runtime.sendNativeMessage=async(_,m)=>{messages.push(m);assert.deepEqual(m.request,expected);return {ok:true}};
 const safari=await T.prepare(api,pair,tab,'safari');
 assert.equal(safari,'voryve://browser-login?v=1&state='+pair.state);
 assert(!safari.includes('payload')&&!safari.includes(pair.key));
 assert.equal(messages.at(-1).action,'deliver');
 assert(!JSON.stringify(messages).includes(pair.key)&&!JSON.stringify(messages).includes(cookie.value));
 const android=await T.prepare(api,pair,tab,'firefox-android');
 assert(android.startsWith('intent://browser-login?'));
 assert(android.endsWith('#Intent;scheme=voryve;package=com.personal.quietscroll;end'));
 assert(!android.includes(cookie.value)&&!android.includes(pair.key));
 for(const changed of [{...tab,incognito:true},{...tab,url:'https://music.youtube.com.evil.example/'}])await assert.rejects(()=>T.prepare(api,pair,changed,'safari'));
 await assert.rejects(()=>T.prepare(api,pair,tab,'chrome'));
 console.log('Receiver binding passed: forged Safari request blocked before cookie access, native-only delivery, package-pinned Android return, wrong-site and unsupported-browser rejection. Synthetic sessions only.');
})().catch(error=>{console.error(error);process.exitCode=1});
