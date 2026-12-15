"use strict";
// Real isolated candidate Express routes; JSON-only fixture database and remove-bg reference probe.
const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),os=require('node:os'),http=require('node:http');
const {createRequire}=require('node:module');
const ROOT=path.resolve(__dirname,'../..'),SOURCE=process.env.ASSET_ROUTE_CANDIDATE||path.join(ROOT,'server/src/routes/assets.js');
const STAGE=fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(),'asset-original-route-'))),SERVER=path.join(STAGE,'server'),CALLS=path.join(STAGE,'remove-bg-references.jsonl');
fs.mkdirSync(path.join(SERVER,'src/routes'),{recursive:true});fs.copyFileSync(SOURCE,path.join(SERVER,'src/routes/assets.js'));
for(const name of ['src/errors.js','src/cache.js','src/utils/queryHelpers.js']){const p=path.join(SERVER,name);fs.mkdirSync(path.dirname(p),{recursive:true});fs.copyFileSync(path.join(ROOT,'output/food-nosh-redesign-20261029/remote-visual-support',name),p)}
fs.mkdirSync(path.join(SERVER,'src/services'));fs.mkdirSync(path.join(SERVER,'uploads'));
fs.writeFileSync(path.join(SERVER,'src/services/assetVisualSegmentation.js'),'const fs=require("node:fs");exports.segmentAssetImage=async({imagePath})=>{if(!fs.existsSync(imagePath))throw Error("Fixture original missing");fs.appendFileSync('+JSON.stringify(CALLS)+',JSON.stringify({imagePath})+"\\n");return {imageUrl:"/uploads/assetv_fixture.png"}};\n');
fs.writeFileSync(path.join(SERVER,'package.json'),'{"private":true,"type":"commonjs"}\n');fs.symlinkSync(path.join(ROOT,'server/node_modules'),path.join(SERVER,'node_modules'),'dir');
const req=createRequire(path.join(SERVER,'package.json')),express=req('express'),{createAssetsRouter}=req('./src/routes/assets');
test.after(()=>fs.rmSync(STAGE,{recursive:true,force:true}));
const USER=918273645,ASSET=987654321;
async function fixture(t){
  const row={assetId:ASSET,userId:USER,relationshipId:null,name:'fixture asset',category:'其他',imageUrl:'/uploads/old-cutout.png',originalImageUrl:'/uploads/old-original.png',purchaseDate:null,purchasePrice:null,currentValue:null,status:'holding',note:null,createdAt:'2026-10-29 00:00:00',updatedAt:'2026-10-29 00:00:00'};
  const queries=[];const pool={async execute(sql,values=[]){queries.push({sql:sql.replace(/\s+/g,' ').trim(),values:[...values]});
    if(/FROM couple_relationships\b/.test(sql)){assert.equal(values.length,2);return [[],[]]}
    if(/^\s*UPDATE assets SET/.test(sql)){
      assert.match(sql,/WHERE asset_id = \? AND user_id = \? AND relationship_id IS NULL/);
      const fields=[...sql.split(' WHERE ')[0].matchAll(/(\w+) = \?/g)].map(v=>v[1]);assert.equal(values.length,fields.length+2);
      const [id,user]=values.slice(-2);if(id!==ASSET||user!==USER)return [{affectedRows:0},[]];
      const mapping={image_url:'imageUrl',original_image_url:'originalImageUrl',name:'name',category:'category',note:'note'};
      fields.forEach((name,i)=>{assert.ok(mapping[name],name);row[mapping[name]]=values[i]});return [{affectedRows:1},[]];
    }
    if(/FROM assets\b/.test(sql)){assert.deepEqual(values,[ASSET,USER]);return [[{...row}],[]]}
    throw Error('Rejected non-fixture SQL: '+sql);
  }};
  const app=express();app.use(express.json());app.use((request,response,next)=>{request.userId=Number(request.get('x-fixture-user')||USER);next()});app.use('/api/assets',createAssetsRouter({pool}));app.use((error,request,response,next)=>response.status(error.status||500).json({ok:false,error:{code:error.code}}));
  const server=http.createServer(app);await new Promise(r=>server.listen(0,'127.0.0.1',r));t.after(async()=>{server.closeAllConnections?.();await new Promise(r=>server.close(r))});
  const base='http://127.0.0.1:'+server.address().port;
  const request=async(method,url,body,user)=>{const response=await fetch(base+url,{method,headers:{'content-type':'application/json',...(user?{'x-fixture-user':String(user)}:{})},...(body?{body:JSON.stringify(body)}:{})});return {status:response.status,body:await response.json()}};
  return {row,queries,request};
}
test('paired PUT persists new cutout and original, GET returns both, next remove-bg references new original',async t=>{
  const f=await fixture(t),newOriginal='/uploads/new-original.png';fs.writeFileSync(path.join(SERVER,'uploads/new-original.png'),'explicit fixture reference bytes');
  const put=await f.request('PUT','/api/assets/'+ASSET,{imageUrl:'/uploads/new-cutout.png',originalImageUrl:newOriginal});assert.equal(put.status,200);
  const read=await f.request('GET','/api/assets/'+ASSET);assert.equal(read.status,200);assert.equal(read.body.data.imageUrl,'/uploads/new-cutout.png');assert.equal(read.body.data.originalImageUrl,newOriginal);
  const remove=await f.request('POST','/api/assets/remove-bg',{imageUrl:read.body.data.originalImageUrl});assert.equal(remove.status,200);
  const calls=fs.readFileSync(CALLS,'utf8').trim().split('\n').map(JSON.parse);assert.equal(calls.at(-1).imagePath,path.join(SERVER,'uploads/new-original.png'));
  const update=f.queries.find(q=>q.sql.startsWith('UPDATE'));assert.match(update.sql,/image_url = \?, original_image_url = \?/);assert.deepEqual(update.values,['/uploads/new-cutout.png',newOriginal,ASSET,USER]);
});
test('legacy PUT omitting originalImageUrl keeps existing original and emits no original column assignment',async t=>{
  const f=await fixture(t);const put=await f.request('PUT','/api/assets/'+ASSET,{imageUrl:'/uploads/legacy-new-cutout.png'});assert.equal(put.status,200);
  const read=await f.request('GET','/api/assets/'+ASSET);assert.equal(read.body.data.originalImageUrl,'/uploads/old-original.png');assert.equal(read.body.data.imageUrl,'/uploads/legacy-new-cutout.png');
  const update=f.queries.find(q=>q.sql.startsWith('UPDATE'));assert.doesNotMatch(update.sql,/original_image_url\s*=/);assert.deepEqual(update.values,['/uploads/legacy-new-cutout.png',ASSET,USER]);
});
test('explicit null original remains an intentional clear rather than an omitted-field update',async t=>{
  const f=await fixture(t);assert.equal((await f.request('PUT','/api/assets/'+ASSET,{originalImageUrl:null})).status,200);assert.equal(f.row.originalImageUrl,null);assert.equal(f.row.imageUrl,'/uploads/old-cutout.png');
});
test('paired image update preserves existing ownership scope',async t=>{
  const f=await fixture(t);const response=await f.request('PUT','/api/assets/'+ASSET,{imageUrl:'/uploads/foreign.png',originalImageUrl:'/uploads/foreign-original.png'},USER+1);assert.equal(response.status,404);assert.equal(f.row.imageUrl,'/uploads/old-cutout.png');assert.equal(f.row.originalImageUrl,'/uploads/old-original.png');
});
