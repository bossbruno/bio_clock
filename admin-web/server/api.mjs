import { cutoffAfter, readPolicy, closeOverdueVisits, attendanceView } from './day-boundary.mjs';
import { validateEvent, validateWorker, digest } from './validation.mjs';
const json=(data,status=200)=>Response.json(data,{status,headers:{'Cache-Control':'no-store'}});
async function body(req){if(!req.headers.get('content-type')?.includes('application/json'))throw Error('JSON required.');const text=await req.text();if(text.length>12000)throw Error('Request too large.');return JSON.parse(text);}
function reviewedVisit(row){
 const original=attendanceView(row);
 if(!row.correction)return original;
 const c=JSON.parse(row.correction);
 return {...original,originalArrival:original.arrival,originalDeparture:original.departure,originalReason:original.clock_out_reason,
  arrival:c.arrival,departure:c.departure,clock_out_reason:'corrected',correction:c};
}
function reportRange(params){
 if(!params.has('from')&&!params.has('to'))return null; // Older dashboard clients.
 const dates=['from','to'].map(key=>{
  const value=params.get(key);
  const ms=Date.parse(value+'T00:00:00Z');
  if(!/^\d{4}-\d{2}-\d{2}$/.test(value)||!Number.isFinite(ms)||new Date(ms).toISOString().slice(0,10)!==value)
   throw Error('Invalid report date.');
  return ms;
 });
 const [start,end]=dates;
 if(end<start||end-start>366*86400000)throw Error('Invalid report range.');
 return [start,end+86400000];
}
async function visitPage(DB, before,range){
 const size=500;
 // The rowid is immutable across attendance corrections and kiosk retries.
 const where=[],args=[];
 if(range){
  const arrival="COALESCE(json_extract(v.correction, '$.arrival'),v.arrival)";
  where.push(arrival+'>=?',arrival+'<?');
  args.push(...range);
 }
 if(before!==null){where.push('v.rowid < ?');args.push(before);}
 const query=DB.prepare(`SELECT v.rowid AS sequence,v.*,d.name AS device_name,d.location
  FROM visits v JOIN devices d ON d.id=v.device
  ${where.length?'WHERE '+where.join(' AND '):''} ORDER BY v.rowid DESC LIMIT ?`);
 args.push(size+1);
 const {results}=await query.bind(...args).all();
 const more=results.length>size;
 const rows=results.slice(0,size);
 return {visits:rows.map(reviewedVisit),nextCursor:more?rows.at(-1).sequence:null};
}
async function handle(req, config){
 const {DB,ADMIN_EMAIL,KIOSK_GATEWAY_TOKEN}=config;const url=new URL(req.url),path=url.pathname;
 if(!DB)return json({error:'Database unavailable.'},503);
 if(['/api/kiosk/events','/api/kiosk/profiles','/api/kiosk/policy'].includes(path)&&req.method==='POST'){
  const token=req.headers.get('authorization')?.replace(/^Bearer /,'')||'';
  if(token.length<40||token.length>200)return json({error:'Device authorization required.'},401);
  const device=await DB.prepare('SELECT * FROM devices WHERE token_hash=? AND revoked=0').bind(await digest(token)).first();
  if(!device)return json({error:'Device is not registered or has been revoked.'},401);
  const data=await body(req);
  if(path==='/api/kiosk/policy'){
   const policy=await readPolicy(DB);
   if(data.checkProfiles===true){
    // Worker IDs are permanent and revisions only increase.
    const row=await DB.prepare('SELECT COUNT(*) AS n, COALESCE(SUM(profile_revision),0) AS version FROM workers').first();
    policy.profileVersion=row.n+'-'+row.version;
   }
   return json(policy);
  }
  if(path==='/api/kiosk/profiles') {
   if(!Array.isArray(data.ids)||data.ids.length>100||data.ids.some(id=>typeof id!=='string'||!id.trim()||id.length>100))return json({error:'Invalid worker IDs.'},400);
   const ids=[...new Set(data.ids.map(id=>id.trim().toUpperCase()))];
   const rows=ids.length?await DB.prepare(`SELECT id,name,department,location,profile_revision FROM workers WHERE id IN (${ids.map(()=>'?').join(',')})`).bind(...ids).all():{results:[]};
   if(data.revisions===undefined)return json({workers:rows.results});
   if(!Array.isArray(data.revisions)||data.revisions.length!==data.ids.length||
      data.revisions.some(r=>!Number.isSafeInteger(r)||r< -1))return json({error:'Invalid profile revisions.'},400);
   const known=new Map(data.ids.map((id,i)=>[id.trim().toUpperCase(),data.revisions[i]]));
   return json({workers:rows.results.filter(w=>w.profile_revision>known.get(w.id))});
  }
  const event=data.type==='worker'?validateWorker(data):validateEvent(data);const hash=await digest(JSON.stringify(event));
  const previous=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
  if(previous)return previous.device===device.id&&previous.digest===hash?json({accepted:event.id}):json({error:'Event identity conflict.'},409);
  if(event.type==='worker') {
   const now=new Date().toISOString();
   await DB.batch([
    DB.prepare("INSERT INTO workers(id,name,department,location,created_at) VALUES(?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET department=excluded.department,location=excluded.location WHERE workers.profile_revision=0 AND workers.name=excluded.name AND (workers.department='' OR workers.department=excluded.department) AND (workers.location='' OR workers.location=excluded.location)").bind(event.workerId,event.workerName,event.department,event.location,now),
    DB.prepare('INSERT INTO sync_events(id,device,digest,received_at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM workers WHERE id=? AND (profile_revision>0 OR (name=? AND department=? AND location=?))) ON CONFLICT(id) DO NOTHING').bind(event.id,device.id,hash,now,event.workerId,event.workerName,event.department,event.location),
    DB.prepare('UPDATE devices SET last_seen=? WHERE id=?').bind(now,device.id),
   ]);
   const stored=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
   return stored&&stored.device===device.id&&stored.digest===hash?json({accepted:event.id}):json({error:'Worker details conflict. Use the same details on every kiosk.'},409);
  }
  const visit=await DB.prepare('SELECT * FROM visits WHERE id=?').bind(event.visitId).first();
  if(visit&&(visit.device!==device.id||visit.worker!==event.workerId||visit.arrival!==event.arrival||visit.auto_clock_out_minute!==(event.autoClockOutMinute??0)||(visit.revision===event.revision&&(visit.departure!==event.departure||(visit.clock_out_reason??null)!==(event.clockOutReason??null)))))return json({error:'Visit conflict; contact the administrator.'},409);
  const worker=await DB.prepare('SELECT name,profile_revision FROM workers WHERE id=?').bind(event.workerId).first();
  if(worker&&worker.profile_revision===0&&worker.name!==event.workerName)return json({error:'Worker ID is registered to a different name. Resolve it before retrying.'},409);
  const now=new Date().toISOString();
  await DB.batch([
   DB.prepare('INSERT INTO workers(id,name,created_at) SELECT ?,?,? WHERE NOT EXISTS(SELECT 1 FROM sync_events WHERE id=?) ON CONFLICT(id) DO NOTHING').bind(event.workerId,event.workerName,now,event.id),
   DB.prepare('INSERT INTO visits(id,worker,device,arrival,departure,revision,received_at,clock_out_reason,auto_clock_out_minute) SELECT ?,?,?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM sync_events WHERE id=?) AND EXISTS(SELECT 1 FROM workers WHERE id=? AND (name=? OR profile_revision>0)) ON CONFLICT(id) DO UPDATE SET departure=excluded.departure,revision=excluded.revision,received_at=excluded.received_at,clock_out_reason=excluded.clock_out_reason WHERE excluded.revision>visits.revision AND excluded.device=visits.device AND excluded.worker=visits.worker AND excluded.arrival=visits.arrival AND excluded.auto_clock_out_minute=visits.auto_clock_out_minute').bind(event.visitId,event.workerId,device.id,event.arrival,event.departure,event.revision,now,event.clockOutReason??null,event.autoClockOutMinute??0,event.id,event.workerId,event.workerName),
   DB.prepare('INSERT INTO sync_events(id,device,digest,received_at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM visits WHERE id=? AND worker=? AND device=? AND arrival=? AND (revision>? OR (revision=? AND departure IS ? AND clock_out_reason IS ?)) AND auto_clock_out_minute=?) AND EXISTS(SELECT 1 FROM workers WHERE id=? AND (name=? OR profile_revision>0)) ON CONFLICT(id) DO NOTHING').bind(event.id,device.id,hash,now,event.visitId,event.workerId,device.id,event.arrival,event.revision,event.revision,event.departure,event.clockOutReason??null,event.autoClockOutMinute??0,event.workerId,event.workerName),
   DB.prepare("UPDATE visits SET auto_departure=? WHERE id=? AND device=? AND arrival=? AND auto_clock_out_minute=? AND (clock_out_reason='auto' OR departure>?)").bind(cutoffAfter(event.arrival,event.autoClockOutMinute??0),event.visitId,device.id,event.arrival,event.autoClockOutMinute??0,cutoffAfter(event.arrival,event.autoClockOutMinute??0)),
   DB.prepare('UPDATE devices SET last_seen=? WHERE id=?').bind(now,device.id),
  ]);
  const stored=await DB.prepare('SELECT device,digest FROM sync_events WHERE id=?').bind(event.id).first();
  return stored&&stored.device===device.id&&stored.digest===hash?json({accepted:event.id}):json({error:'Concurrent event or worker conflict.'},409);
 }
 // Service access is never sufficient for an admin operation, even on a private Site.
 const user=req.headers.get('oai-authenticated-user-id'),email=req.headers.get('oai-authenticated-user-email');
 if(!user||!email||!ADMIN_EMAIL||email.toLowerCase()!==ADMIN_EMAIL.toLowerCase())return json({error:'Administrator sign-in required.'},403);
 if(req.method!=='GET'&&req.headers.get('origin')!==url.origin)return json({error:'Same-origin request required.'},403);
 if(path==='/api/admin/visits'&&req.method==='GET'){
  const before=Number(url.searchParams.get('before'));
  if(!Number.isSafeInteger(before)||before<1)return json({error:'Invalid visit cursor.'},400);
  return json(await visitPage(DB,before,reportRange(url.searchParams)));
 }
 if(path==='/api/admin/state'&&req.method==='GET'){
  const range=reportRange(url.searchParams);
  await closeOverdueVisits(DB, config.now?.() ?? Date.now());
  const [workers,visits,devices,audit]=await Promise.all([
   DB.prepare('SELECT id,name,department,location,profile_revision FROM workers ORDER BY name').all(),
   visitPage(DB,null,range),
   DB.prepare('SELECT id,name,location,revoked,last_seen FROM devices ORDER BY created_at').all(),
   DB.prepare('SELECT action,at FROM audit ORDER BY at DESC LIMIT 100').all(),
  ]);
  return json({workers:workers.results,...visits,devices:devices.results,audit:audit.results,policy:await readPolicy(DB)});
 }
 if(path==='/api/admin/attendance/correct'&&req.method==='POST'){
  const {id,arrival,departure,reason,revision,previous}=await body(req);
  const now=config.now?.()??Date.now();
  if(typeof id!=='string'||typeof reason!=='string'||!reason.trim()||reason.length>500||
    !Number.isSafeInteger(arrival)||!Number.isSafeInteger(departure)||arrival<946684800000||departure<=arrival||departure>now)
   return json({error:'Enter a reason and valid times. Clock-out must follow clock-in and cannot be in the future.'},400);
  const row=await DB.prepare('SELECT * FROM visits WHERE id=?').bind(id).first();
  if(!row)return json({error:'Visit not found.'},404);
  const old=reviewedVisit(row);
  if(!old.departure)return json({error:'This visit is still open.'},409);
  if(revision!==row.revision||previous!==(old.correction?.id??null))return json({error:'Record changed. Refresh and review again.'},409);
  if(arrival===old.arrival&&departure===old.departure)return json({error:'Change at least one time.'},400);
  const at=new Date(now).toISOString(),key=crypto.randomUUID();
  const saved=JSON.stringify({id:key,arrival,departure,reason:reason.trim(),actor:email,at});
  const stamp=t=>new Date(t).toISOString().replace('T',' ').slice(0,19);
  const action=email+' corrected '+row.worker+' ('+id+'): '+old.clock_out_reason+' '+stamp(old.arrival)+' – '+stamp(old.departure)+' → '+stamp(arrival)+' – '+stamp(departure)+' Ghana time. Reason: '+reason.trim();
  await DB.batch([
   DB.prepare('UPDATE visits SET correction=? WHERE id=? AND revision=? AND correction IS ?').bind(saved,id,revision,row.correction),
   DB.prepare('INSERT INTO audit(id,actor,action,at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM visits WHERE id=? AND correction=?)').bind(key,user,action,at,id,saved)
  ]);
  return await DB.prepare('SELECT id FROM audit WHERE id=?').bind(key).first()?json({ok:true}):json({error:'Record changed. Refresh and review again.'},409);
 }
 if(path==='/api/admin/policy'&&req.method==='POST') {
  const data=await body(req),minute=data.autoClockOutMinute;
  if(!Number.isInteger(minute)||minute<0||minute>1439)return json({error:'Choose a valid daily clock-out time.'},400);
  const time=String(Math.floor(minute/60)).padStart(2,'0')+':'+String(minute%60).padStart(2,'0');
  await DB.batch([
   DB.prepare('INSERT INTO attendance_policy(id,auto_clock_out_minute) VALUES(1,?) ON CONFLICT(id) DO UPDATE SET auto_clock_out_minute=excluded.auto_clock_out_minute').bind(minute),
   DB.prepare('INSERT INTO audit(id,actor,action,at) VALUES(?,?,?,?)').bind(crypto.randomUUID(),user,`Set daily auto clock-out to ${time} Africa/Accra for new clock-ins after kiosk sync`,new Date().toISOString()),
  ]);
  return json({ok:true,autoClockOutMinute:minute});
 }
 if(path==='/api/admin/workers/update'&&req.method==='POST') {
  const data=await body(req);
  for(const [key,max] of [['id',100],['name',160],['department',100],['location',100],['reason',500]])if(typeof data[key]!=='string'||!data[key].trim()||data[key].length>max)return json({error:'Complete all fields within the length limits.'},400);
  if(!Number.isSafeInteger(data.revision)||data.revision<0)return json({error:'Refresh the worker profile before editing.'},400);
  const id=data.id.trim().toUpperCase(),previous=await DB.prepare('SELECT * FROM workers WHERE id=?').bind(id).first();
  if(!previous)return json({error:'Worker not found.'},404);
  if(previous.profile_revision!==data.revision)return json({error:'Another administrator changed this profile. Refresh and review their changes.'},409);
  const name=data.name.trim(),department=data.department.trim(),location=data.location.trim();
  const auditId=crypto.randomUUID(),now=new Date().toISOString();
  const action=`Updated worker ${id}: name ${previous.name} → ${name}; department ${previous.department||'Not supplied'} → ${department}; assigned location ${previous.location||'Not supplied'} → ${location}. Reason: ${data.reason.trim()}`;
  await DB.batch([
   DB.prepare('INSERT INTO audit(id,actor,action,at) SELECT ?,?,?,? WHERE EXISTS(SELECT 1 FROM workers WHERE id=? AND profile_revision=?)').bind(auditId,user,action,now,id,data.revision),
   DB.prepare('UPDATE workers SET name=?,department=?,location=?,profile_revision=profile_revision+1 WHERE id=? AND profile_revision=?').bind(name,department,location,id,data.revision),
  ]);
  const saved=await DB.prepare('SELECT id FROM audit WHERE id=?').bind(auditId).first();
  return saved?json({ok:true,revision:data.revision+1}):json({error:'Profile changed while saving. Refresh and try again.'},409);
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

