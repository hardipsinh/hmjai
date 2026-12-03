import fs from 'node:fs/promises';
import { performance } from 'node:perf_hooks';
import { createApiSession } from './api-session.mjs';
const session=await createApiSession();
const started=performance.now();
const response=await session.request('/api/v1/ask',{method:'POST',headers:{'Content-Type':'application/json',Accept:'text/event-stream'},body:JSON.stringify({text:"Explain the difference between 'may' and 'must' in one short paragraph.",mode:'OFFLINE'})});
let buffer='',firstTokenMs=null,result=null,eventCount=0;
const decoder=new TextDecoder();
function processEvent(block){let name='message';const data=[];for(const line of block.split('\n')){if(line.startsWith('event:'))name=line.slice(6).trim();if(line.startsWith('data:'))data.push(line.slice(5).trimStart())}if(!data.length)return;const payload=JSON.parse(data.join('\n'));if(name==='error')throw Error(JSON.stringify(payload));if(name==='token'){eventCount++;if(firstTokenMs===null)firstTokenMs=Math.round(performance.now()-started)}if(name==='result')result=payload}
for await(const chunk of response.body){buffer+=decoder.decode(chunk,{stream:true}).replaceAll('\r','');let boundary;while((boundary=buffer.indexOf('\n\n'))>=0){processEvent(buffer.slice(0,boundary));buffer=buffer.slice(boundary+2)}}
buffer+=decoder.decode();if(buffer.trim())processEvent(buffer);
if(!result||firstTokenMs===null)throw Error('Stream did not complete with tokens and a final result');
const measured={measuredAt:new Date().toISOString(),firstTokenMs,totalMs:Math.round(performance.now()-started),tokenEvents:eventCount,result};
await fs.mkdir(new URL('../.local/',import.meta.url),{recursive:true});
await fs.writeFile(new URL('../.local/stream-benchmark.json',import.meta.url),JSON.stringify(measured,null,2));
console.log(JSON.stringify({firstTokenMs,totalMs:measured.totalMs,tokenEvents:eventCount,cacheHit:result.metadata.cacheHit,internetUsed:result.metadata.internetUsed,output:result.output},null,2));
