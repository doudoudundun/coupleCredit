"use strict";
// Explicit fixtures and real sleeping child/socket cancellation; no model inference here.
const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),os=require('node:os'),path=require('node:path'),http=require('node:http'),zlib=require('node:zlib');
const {spawn}=require('node:child_process');
const protocol=require('../src/services/localVisionPipelineProtocol');
const legacy=require('../src/services/foodVisualRemoteProtocol');
const {runLocalVisionPipeline}=require('../src/services/localVisionPipelineClient');
const {createQueue,createPipelineHandler,localPipeline}=require('../src/services/localVisionPipeline');
const {createSegmenter}=require('../src/services/foodVisualSegmentation');
const {applyPipelineFoodVisual}=require('../src/services/localFoodPipelineDraft');
const {callVisionModel}=require('../src/services/localFoodRecognizer');
const TOKEN='pipeline_fixture_'+ 'a'.repeat(40),ID='0123456789abcdef',BATCH='0011223344556677';
const ROOT=fs.mkdtempSync(path.join(os.tmpdir(),'local-pipeline-tests-'));test.after(()=>fs.rmSync(ROOT,{recursive:true,force:true}));
const clone=v=>JSON.parse(JSON.stringify(v)),delay=ms=>new Promise(r=>setTimeout(r,ms));
async function until(predicate){const end=Date.now()+2000;while(Date.now()<end){if(predicate())return;await delay(5)}assert.fail('Fixture did not reach expected state')}
function directory(){const p=fs.mkdtempSync(path.join(ROOT,'case-'));fs.chmodSync(p,0o700);return p}
function chunk(type,bytes){const b=Buffer.concat([Buffer.from(type),bytes]),r=Buffer.alloc(bytes.length+12);r.writeUInt32BE(bytes.length);b.copy(r,4);r.writeUInt32BE(legacy.crc32(b),r.length-4);return r}
function png(width=16,height=16){const h=Buffer.alloc(13);h.writeUInt32BE(width);h.writeUInt32BE(height,4);h[8]=8;h[9]=6;const raw=Buffer.alloc((width*4+1)*height);for(let y=4;y<height-4;y++)for(let x=4;x<width-4;x++){const i=y*(width*4+1)+1+x*4;raw[i]=100;raw[i+1]=90;raw[i+2]=20;raw[i+3]=x===4?128:255}return Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('IHDR',h),chunk('IDAT',zlib.deflateSync(raw)),chunk('IEND',Buffer.alloc(0))])}
function request(profile='food',width=16){const image=png(width,width);return {version:2,profile,operation:'analyze-segment',batchId:BATCH,imageSha256:protocol.hash(image),imageBase64:image.toString('base64'),imageMime:'image/png',targets:profile==='asset'?[{itemId:ID,label:'物品',box:null}]:null,note:null,timeoutMs:2000}}
function items(profile='food'){return [{itemId:ID,name:profile==='food'?'鸡蛋':'物品',box:[.2,.2,.8,.8],confidence:.9,...(profile==='food'?{grams:100,count:1,unit:'个',kcalPer100g:150,protein:null,fat:null,carb:null}:{})}]}
function checkpoint(job){return {version:2,type:'recognized',batchId:job.batchId,imageSha256:job.imageSha256,recognized:{source:job.profile==='food'?'image':'asset',items:items(job.profile)}}}
function final(job,width=16){const bytes=png(width,width);return {version:2,type:'complete',batchId:job.batchId,imageSha256:job.imageSha256,segmentation:{status:'ready',reason:null,model:'efficientsam_ti',encodeMs:1,elapsedMs:2,items:[{itemId:ID,status:'ready',visual:{version:1,status:'ready',source:'efficientsam_ti',box:[.2,.2,.8,.8],anchor:{x:.5,y:.5},contours:[[{x:.3,y:.3},{x:.7,y:.3},{x:.7,y:.7},{x:.3,y:.7}]],imageWidth:width,imageHeight:width,maskAreaRatio:.25}}]},assets:[{itemId:ID,pngBase64:bytes.toString('base64'),sha256:protocol.hash(bytes)}]}}
async function server(t,handler){const s=http.createServer(handler);await new Promise(r=>s.listen(0,'127.0.0.1',r));t.after(async()=>{s.closeAllConnections?.();await new Promise(r=>s.close(r))});return {server:s,url:'http://127.0.0.1:'+s.address().port+'/pipeline'}}
async function read(req){const chunks=[];for await(const c of req)chunks.push(c);return JSON.parse(Buffer.concat(chunks))}
function options(url,job=request(),extra={}){return {profile:job.profile,operation:job.operation,imageBuffer:Buffer.from(job.imageBase64,'base64'),imageMime:job.imageMime,batchId:job.batchId,targets:job.targets,remoteUrl:url,remoteToken:TOKEN,totalTimeoutMs:job.timeoutMs,...extra}}
function stream(res,job,done=final(job)){res.writeHead(200,{'content-type':'application/x-ndjson'});res.write(JSON.stringify(checkpoint(job))+'\n');res.end(JSON.stringify(done)+'\n')}

test('one POST carries one image and immutable checkpoint precedes validated PNGs',async t=>{
  let calls=0;const {url}=await server(t,async(req,res)=>{calls++;const j=await read(req);assert.equal(j.imageSha256,protocol.hash(Buffer.from(j.imageBase64,'base64')));stream(res,j)});
  let observed=false;const r=await runLocalVisionPipeline(options(url,request(),{onRecognized:v=>{observed=true;assert.ok(Object.isFrozen(v.items[0]));assert.throws(()=>v.items[0].name='changed')}}));
  assert.equal(calls,1);assert.ok(observed);assert.equal(r.assets.length,1);assert.equal(r.recognized.items[0].name,'鸡蛋');assert.equal(r.segmentation.items[0].visual.cutoutUrl,undefined);
});
test('asset source and derived PNG may reach 2048 while food stays at 1024',()=>{
  const j=protocol.validateRequest(request('asset',1100));assert.equal(j.dimensions.width,1100);
  const rec=protocol.checkpoint(checkpoint(j),j);assert.equal(protocol.complete(final(j,1100),j,rec).assets.length,1);
  assert.throws(()=>protocol.validateRequest(request('food',1100)));assert.throws(()=>protocol.validateRequest(request('asset',2050)));
});
for(const [name,mutate] of [
  ['source SHA',j=>j.imageSha256='0'.repeat(64)],['MIME mismatch',j=>j.imageMime='image/jpeg'],['oversized deadline',j=>j.timeoutMs=100001],['missing asset target',j=>{j.profile='asset';j.targets=null}],['multiple asset targets',j=>{j.profile='asset';j.targets=[{itemId:ID,label:'a'},{itemId:'abcdef0123456789',label:'b'}]}],['segment without box',j=>{j.profile='asset';j.operation='segment';j.targets=[{itemId:ID,label:'a'}]}],['path smuggling',j=>j.outputDir='/tmp/escape']]){
  test('request rejects '+name,()=>{const j=request();mutate(j);assert.throws(()=>protocol.validateRequest(j))});
}
for(const [name,mutate] of [
  ['PNG SHA',f=>f.assets[0].sha256='0'.repeat(64)],['cross item ID',f=>f.assets[0].itemId='abcdef0123456789'],['cross batch',f=>f.batchId='abcdef0123456789'],['hidden URL',f=>f.segmentation.items[0].visual.cutoutUrl='/uploads/evil.png'],['invalid geometry',f=>f.segmentation.items[0].visual.anchor.x=2],['corrupt PNG CRC',f=>{const b=Buffer.from(f.assets[0].pngBase64,'base64');b[b.length-1]^=1;f.assets[0].pngBase64=b.toString('base64');f.assets[0].sha256=protocol.hash(b)}]]){
  test('invalid '+name+' discards assets but retains successful recognition',async t=>{const {url}=await server(t,async(req,res)=>{const j=await read(req),f=final(j);mutate(f);stream(res,j,f)});const r=await runLocalVisionPipeline(options(url));assert.equal(r.recognized.items[0].name,'鸡蛋');assert.equal(r.assets.length,0);assert.equal(r.segmentation.reason,'VISUAL_BAD_OUTPUT')});
}
test('transport closes after checkpoint preserves ordinary recognition',async t=>{const {url}=await server(t,async(req,res)=>{const j=await read(req);res.writeHead(200,{'content-type':'application/x-ndjson'});res.write(JSON.stringify(checkpoint(j))+'\n');setTimeout(()=>res.destroy(),20)});const r=await runLocalVisionPipeline(options(url));assert.equal(r.recognized.items.length,1);assert.equal(r.assets.length,0)});
test('total client deadline after checkpoint returns an unavailable visual draft',async t=>{const {url}=await server(t,async(req,res)=>{const j=await read(req);res.writeHead(200,{'content-type':'application/x-ndjson'});res.write(JSON.stringify(checkpoint(j))+'\n')});const r=await runLocalVisionPipeline(options(url,request(),{totalTimeoutMs:50}));assert.equal(r.segmentation.reason,'VISUAL_DEADLINE_EXCEEDED');assert.equal(r.recognized.items.length,1)});
test('explicit caller cancellation closes network and remains cancellation after checkpoint',async t=>{let closed=false;const c=new AbortController();const {url}=await server(t,async(req,res)=>{const j=await read(req);res.once('close',()=>closed=true);res.writeHead(200,{'content-type':'application/x-ndjson'});res.write(JSON.stringify(checkpoint(j))+'\n')});await assert.rejects(runLocalVisionPipeline(options(url,request(),{signal:c.signal,onRecognized:()=>c.abort()})),e=>e.code==='VISUAL_ABORTED');await until(()=>closed)});
test('bad auth or redirect does not emit recognized data or expose response content',async t=>{const {url}=await server(t,(_req,res)=>{res.writeHead(401);res.end('private response')});await assert.rejects(runLocalVisionPipeline(options(url)),e=>e.code==='VISUAL_REMOTE_AUTH'&&!e.message.includes('private'))});
test('external endpoint and local path injection are refused',async()=>{await assert.rejects(runLocalVisionPipeline(options('https://example.com/pipeline')),e=>e.code==='VISUAL_REMOTE_CONFIG')});
for(const code of ['VISION_TIMEOUT','VISION_NOT_CONFIGURED','UNTRUSTED_INTERNAL_CODE']){
  test('pre-recognition error preserves only public whitelist code '+code,async t=>{const {url}=await server(t,(_req,res)=>{res.writeHead(502,{'content-type':'application/json'});res.end(JSON.stringify({error:{code,message:'private upstream response'}}))});await assert.rejects(runLocalVisionPipeline(options(url)),e=>e.code===(code==='UNTRUSTED_INTERNAL_CODE'?'VISUAL_REMOTE_FAILED':code)&&!e.message.includes('private'))});
}
test('queue holds active slot until work close, queued abort never starts, fourth is rejected',async()=>{
  const q=createQueue(),a=new AbortController(),b=new AbortController(),c=new AbortController();let release,starts=0;
  const first=q.run(()=>new Promise(r=>{starts++;release=r}),a.signal);await until(()=>release);
  const second=q.run(async()=>{starts++},b.signal);const third=q.run(async()=>{starts++},c.signal);
  await assert.rejects(q.run(async()=>{},new AbortController().signal),e=>e.code==='VISUAL_QUEUE_FULL');b.abort(new protocol.PipelineError('VISUAL_ABORTED'));await assert.rejects(second);
  assert.equal(q.state.active,1);assert.equal(starts,1);release();await first;await third;await until(()=>q.state.active===0);assert.equal(starts,2);
});
test('Mac handler authenticates before processing body',async t=>{const work=directory();let calls=0;const handler=createPipelineHandler({token:TOKEN,workDir:work,execute:async()=>{calls++}});t.after(()=>handler.stop());const {url}=await server(t,(req,res)=>handler.handle(req,res));const r=await fetch(url,{method:'POST',headers:{authorization:'Bearer wrong'},body:'large invalid body'});assert.equal(r.status,401);assert.equal(calls,0);assert.deepEqual(fs.readdirSync(work),[])});
test('real child group closes before Mac temp cleanup and next queue work',async t=>{
  const work=directory(),model=path.join(work,'model');fs.writeFileSync(model,'fixture');let childPid;
  const segment=createSegmenter({spawnWorker:()=>{const child=spawn(process.execPath,['-e','setInterval(()=>{},1000)'],{detached:true,stdio:['pipe','pipe','pipe']});childPid=child.pid;return child}});
  const recognizeFood=async({onRecognized})=>{const r={source:'image',items:items()};await onRecognized(r);return r};
  const handler=createPipelineHandler({token:TOKEN,workDir:work,execute:(job,opts)=>localPipeline(job,{...opts,recognizeFood,segment,localOptions:{pythonPath:process.execPath,encoderPath:model,decoderPath:model}})});t.after(()=>handler.stop());
  const {url}=await server(t,(req,res)=>handler.handle(req,res));const c=new AbortController();const pending=runLocalVisionPipeline(options(url,request(),{signal:c.signal}));await until(()=>childPid);c.abort();await assert.rejects(pending,e=>e.code==='VISUAL_ABORTED');await until(()=>handler.state.active===0);
  assert.throws(()=>process.kill(childPid,0),e=>e.code==='ESRCH');assert.equal(fs.readdirSync(work).filter(n=>n.startsWith('pipeline-')&&fs.statSync(path.join(work,n)).isDirectory()).length,0);
});
test('local VLM external abort closes actual upstream socket without stopping service',async t=>{
  let closed=false,seen=false;const {url}=await server(t,async(req,res)=>{await read(req);seen=true;res.once('close',()=>closed=true)});const previous=process.env.LOCAL_VISION_MODEL_BASE_URL;process.env.LOCAL_VISION_MODEL_BASE_URL=url.replace('/pipeline','/v1');t.after(()=>{if(previous===undefined)delete process.env.LOCAL_VISION_MODEL_BASE_URL;else process.env.LOCAL_VISION_MODEL_BASE_URL=previous});
  const c=new AbortController(),pending=callVisionModel({text:'fixture',signal:c.signal,timeoutMs:2000});await until(()=>seen);c.abort();await assert.rejects(pending);await until(()=>closed);
});
test('VPS food installer attaches by stable ID, preserves nutrition, and never overwrites a collision',async()=>{
  const j=protocol.validateRequest(request()),rec=protocol.checkpoint(checkpoint(j),j),seg=protocol.complete(final(j),j,rec),dir=directory();
  const pipeline={batchId:BATCH,recognized:rec,segmentation:seg,assets:seg.assets};const make=()=>({items:[{itemId:ID,name:'鸡蛋',grams:51,kcal:73,protein:6,box:[.2,.2,.8,.8]}]});
  const draft=make();assert.equal((await applyPipelineFoodVisual({draft,pipeline,imageUrl:'/uploads/original.jpg',uploadsDir:dir})).status,'ready');assert.equal(draft.items[0].kcal,73);assert.equal(draft.items[0].visual.cutoutUrl,`/uploads/mealv_${BATCH}_${ID}.png`);
  const existing=fs.readFileSync(path.join(dir,`mealv_${BATCH}_${ID}.png`));const again=make();assert.equal((await applyPipelineFoodVisual({draft:again,pipeline,imageUrl:'/uploads/original.jpg',uploadsDir:dir})).reason,'VISUAL_WRITE_FAILED');assert.deepEqual(fs.readFileSync(path.join(dir,`mealv_${BATCH}_${ID}.png`)),existing);assert.equal(fs.readdirSync(dir).length,1);assert.equal(again.items[0].kcal,73);
});
test('actual VPS HTTP disconnect aborts its pipeline socket before DB or media writes',async t=>{
  let upstreamSeen=false,upstreamClosed=false,dbCalls=0;
  const {url}=await server(t,async(req,res)=>{await read(req);upstreamSeen=true;res.once('close',()=>upstreamClosed=true)});
  const token=path.join(directory(),'rpc.token');fs.writeFileSync(token,TOKEN,{mode:0o600});
  const envKeys=['LOCAL_VISION_PIPELINE_URL','LOCAL_VISION_PIPELINE_TOKEN_FILE'];const old=Object.fromEntries(envKeys.map(k=>[k,process.env[k]]));process.env.LOCAL_VISION_PIPELINE_URL=url;process.env.LOCAL_VISION_PIPELINE_TOKEN_FILE=token;
  t.after(()=>{for(const k of envKeys){if(old[k]===undefined)delete process.env[k];else process.env[k]=old[k]}});
  const express=require('express'),{createCalorieRouter}=require('../src/routes/calorie');const app=express();app.use(express.json({limit:'8mb'}));app.use((req,res,next)=>{req.userId=918273645;next()});app.use('/api/calorie',createCalorieRouter({pool:{execute:async()=>{dbCalls++;throw Error('DB must not be reached')}}}));
  const api=await server(t,app),body=JSON.stringify({imageBase64:png().toString('base64')});
  const request=http.request(api.url.replace('/pipeline','/api/calorie/analyze'),{method:'POST',headers:{'content-type':'application/json','content-length':Buffer.byteLength(body)}});request.on('error',()=>{});request.end(body);
  await until(()=>upstreamSeen);request.destroy();await until(()=>upstreamClosed);assert.equal(dbCalls,0);
});
