'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
require('../browser-extension/shared/protocol.js');
const P=globalThis.VoryveBrowserProtocol;
(async()=>{
 const now=1700000000,pair={v:1,service:'youtube',state:P.base64(Uint8Array.from({length:24},(_,i)=>i+32)),key:P.base64(Uint8Array.from({length:32},(_,i)=>i)),expires:now+300};
 const cookie={name:'SAPISID',value:'synthetic-test-only-not-an-account',domain:'.youtube.com',path:'/',secure:true,httpOnly:false,hostOnly:false,expirationDate:null};
 const payload={v:1,service:'youtube',created:now,cookies:[cookie]};
 const uri=P.CONNECT+'#v=1&service=youtube&state='+pair.state+'&key='+pair.key+'&expires='+pair.expires;
 assert.deepEqual(P.parsePairURL(uri,now),pair);
 for(const bad of [uri.replace('lowshot31.github.io','evil.example'),uri.replace('/connect/','/connect/other/'),uri+'&key=duplicate',uri.replace('service=youtube','service=__proto__')])assert.throws(()=>P.parsePairURL(bad,now));
 assert.throws(()=>P.validatePair(pair,now+300));
 for(const changed of [{domain:'youtube.com.evil.example'},{domain:'.google.com'},{value:'injected;SID=another'},{value:'bad\r\nCookie:x'},{name:'unknown'},{path:'/other'},{expirationDate:now-1}])assert.throws(()=>P.validatePayload({...payload,cookies:[{...cookie,...changed}]},pair,now));
 assert.throws(()=>P.validatePayload({...payload,service:'instagram'},pair,now));
 assert.throws(()=>P.validatePayload({...payload,cookies:[cookie,cookie]},pair,now));
 const callback=await P.encrypt(payload,pair,now,Uint8Array.from({length:12},(_,i)=>i+64));
 assert(!callback.includes(cookie.value)&&!callback.includes(pair.key),'Callback contains no plaintext cookie or key');
 const parsed=new URL(callback),combined=P.bytes64(parsed.searchParams.get('payload')),key=await crypto.subtle.importKey('raw',P.bytes64(pair.key),'AES-GCM',false,['decrypt']);
 const decrypted=await crypto.subtle.decrypt({name:'AES-GCM',iv:combined.slice(0,12),additionalData:P.aad(pair)},key,combined.slice(12));
 assert.deepEqual(JSON.parse(new TextDecoder().decode(decrypted)),payload);
 combined[20]^=1;await assert.rejects(()=>crypto.subtle.decrypt({name:'AES-GCM',iv:combined.slice(0,12),additionalData:P.aad(pair)},key,combined.slice(12)));
 
 const badPayloads=[
   {...payload,cookies:[{...cookie,domain:'.google.com'}]},
   {...payload,cookies:[{...cookie,value:'bad\r\nCookie: x'}]},
   {...payload,cookies:[cookie,cookie]},
   {...payload,service:'instagram'},
   {...payload,created:now+60},
   {...payload,cookies:[{...cookie,name:'unknown'}]},
   {...payload,cookies:[{...cookie,expirationDate:now-1}]}
 ];
 const badCallbacks=[];
 const encryptKey=await crypto.subtle.importKey('raw',P.bytes64(pair.key),'AES-GCM',false,['encrypt']);
 for(let index=0;index<badPayloads.length;index++){
   // Encrypt invalid data directly to prove native validation AFTER successful GCM decryption.
   const iv=Uint8Array.from({length:12},(_,i)=>100+i+index),body=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:P.aad(pair)},encryptKey,new TextEncoder().encode(JSON.stringify(badPayloads[index]))));
   const data=new Uint8Array(12+body.length);data.set(iv);data.set(body,12);
   badCallbacks.push('voryve://browser-login?v=1&state='+pair.state+'&payload='+P.base64(data));
 }
 const fixture={now,pair,callback,payload,badCallbacks};
 const fixturePath=path.join(__dirname,'../browser-extension/test/fixture.json');
 if(process.argv.includes('--write-fixture')){fs.mkdirSync(path.dirname(fixturePath),{recursive:true});fs.writeFileSync(fixturePath,JSON.stringify(fixture,null,2)+'\n')}
 else assert.equal(JSON.parse(fs.readFileSync(fixturePath)).callback,callback,'JS encryption must match the shared native fixture');
 console.log('Browser login protocol passed: origin, expiry, scoped cookies, injection rejection, authenticated encryption and tamper rejection. Synthetic cookies only.');
})().catch(error=>{console.error(error.message);process.exitCode=1});
