import fs from 'node:fs/promises';
import { createApiSession } from './api-session.mjs';
// Set HMJAI_ADMIN_USERNAME and HMJAI_ADMIN_PASSWORD explicitly. HMJAI_BASE_URL
// optionally selects another loopback HTTP port; no credentials are embedded.
const session=await createApiSession({requireAdmin:true});
const config=await (await session.request('/api/v1/admin/config')).json();
if(config.runtime.state!=='READY'||config.runtime.runtimeMode!=='EMBEDDED')throw Error('Activate EMBEDDED before running this check');
const response=await session.request('/api/v1/ask',{method:'POST',headers:{'Content-Type':'application/json',Accept:'text/event-stream'},body:JSON.stringify({text:'Write a detailed 300-word explanation of how rain forms.',mode:'OFFLINE'})});
let buffer='',meta=null,error=null,cancelled=false,finalResult=false;
const decoder=new TextDecoder();
async function event(block){
  let name='';const lines=[];
  for(const line of block.split('\n')){if(line.startsWith('event:'))name=line.slice(6).trim();if(line.startsWith('data:'))lines.push(line.slice(5).trimStart())}
  if(!lines.length)return;const value=JSON.parse(lines.join('\n'));
  if(name==='meta')meta=value;
  if(name==='token'&&!cancelled){cancelled=true;await session.request(`/api/v1/requests/${meta.requestId}`,{method:'DELETE'})}
  if(name==='error')error=value;
  if(name==='result')finalResult=true;
}
for await(const bytes of response.body){buffer+=decoder.decode(bytes,{stream:true}).replaceAll('\r','');let split;while((split=buffer.indexOf('\n\n'))>=0){await event(buffer.slice(0,split));buffer=buffer.slice(split+2)}}
if(!cancelled||error?.code!=='CANCELLED'||finalResult)throw Error(`Cancellation did not produce the expected failure: ${JSON.stringify(error)}`);
const absent=await session.request(`/api/v1/conversations/${meta.conversationId}/messages`,{expectedStatuses:[404]});
if(absent.status!==404)throw Error('Cancelled first turn unexpectedly persisted history');
async function ask(input){const res=await session.request('/api/v1/ask',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(input)});return res.json()}
const request={text:'Reply with exactly this text, preserving all characters: café 世界 😀',mode:'OFFLINE'};
const unicode=await ask(request);
for(const text of ['café','世界','😀'])if(!unicode.output.includes(text))throw Error(`Unicode output missing ${text}`);
if(unicode.output.includes('\ufffd'))throw Error('UTF-8 replacement character appeared');
const repeat=await ask(request);
if(!repeat.metadata.cacheHit||repeat.metadata.runtimeMode!=='EMBEDDED'||repeat.metadata.internetUsed)throw Error('Embedded exact cache verification failed');
const evidence={checkedAt:new Date().toISOString(),cancellation:{error,historyStatus:absent.status},unicode,repeat};
await fs.mkdir(new URL('../.local/',import.meta.url),{recursive:true});
await fs.writeFile(new URL('../.local/embedded-smoke.json',import.meta.url),JSON.stringify(evidence,null,2));
console.log(JSON.stringify({cancelled:error.code,cancelledHistoryStatus:absent.status,unicode:unicode.output,repeatCacheHit:repeat.metadata.cacheHit},null,2));
