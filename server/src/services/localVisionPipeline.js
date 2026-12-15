"use strict";
const fs=require('node:fs'),path=require('node:path');
const protocol=require('./localVisionPipelineProtocol');
const recognizer=require('./localFoodRecognizer');
const {segmentImage}=require('./foodVisualSegmentation');

function createQueue(){
  let active=0;const waiting=[];
  const schedule=()=>{if(active||!waiting.length)return;const job=waiting.shift();job.signal.removeEventListener('abort',job.abort);if(job.signal.aborted){job.reject(job.signal.reason);schedule();return}active=1;Promise.resolve().then(job.work).then(job.resolve,job.reject).finally(()=>{active=0;schedule()})};
  return {run(work,signal){return new Promise((resolve,reject)=>{if(signal.aborted){reject(signal.reason);return}if(waiting.length>=2){reject(new protocol.PipelineError('VISUAL_QUEUE_FULL'));return}const job={work,signal,resolve,reject};job.abort=()=>{const i=waiting.indexOf(job);if(i>=0){waiting.splice(i,1);reject(signal.reason)}};signal.addEventListener('abort',job.abort,{once:true});waiting.push(job);schedule()})},get state(){return {active,queued:waiting.length}}};
}
function safeCode(error){return /^[A-Z][A-Z0-9_]{0,47}$/.test(error?.code||'')?error.code:'VISUAL_WORKER_FAILED'}
function body(request,signal){return new Promise((resolve,reject)=>{
  const chunks=[];let bytes=0;const clean=()=>{request.off('data',data);request.off('end',end);request.off('error',broken);signal.removeEventListener('abort',abort)};
  const finish=(e,v)=>{clean();if(e){request.pause();reject(e)}else resolve(v)};
  const data=c=>{bytes+=c.length;if(bytes>protocol.MAX_REQUEST_BYTES)finish(new protocol.PipelineError('VISUAL_TOO_LARGE'));else chunks.push(c)};
  const end=()=>{try{finish(null,JSON.parse(Buffer.concat(chunks,bytes)))}catch{finish(new protocol.PipelineError('VISUAL_BAD_REQUEST'))}};
  const broken=()=>finish(new protocol.PipelineError('VISUAL_ABORTED'));const abort=()=>finish(signal.reason);
  if(signal.aborted){abort();return}request.on('data',data);request.once('end',end);request.once('error',broken);signal.addEventListener('abort',abort,{once:true});
})}
function immutableFrame(job,type,fields){return {version:2,type,batchId:job.batchId,imageSha256:job.imageSha256,...fields}}

async function recognizeAsset(job,{callModel=recognizer.callVisionModel}={}){
  const target=job.targets[0];let box=target.box;
  if(!box){
    const raw=await callModel({imageBase64:job.imageBase64,imageMime:job.imageMime,text:'定位照片中的主要物品。只定位一个主体，不识别食物营养。',systemPrompt:'只定位照片中主要物品，严格输出JSON {"items":[{"box":[x0,y0,x1,y1]}]}。坐标为0到1000整数，紧贴物品完整主体。不要把投影/背景当主体；无法确定则box=null。',rawItems:true,timeoutMs:Math.max(1,Math.min(60000,job.deadline-Date.now()-10000)),signal:job.signal});
    box=raw.length===1?recognizer.normalizeBox(raw[0]?.box):null;
  }
  return {source:'asset',items:[{itemId:target.itemId,name:target.label,confidence:box?1:0,box:box||null}]};
}
async function localPipeline(job,{localOptions={},recognizeFood=recognizer.analyzeMealImage,recognizeAsset:asset=recognizeAsset,segment=segmentImage,emit}={}){
  let recognized,positioned;
  const check=()=>{if(job.signal.aborted)throw job.signal.reason;if(Date.now()>=job.deadline)throw new protocol.PipelineError('VISUAL_DEADLINE_EXCEEDED')};
  const checkpoint=async raw=>{check();const frame=immutableFrame(job,'recognized',{recognized:raw});recognized=protocol.checkpoint(frame,job);await emit(frame)};
  if(job.operation==='segment'){
    positioned={source:job.profile==='food'?'image':'asset',items:job.targets.map(t=>({itemId:t.itemId,name:t.label,confidence:1,box:t.box,...(job.profile==='food'?{grams:100,count:null,unit:null,kcalPer100g:null,protein:null,fat:null,carb:null}:{})}))};await checkpoint(positioned);
  }else if(job.profile==='food'){
    try{positioned=await recognizeFood({imageBase64:job.imageBase64,imageMime:job.imageMime,note:job.note,deadlineAt:job.deadline,signal:job.signal,onRecognized:checkpoint})}
    catch(error){if(!recognized)throw error;positioned={...recognized,locationRetryFailed:true,locationRetryReason:safeCode(error)}}
  }else{positioned=await asset(job);await checkpoint(positioned)}
  check();let raw;
  try{
    const budget=Math.max(1,Math.min(10000,job.deadline-Date.now()));
    raw=await segment({...localOptions,remoteUrl:null,remoteToken:null,remoteTokenFile:null,workerProfile:job.profile,imagePath:job.imagePath,outputDir:job.outputDir,batchId:job.batchId,
      items:positioned.items.map(v=>({itemId:v.itemId,name:v.name,kcal:null,box:v.box||null})),timeoutMs:budget,totalTimeoutMs:budget,signal:job.signal,annotatedPath:null,keepLocalPaths:false});
    check();
    if(!raw||raw.ok!==true||!Array.isArray(raw.items)||raw.items.length!==recognized.items.length)protocol.fail();
    const items=[],assets=[];
    for(const value of raw.items){
      const expected=positioned.items.find(v=>v.itemId===value.itemId);
      if(!expected||value.name!==expected.name||value.kcal!==null)protocol.fail();
      const item={itemId:value.itemId,status:value.status,...(value.reason?{reason:value.reason}:{})};
      if(value.status==='ready'){
        if(JSON.stringify(value.visual?.box)!==JSON.stringify(expected.box))protocol.fail();
        const {cutoutUrl,...visual}=value.visual;
        if(cutoutUrl!==`/uploads/mealv_${job.batchId}_${value.itemId}.png`)protocol.fail();item.visual=visual;
        const name=`mealv_${job.batchId}_${value.itemId}.png`;let handle;
        try{handle=await fs.promises.open(path.join(job.outputDir,name),fs.constants.O_RDONLY|(fs.constants.O_NOFOLLOW||0));const stat=await handle.stat();if(!stat.isFile()||stat.size>protocol.MAX_RESPONSE_BYTES)protocol.fail();const bytes=await handle.readFile();assets.push({itemId:value.itemId,pngBase64:bytes.toString('base64'),sha256:protocol.hash(bytes)})}finally{await handle?.close()}
      }items.push(item);
    }
    const segmentation={status:raw.visual.status,reason:raw.visual.reason||null,model:raw.visual.model||null,encodeMs:raw.visual.encodeMs,elapsedMs:raw.visual.elapsedMs,items};
    const frame=immutableFrame(job,'complete',{segmentation,assets});protocol.complete(frame,job,recognized,check);return frame;
  }catch(error){
    if(job.signal.aborted)throw error;
    const unavailable=protocol.unavailable(recognized,safeCode(error)),{assets,...segmentation}=unavailable;
    return immutableFrame(job,'complete',{segmentation,assets});
  }
}

function createPipelineHandler({token,workDir,localOptions={},onAudit,execute=localPipeline}={}){
  protocol.validateToken(token);
  const workStat=fs.lstatSync(workDir);
  if(!workStat.isDirectory()||workStat.isSymbolicLink()||(workStat.mode&0o777)!==0o700||workStat.uid!==process.getuid())protocol.fail('VISUAL_REMOTE_CONFIG');
  const queue=createQueue(),controllers=new Set(),tasks=new Set();let stopping=false;
  const auditPath=path.join(workDir,'pipeline-audit.jsonl');
  if(fs.existsSync(auditPath)){const s=fs.lstatSync(auditPath);if(!s.isFile()||s.isSymbolicLink()||(s.mode&0o777)!==0o600||s.uid!==process.getuid())protocol.fail('VISUAL_REMOTE_CONFIG')}
  const handle=async(request,response)=>{
    if(!protocol.authorized(request.headers.authorization,token)){response.writeHead(401,{'content-type':'application/json',connection:'close'});response.end('{"ok":false}');response.once('finish',()=>request.destroy());return}
    if(request.method!=='POST'||request.url!=='/pipeline'){response.writeHead(404);response.end();return}
    if(stopping||controllers.size>=3){response.writeHead(503);response.end();return}
    const started=Date.now(),controller=new AbortController();controllers.add(controller);
    const abort=()=>{if(!response.writableEnded)controller.abort(new protocol.PipelineError('VISUAL_ABORTED'))};request.once('aborted',abort);response.once('close',abort);
    let timer=setTimeout(()=>controller.abort(new protocol.PipelineError('VISUAL_DEADLINE_EXCEEDED')),protocol.MAX_TIMEOUT_MS),job,directory,code=null,readyCount=0,recognizedSent=false,responseBytes=0;
    const emit=async frame=>{
      if(controller.signal.aborted)throw controller.signal.reason;
      const text=JSON.stringify(frame)+'\n';responseBytes+=Buffer.byteLength(text);if(responseBytes>protocol.MAX_RESPONSE_BYTES)protocol.fail('VISUAL_TOO_LARGE');
      if(!response.headersSent)response.writeHead(200,{'content-type':'application/x-ndjson','cache-control':'no-store',connection:'close'});
      await new Promise((resolve,reject)=>{response.write(text,error=>error?reject(error):resolve())});if(frame.type==='recognized')recognizedSent=true;
    };
    try{
      if(!/^application\/json(?:;|$)/i.test(request.headers['content-type']||''))protocol.fail('VISUAL_BAD_REQUEST');
      if(request.headers['content-length']&&(!/^[0-9]+$/.test(request.headers['content-length'])||Number(request.headers['content-length'])>protocol.MAX_REQUEST_BYTES))protocol.fail('VISUAL_TOO_LARGE');
      job=protocol.validateRequest(await body(request,controller.signal));job.deadline=started+job.timeoutMs;job.signal=controller.signal;
      clearTimeout(timer);timer=setTimeout(()=>controller.abort(new protocol.PipelineError('VISUAL_DEADLINE_EXCEEDED')),Math.max(1,job.deadline-Date.now()));
      await queue.run(async()=>{
        try{
          if(controller.signal.aborted)throw controller.signal.reason;
          directory=await fs.promises.mkdtemp(path.join(workDir,'pipeline-'));job.imagePath=path.join(directory,job.imageMime==='image/png'?'input.png':'input.jpg');job.outputDir=path.join(directory,'output');
          await fs.promises.mkdir(job.outputDir,{mode:0o700});await fs.promises.writeFile(job.imagePath,job.image,{flag:'wx',mode:0o600,signal:controller.signal});
          const final=await execute(job,{localOptions,emit});readyCount=final.segmentation.items.filter(v=>v.status==='ready').length;await emit(final);
          if(final.segmentation.status==='unavailable')code=final.segmentation.reason||'VISUAL_BAD_OUTPUT';
        }finally{if(directory)await fs.promises.rm(directory,{recursive:true,force:true})}
      },controller.signal);
      response.end();
    }catch(error){code=safeCode(controller.signal.aborted?controller.signal.reason:error);if(!response.headersSent){response.writeHead(502,{'content-type':'application/json',connection:'close'});response.end(JSON.stringify({ok:false,error:{code}}))}else response.destroy()}
    finally{
      clearTimeout(timer);controllers.delete(controller);request.off('aborted',abort);response.off('close',abort);
      const event={version:2,profile:job?.profile||null,batchId:job?.batchId||null,imageSha256:job?.imageSha256||null,recognized:recognizedSent,outcome:code==='VISUAL_ABORTED'?'aborted':code?'error':'success',errorCode:code,readyCount,receivedAt:new Date(started).toISOString(),completedAt:new Date().toISOString(),elapsedMs:Date.now()-started};
      const file=await fs.promises.open(auditPath,fs.constants.O_WRONLY|fs.constants.O_APPEND|fs.constants.O_CREAT|(fs.constants.O_NOFOLLOW||0),0o600);try{await file.writeFile(JSON.stringify(event)+'\n')}finally{await file.close()}onAudit?.(event);
    }
  };
  return {handle(request,response){const task=handle(request,response);tasks.add(task);task.finally(()=>tasks.delete(task)).catch(()=>{});return task},async stop(){stopping=true;for(const c of controllers)c.abort(new protocol.PipelineError('VISUAL_ABORTED'));await Promise.allSettled([...tasks])},get state(){return queue.state}};
}
module.exports={createQueue,localPipeline,createPipelineHandler,recognizeAsset};
