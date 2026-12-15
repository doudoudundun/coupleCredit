"use strict";
const crypto=require('node:crypto');
const legacy=require('./foodVisualRemoteProtocol');
const recognitionValidation=require('./foodRecognitionValidation');
const VERSION=2,MAX_IMAGE_BYTES=5*1024*1024,MAX_REQUEST_BYTES=Math.ceil(MAX_IMAGE_BYTES/3)*4+128*1024,MAX_RESPONSE_BYTES=24*1024*1024,MAX_TIMEOUT_MS=100000;
const ID=/^[a-f0-9]{16}$/,SHA=/^[a-f0-9]{64}$/,CODE=/^[A-Z][A-Z0-9_]{0,47}$/;
class PipelineError extends Error{constructor(code){super('本地视觉处理未完成');this.code=code;}}
const fail=(code='VISUAL_BAD_OUTPUT')=>{throw new PipelineError(code)};
const hash=b=>crypto.createHash('sha256').update(b).digest('hex');
const record=v=>v&&typeof v==='object'&&!Array.isArray(v);
function keys(v,allowed,code){if(!record(v)||Object.keys(v).some(k=>!allowed.includes(k)))fail(code)}
const number=(v,min=0,max=20000)=>typeof v==='number'&&Number.isFinite(v)&&v>=min&&v<=max;
function box(v){return Array.isArray(v)&&v.length===4&&v.every(x=>number(x,0,1))&&v[2]-v[0]>=.008&&v[3]-v[1]>=.008&&(v[2]-v[0])*(v[3]-v[1])>=.00015}
const label=v=>typeof v==='string'&&v.trim().length>0&&v.length<=120&&!/[\x00-\x1f\x7f]/.test(v);
function point(v){keys(v,['x','y']);if(!number(v.x,0,1)||!number(v.y,0,1))fail();return {...v}}
function freeze(v){if(v&&typeof v==='object'){for(const x of Object.values(v))freeze(x);Object.freeze(v)}return v}
function endpoint(value){const m=typeof value==='string'&&/^http:\/\/(?:127\.0\.0\.1|\[::1\]):([0-9]{1,5})\/pipeline$/.exec(value);if(!m||+m[1]<1||+m[1]>65535)fail('VISUAL_REMOTE_CONFIG');return new URL(value)}
function imageInfo(bytes,mime,profile){
  if(!Buffer.isBuffer(bytes)||!bytes.length||bytes.length>MAX_IMAGE_BYTES)fail('VISUAL_TOO_LARGE');
  let width,height;
  if(mime==='image/png'&&bytes.length>=33&&bytes.subarray(0,8).equals(Buffer.from([137,80,78,71,13,10,26,10]))&&bytes.toString('ascii',12,16)==='IHDR'){
    width=bytes.readUInt32BE(16);height=bytes.readUInt32BE(20);
  }else if(mime==='image/jpeg'&&bytes[0]===255&&bytes[1]===216){
    let p=2;
    while(p+4<=bytes.length){if(bytes[p++]!==255)break;while(bytes[p]===255)p++;if(p+3>bytes.length)fail('VISUAL_BAD_REQUEST');const marker=bytes[p++];if(marker===217||marker===218)break;if(marker===1||(marker>=208&&marker<=215))continue;const length=bytes.readUInt16BE(p);if(length<2||p+length>bytes.length)break;if([192,193,194,195,197,198,199,201,202,203,205,206,207].includes(marker)&&length>=8){height=bytes.readUInt16BE(p+3);width=bytes.readUInt16BE(p+5);break}p+=length;}
  }
  const max=profile==='asset'?2048:1024;
  if(!Number.isInteger(width)||!Number.isInteger(height)||width<16||height<16||width>max||height>max)fail('VISUAL_BAD_REQUEST');
  return {width,height};
}
function targets(value,profile){
  if(value==null&&profile==='food')return null;
  if(!Array.isArray(value)||!value.length||value.length>(profile==='asset'?1:12))fail('VISUAL_BAD_REQUEST');
  const ids=new Set();return value.map(v=>{keys(v,['itemId','label','box'],'VISUAL_BAD_REQUEST');if(!ID.test(v.itemId)||ids.has(v.itemId)||!label(v.label)||(v.box!=null&&!box(v.box)))fail('VISUAL_BAD_REQUEST');ids.add(v.itemId);return {itemId:v.itemId,label:v.label,box:v.box||null}});
}
function validateRequest(value){
  keys(value,['version','profile','operation','batchId','imageSha256','imageBase64','imageMime','targets','note','timeoutMs'],'VISUAL_BAD_REQUEST');
  if(value.version!==VERSION||!['food','asset'].includes(value.profile)||!['analyze-segment','segment'].includes(value.operation)||!ID.test(value.batchId)||!SHA.test(value.imageSha256)||!Number.isInteger(value.timeoutMs)||value.timeoutMs<1||value.timeoutMs>MAX_TIMEOUT_MS||(value.note!=null&&(typeof value.note!=='string'||value.note.length>2000)))fail('VISUAL_BAD_REQUEST');
  if(typeof value.imageBase64!=='string'||value.imageBase64.length>Math.ceil(MAX_IMAGE_BYTES/3)*4)fail('VISUAL_TOO_LARGE');
  const image=Buffer.from(value.imageBase64,'base64');if(image.toString('base64')!==value.imageBase64||hash(image)!==value.imageSha256)fail('VISUAL_BAD_REQUEST');
  const dimensions=imageInfo(image,value.imageMime,value.profile),cleanTargets=targets(value.targets,value.profile);
  if(value.operation==='segment'&&(!cleanTargets||cleanTargets.some(t=>!t.box)))fail('VISUAL_BAD_REQUEST');
  return {...value,targets:cleanTargets,image,dimensions};
}
function header(frame,request,type){keys(frame,type==='recognized'?['version','type','batchId','imageSha256','recognized']:['version','type','batchId','imageSha256','segmentation','assets']);if(frame.version!==VERSION||frame.type!==type||frame.batchId!==request.batchId||frame.imageSha256!==request.imageSha256)fail()}
function checkpoint(frame,request){
  header(frame,request,'recognized');keys(frame.recognized,['items','source','recognitionMeta']);
  if(frame.recognized.source!==(request.profile==='food'?'image':'asset'))fail();
  const raw=frame.recognized.items;if(!Array.isArray(raw)||raw.length>(request.profile==='asset'?1:12))fail();
  const ids=new Set();const items=raw.map(item=>{
    keys(item,request.profile==='food'?['itemId','name','grams','count','unit','confidence','kcalPer100g','protein','fat','carb','box','components','componentCoverage','portion']:['itemId','name','confidence','box']);
    if(!ID.test(item.itemId)||ids.has(item.itemId)||!label(item.name)||(item.box!=null&&!box(item.box))||!number(item.confidence,0,1))fail();ids.add(item.itemId);
    if(request.targets){const target=request.targets.find(t=>t.itemId===item.itemId);if(!target||target.label!==item.name)fail()}
    if(request.profile==='food'){
      if(!number(item.grams,0,5000)||(item.count!=null&&!number(item.count,0,50))||(item.unit!=null&&(typeof item.unit!=='string'||item.unit.length>10)))fail();
      for(const key of ['kcalPer100g','protein','fat','carb'])if(item[key]!=null&&!number(item[key],0,key==='kcalPer100g'?1000:100))fail();
      recognitionValidation.validateRecognitionExtensions(item,fail);
    }
    return JSON.parse(JSON.stringify(item));
  });
  if(request.targets&&items.length!==request.targets.length)fail();
  if(frame.recognized.recognitionMeta!=null){
    if(request.profile!=='food')fail();
    recognitionValidation.validateRecognitionMeta(frame.recognized.recognitionMeta,fail);
    const correction=frame.recognized.recognitionMeta.correction;
    if(correction?.itemId!=null){
      const target=items.find(item=>item.itemId===correction.itemId);
      if(!target||(correction.after!=null&&correction.after!==target.name))fail();
    }
  }
  return freeze({items,source:request.profile==='food'?'image':'asset',...(frame.recognized.recognitionMeta?{recognitionMeta:JSON.parse(JSON.stringify(frame.recognized.recognitionMeta))}:{})});
}
function geometry(raw,profile){
  keys(raw,['version','status','source','box','anchor','contours','imageWidth','imageHeight','maskAreaRatio']);
  if(raw.version!==1||raw.status!=='ready'||raw.source!=='efficientsam_ti'||!box(raw.box)||!Number.isInteger(raw.imageWidth)||!Number.isInteger(raw.imageHeight)||raw.imageWidth<16||raw.imageHeight<16||raw.imageWidth>(profile==='asset'?2048:1024)||raw.imageHeight>(profile==='asset'?2048:1024)||!number(raw.maskAreaRatio,0,1)||raw.maskAreaRatio===0)fail();
  point(raw.anchor);if(!Array.isArray(raw.contours)||!raw.contours.length||raw.contours.length>6)fail();
  for(const polygon of raw.contours){if(!Array.isArray(polygon)||polygon.length<3||polygon.length>80)fail();polygon.forEach(point)}
  return JSON.parse(JSON.stringify(raw));
}
function unavailable(recognized,reason='VISUAL_REMOTE_FAILED'){
  if(!CODE.test(reason))reason='VISUAL_REMOTE_FAILED';
  return {status:'unavailable',reason,items:recognized.items.map(i=>({itemId:i.itemId,status:'unavailable',reason})),assets:[]};
}
function complete(frame,request,recognized,check=()=>{}){
  header(frame,request,'complete');keys(frame.segmentation,['status','reason','items','model','encodeMs','elapsedMs']);
  const raw=frame.segmentation;if(!Array.isArray(raw.items)||raw.items.length!==recognized.items.length||!Array.isArray(frame.assets)||frame.assets.length>recognized.items.length||(raw.reason!=null&&!CODE.test(raw.reason)))fail();
  const ids=new Set(),ready=new Map();const items=raw.items.map(v=>{
    keys(v,['itemId','status','reason','visual']);if(!recognized.items.some(i=>i.itemId===v.itemId)||ids.has(v.itemId)||!['ready','rejected','unavailable'].includes(v.status)||(v.reason!=null&&!CODE.test(v.reason)))fail();ids.add(v.itemId);
    const item={itemId:v.itemId,status:v.status,...(v.reason?{reason:v.reason}:{})};
    if(v.status==='ready'){
      item.visual=geometry(v.visual,request.profile);
      if(item.visual.imageWidth!==request.dimensions.width||item.visual.imageHeight!==request.dimensions.height)fail();
      const target=request.targets?.find(t=>t.itemId===v.itemId);if(request.operation==='segment'&&JSON.stringify(target.box)!==JSON.stringify(item.visual.box))fail();ready.set(v.itemId,item);
    }else if(v.visual!=null)fail();return item;
  });
  const status=ready.size===items.length&&items.length?'ready':ready.size?'partial':'unavailable';if(raw.status!==status||frame.assets.length!==ready.size)fail();
  const seen=new Set(),hashes=new Set();let total=0;const assets=frame.assets.map(v=>{
    check();keys(v,['itemId','pngBase64','sha256']);if(!ready.has(v.itemId)||seen.has(v.itemId)||!SHA.test(v.sha256)||hashes.has(v.sha256)||typeof v.pngBase64!=='string'||v.pngBase64.length>MAX_RESPONSE_BYTES)fail();
    const bytes=Buffer.from(v.pngBase64,'base64');total+=bytes.length;if(total>MAX_RESPONSE_BYTES||bytes.toString('base64')!==v.pngBase64||hash(bytes)!==v.sha256)fail();
    const info=legacy.pngInfo(bytes,check,request.profile==='asset'?2048:1024),visual=ready.get(v.itemId).visual;
    if(info.width!==visual.imageWidth||info.height!==visual.imageHeight||info.alphaAt(visual.anchor.x,visual.anchor.y)<=127)fail();
    seen.add(v.itemId);hashes.add(v.sha256);return {itemId:v.itemId,bytes,sha256:v.sha256};
  });
  for(const key of ['encodeMs','elapsedMs'])if(raw[key]!=null&&!number(raw[key],0,3600000))fail();
  if(raw.model!=null&&raw.model!=='efficientsam_ti')fail();
  return {status,reason:raw.reason||null,items,assets,model:raw.model||null,encodeMs:raw.encodeMs||0,elapsedMs:raw.elapsedMs||0};
}
module.exports={VERSION,MAX_IMAGE_BYTES,MAX_REQUEST_BYTES,MAX_RESPONSE_BYTES,MAX_TIMEOUT_MS,PipelineError,fail,hash,box,endpoint,imageInfo,targets,validateRequest,checkpoint,complete,geometry,unavailable,freeze,readTokenFile:legacy.readTokenFile,validateToken:legacy.validateToken,authorized:legacy.authorized};
