import { validateEvent, validateWorker, digest } from './validation.mjs';
const json=(data,status=200)=>Response.json(data,{status,headers:{'Cache-Control':'no-store'}});
async function body(req){if(!req.headers.get('content-type')?.includes('application/json'))throw Error('JSON required.');const text=await req.text();if(text.length>12000)throw Error('Request too large.');return JSON.parse(text);}
async function handle(req, config){
 const {DB,ADMIN_EMAIL,KIOSK_GATEWAY_TOKEN}=config;const url=new URL(req.url),path=url.pathname;
 if(!DB)return json({error:'Database unavailable.'},503);
 if(path==='/api/kiosk/events'&&req.method==='POST'){
  const token=req.headers.get('authorization')?.replace(/^Bearer /,'')||'';
  if(token.length<40||token.length>200)return json({error:'Device authorization required.'},401);
  const device=await DB.prepare('SELECT * FROM devices WHERE token_hash=? AND revoked=0').bind(await digest(token)).first();
  if(!device)return json({error:'Device is not registered or has been revoked.'},401);
  const data=await body(req);
  const event=data.type==='worker'?validateWorker(data):validateEvent(data);const hash=await digest(JSON.stringify(event));
  const previous=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
  if(previous)return previous.device===device.id&&previous.digest===hash?json({accepted:event.id}):json({error:'Event identity conflict.'},409);
  if(event.type==='worker') {
   const now=new Date().toISOString();
   await DB.batch([
    DB.prepare("INSERT INTO workers(id,name,department,location,created_at) VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET department=excluded.department,location=excluded.location WHERE workers.name=excluded.name AND (workers.department='' OR workers.department=excluded.department) AND (workers.location='' OR workers.location=excluded.location)").bind(event.workerId,event.workerName,event.department,event.location,now),
    DB.prepare('INSERT INTO sync_events(id,device,digest,received_at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM workers WHERE id=? AND name=? AND department=? AND location=?) ON CONFLICT(id) DO NOTHING').bind(event.id,device.id,hash,now,event.workerId,event.workerName,event.department,event.location),
    DB.prepare('UPDATE devices SET last_seen=? WHERE id=?').bind(now,device.id),
   ]);
   const stored=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
   return stored&&stored.device===device.id&&stored.digest===hash?json({accepted:event.id}):json({error:'Worker details conflict. Use the same details on every kiosk.'},409);
  }
  const visit=await DB.prepare('SELECT * FROM visits WHERE id=?').bind(event.visitId).first();
  if(visit&&(visit.device!==device.id||visit.worker!==event.workerId||visit.arrival!==event.arrival||(visit.revision===event.revision&&visit.departure!==event.departure)))return json({error:'Visit conflict; contact the administrator.'},409);
  const worker=await DB.prepare('SELECT name FROM workers WHERE id=?').bind(event.workerId).first();
  if(worker&&worker.name!==event.workerName)return json({error:'Worker ID is registered to a different name. Resolve it before retrying.'},409);
  const now=new Date().toISOString();
  await DB.batch([
   DB.prepare('INSERT INTO workers(id,name,created_at) SELECT ?,?,? WHERE NOT EXISTS(SELECT 1 FROM sync_events WHERE id=?) ON CONFLICT(id) DO NOTHING').bind(event.workerId,event.workerName,now,event.id),
   DB.prepare('INSERT INTO visits(id,worker,device,arrival,departure,revision,received_at) SELECT ?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM sync_events WHERE id=?) AND EXISTS(SELECT 1 FROM workers WHERE id=? AND name=?) ON CONFLICT(id) DO UPDATE SET departure=excluded.departure,revision=excluded.revision,received_at=excluded.received_at WHERE excluded.revision>visits.revision AND excluded.device=visits.device AND excluded.worker=visits.worker AND excluded.arrival=visits.arrival').bind(event.visitId,event.workerId,device.id,event.arrival,event.departure,event.revision,now,event.id,event.workerId,event.workerName),
   DB.prepare('INSERT INTO sync_events(id,device,digest,received_at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM visits WHERE id=? AND worker=? AND device=? AND arrival=? AND (revision>? OR (revision=? AND departure IS ?))) AND EXISTS(SELECT 1 FROM workers WHERE id=? AND name=?) ON CONFLICT(id) DO NOTHING').bind(event.id,device.id,hash,now,event.visitId,event.workerId,device.id,event.arrival,event.revision,event.revision,event.departure,event.workerId,event.workerName),
   DB.prepare('UPDATE devices SET last_seen=? WHERE id=?').bind(now,device.id),
  ]);
  const stored=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
  return stored&&stored.device===device.id&&stored.digest===hash?json({accepted:event.id}):json({error:'Concurrent event or worker conflict.'},409);
 }
 // Service access is never sufficient for an admin operation, even on a private Site.
 const user=req.headers.get('oai-authenticated-user-id'),email=req.headers.get('oai-authenticated-user-email');
 if(!user||!email||!ADMIN_EMAIL||email.toLowerCase()!==ADMIN_EMAIL.toLowerCase())return json({error:'Administrator sign-in required.'},403);
 if(req.method!=='GET'&&req.headers.get('origin')!==url.origin)return json({error:'Same-origin request required.'},403);
 if(path==='/api/admin/state'&&req.method==='GET'){
  const [workers,visits,devices,audit]=await Promise.all([
   DB.prepare('SELECT id,name,department,location FROM workers ORDER BY name').all(),
   DB.prepare('SELECT v.*,d.name AS device_name,d.location FROM visits v JOIN devices d ON d.id=v.device ORDER BY arrival DESC LIMIT 10000').all(),
   DB.prepare('SELECT id,name,location,revoked,last_seen FROM devices ORDER BY created_at').all(),
   DB.prepare('SELECT action,at FROM audit ORDER BY at DESC LIMIT 100').all(),
  ]);
  return json({workers:workers.results,visits:visits.results,devices:devices.results,audit:audit.results,limit:10000});
 }
 if(path==='/api/admin/devices'&&req.method==='POST'){
  const data=await body(req);const name=String(data.name||'').trim(),location=String(data.location||'').trim();
  if(!name||!location||name.length>100||location.length>100)return json({error:'Device name and location are required (max 100 characters).'},400);
  if(!KIOSK_GATEWAY_TOKEN)return json({error:'Kiosk access is not configured.'},503);
  const id=crypto.randomUUID(),token=crypto.randomUUID()+crypto.randomUUID(),now=new Date().toISOString();
  await DB.batch([DB.prepare('INSERT INTO devices(id,name,location,token_hash,created_at) VALUES(?,?,?,?,?)').bind(id,name,location,await digest(token),now),DB.prepare('INSERT INTO audit(id,actor,action,at) VALUES(?,?,?,?)').bind(crypto.randomUUID(),user,`Registered device ${name} at ${location}`,now)]);
  const bundle=btoa(unescape(encodeURIComponent(JSON.stringify({v:1,url:url.origin,device:id,name,location,token,gateway:KIOSK_GATEWAY_TOKEN}))));
  return json({bundle,id});
 }
 if(path==='/api/admin/devices/revoke'&&req.method==='POST'){
  const data=await body(req);if(typeof data.id!=='string')return json({error:'Device ID required.'},400);
  await DB.batch([DB.prepare('UPDATE devices SET revoked=1 WHERE id=?').bind(data.id),DB.prepare('INSERT INTO audit(id,actor,action,at) VALUES(?,?,?,?)').bind(crypto.randomUUID(),user,`Revoked device ${data.id}`,new Date().toISOString())]);
  return json({ok:true});
 }
 return json({error:'Not found.'},404);
}
export async function handleRequest(req, config){try{return await handle(req, config);}catch(e){if(e instanceof SyntaxError||e instanceof Error&&/Invalid|Check the kiosk|JSON required|Request too large/.test(e.message))return json({error:e.message},400);return json({error:'Unable to complete request. Please retry.'},500);}}

