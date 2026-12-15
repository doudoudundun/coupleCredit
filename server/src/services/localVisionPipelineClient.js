"use strict";
const http=require('node:http'),net=require('node:net');
const {StringDecoder}=require('node:string_decoder');
const protocol=require('./localVisionPipelineProtocol');

async function runLocalVisionPipeline(options){
  const started=Date.now();
  const budget=Math.min(options.totalTimeoutMs??protocol.MAX_TIMEOUT_MS,protocol.MAX_TIMEOUT_MS);
  if(!Number.isFinite(budget)||budget<=0)protocol.fail('VISUAL_DEADLINE_EXCEEDED');
  const deadline=started+budget;
  const url=protocol.endpoint(options.remoteUrl||process.env.LOCAL_VISION_PIPELINE_URL);
  const tokenFile=options.remoteTokenFile??process.env.LOCAL_VISION_PIPELINE_TOKEN_FILE??process.env.FOOD_VISUAL_REMOTE_TOKEN_FILE;
  const token=tokenFile?protocol.readTokenFile(tokenFile):protocol.validateToken(options.remoteToken??process.env.LOCAL_VISION_PIPELINE_TOKEN);
  const image=options.imageBuffer;
  if(!Buffer.isBuffer(image))protocol.fail('VISUAL_BAD_REQUEST');
  const request=protocol.validateRequest({version:2,profile:options.profile,operation:options.operation||'analyze-segment',batchId:options.batchId,
    imageSha256:protocol.hash(image),imageBase64:image.toString('base64'),imageMime:options.imageMime,
    targets:options.targets||null,note:options.note||null,timeoutMs:Math.max(1,Math.floor(deadline-Date.now()))});
  const {image:unused,dimensions,...wire}=request;
  const body=JSON.stringify(wire);if(Buffer.byteLength(body)>protocol.MAX_REQUEST_BYTES)protocol.fail('VISUAL_TOO_LARGE');
  let recognized=null,callbackFailure=false;
  const wrap=segmentation=>({version:2,batchId:request.batchId,imageSha256:request.imageSha256,recognized,segmentation,assets:segmentation.assets});
  try{
    return await new Promise((resolve,reject)=>{
      const agent=new http.Agent({keepAlive:false});
      agent.createConnection=()=>net.createConnection({host:url.hostname.replace(/^\[|\]$/g,''),port:Number(url.port)});
      let req,res,settled=false,timer;
      const finish=(error,result)=>{
        if(settled)return;settled=true;clearTimeout(timer);options.signal?.removeEventListener('abort',abort);
        req?.destroy();res?.destroy();agent.destroy();if(error)reject(error);else resolve(result);
      };
      const abort=()=>finish(new protocol.PipelineError('VISUAL_ABORTED'));
      const check=()=>{if(options.signal?.aborted)throw new protocol.PipelineError('VISUAL_ABORTED');if(Date.now()>=deadline)throw new protocol.PipelineError('VISUAL_DEADLINE_EXCEEDED')};
      if(options.signal?.aborted){abort();return}
      options.signal?.addEventListener('abort',abort,{once:true});
      timer=setTimeout(()=>finish(new protocol.PipelineError('VISUAL_DEADLINE_EXCEEDED')),Math.max(1,deadline-Date.now()));
      req=new http.ClientRequest({protocol:'http:',hostname:url.hostname,port:url.port,path:'/pipeline',method:'POST',agent,
        headers:{authorization:'Bearer '+token,'content-type':'application/json','content-length':Buffer.byteLength(body),connection:'close'}},incoming=>{
        res=incoming;
        if(incoming.statusCode!==200){
          if(incoming.statusCode===401||incoming.statusCode===403||incoming.statusCode>=300&&incoming.statusCode<400){finish(new protocol.PipelineError(incoming.statusCode===401||incoming.statusCode===403?'VISUAL_REMOTE_AUTH':'VISUAL_REMOTE_REDIRECT'));return}
          (async()=>{
            let code='VISUAL_REMOTE_FAILED',size=0;const chunks=[];
            if(/^application\/json(?:;|$)/i.test(incoming.headers['content-type']||'')){
              for await(const chunk of incoming){size+=chunk.length;if(size>4096)break;chunks.push(chunk)}
              if(size<=4096){try{const value=JSON.parse(Buffer.concat(chunks));if(['VISION_TIMEOUT','VISION_NOT_CONFIGURED','VISION_BAD_OUTPUT','VISION_CALL_FAILED'].includes(value?.error?.code))code=value.error.code}catch{}}
            }
            finish(new protocol.PipelineError(code));
          })().catch(()=>finish(new protocol.PipelineError('VISUAL_REMOTE_FAILED')));return;
        }
        if(!/^application\/x-ndjson(?:;|$)/i.test(incoming.headers['content-type']||'')||Number(incoming.headers['content-length']||0)>protocol.MAX_RESPONSE_BYTES){finish(new protocol.PipelineError('VISUAL_BAD_OUTPUT'));return}
        (async()=>{
          let buffer='',bytes=0,final=null;const decoder=new StringDecoder('utf8');
          const frame=async line=>{
            check();if(!line||final)protocol.fail();let parsed;try{parsed=JSON.parse(line)}catch{protocol.fail()}
            if(parsed.type==='recognized'){
              if(recognized||Buffer.byteLength(line)>128*1024)protocol.fail();recognized=protocol.checkpoint(parsed,request);
              if(options.onRecognized){try{await options.onRecognized(recognized)}catch(error){callbackFailure=true;throw error}}
            }else if(parsed.type==='complete'){
              if(!recognized)protocol.fail();final=protocol.complete(parsed,request,recognized,check);
            }else protocol.fail();
          };
          for await(const chunk of incoming){
            check();bytes+=chunk.length;if(bytes>protocol.MAX_RESPONSE_BYTES)protocol.fail();buffer+=decoder.write(chunk);
            let at;while((at=buffer.indexOf('\n'))>=0){const line=buffer.slice(0,at);buffer=buffer.slice(at+1);await frame(line)}
          }
          buffer+=decoder.end();if(buffer.length)protocol.fail();if(!final)protocol.fail('VISUAL_REMOTE_FAILED');check();finish(null,wrap(final));
        })().catch(error=>finish(error));
      });
      req.once('error',()=>finish(new protocol.PipelineError('VISUAL_REMOTE_FAILED')));
      try{check();req.end(body)}catch(error){finish(error)}
    });
  }catch(error){
    if(callbackFailure||!recognized||options.signal?.aborted)throw error;
    return wrap(protocol.unavailable(recognized,error.code||'VISUAL_REMOTE_FAILED'));
  }
}
module.exports={runLocalVisionPipeline};
