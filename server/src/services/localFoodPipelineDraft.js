"use strict";
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const {normalizeVisual}=require('./foodVisualContract');
const protocol=require('./localVisionPipelineProtocol');
async function applyPipelineFoodVisual({draft,pipeline,imageUrl,uploadsDir,deadlineAt=Date.now()+5000}){
  const failure=reason=>{for(const item of draft.items){item.visual={version:1,status:'unavailable',reason,box:item.box||null};delete item.box}return {status:'unavailable',reason,elapsedMs:0}};
  if(!imageUrl)return failure('IMAGE_NOT_PERSISTED');
  const created=[],temporary=[],visuals=new Map(),results=new Map(pipeline.segmentation.items.map(v=>[v.itemId,v]));
  const check=()=>{if(Date.now()>=deadlineAt)protocol.fail('VISUAL_DEADLINE_EXCEEDED')};
  try{
    check();if(!/^[a-f0-9]{16}$/.test(pipeline.batchId))protocol.fail();
    const assets=pipeline.assets||pipeline.segmentation.assets;
    for(const item of draft.items){
      const result=results.get(item.itemId);
      if(result?.status==='ready'){
        const asset=assets.find(a=>a.itemId===item.itemId);if(!asset||!Buffer.isBuffer(asset.bytes)||protocol.hash(asset.bytes)!==asset.sha256)protocol.fail();
        const name=`mealv_${pipeline.batchId}_${item.itemId}.png`;
        const visual=normalizeVisual(item.itemId,{...result.visual,cutoutUrl:'/uploads/'+name});
        if(!visual||visual.status!=='ready')protocol.fail();visuals.set(item.itemId,{visual,asset,name});
      }
    }
    if(visuals.size!==assets.length)protocol.fail();
    await fs.promises.mkdir(uploadsDir,{recursive:true});
    for(const {asset,name} of visuals.values()){
      check();const final=path.join(uploadsDir,name),temp=path.join(uploadsDir,'.'+name+'.'+crypto.randomBytes(12).toString('hex')+'.part');temporary.push(temp);
      await fs.promises.writeFile(temp,asset.bytes,{flag:'wx',mode:0o600});await fs.promises.chmod(temp,0o644);check();await fs.promises.link(temp,final);created.push(final);await fs.promises.unlink(temp);
    }
    check();
  }catch(error){await Promise.allSettled(created.map(p=>fs.promises.unlink(p)));return failure(error.code?.startsWith('VISUAL_')?error.code:'VISUAL_WRITE_FAILED')}
  finally{await Promise.allSettled(temporary.map(p=>fs.promises.unlink(p)))}
  for(const item of draft.items){const result=results.get(item.itemId);item.visual=visuals.get(item.itemId)?.visual||{version:1,status:result?.status==='rejected'?'rejected':'unavailable',reason:result?.reason||pipeline.segmentation.reason||'NO_USABLE_LOCATION',box:item.box||null};delete item.box}
  const ready=visuals.size;
  return {status:ready===draft.items.length&&ready?'ready':ready?'partial':'unavailable',reason:pipeline.segmentation.reason||null,model:pipeline.segmentation.model||null,encodeMs:pipeline.segmentation.encodeMs||0,elapsedMs:pipeline.segmentation.elapsedMs||0};
}
module.exports={applyPipelineFoodVisual};
