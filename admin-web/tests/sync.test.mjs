import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFileSync, readdirSync } from 'node:fs';
import { handleRequest } from '../server/api.mjs';
import { digest } from '../server/validation.mjs';
const origin='https://test.example';
async function setup(){
 const db=new DatabaseSync(':memory:');for(const file of readdirSync(new URL('../drizzle/',import.meta.url)).filter(f=>f.endsWith('.sql')).sort())db.exec(readFileSync(new URL('../drizzle/'+file,import.meta.url),'utf8'));
 const wrap=(sql,args=[])=>({bind(...a){return wrap(sql,a)},async first(){return db.prepare(sql).get(...args)||null},async all(){return {results:db.prepare(sql).all(...args)}},run(){return db.prepare(sql).run(...args)}});
 const DB={prepare:wrap,async batch(statements){db.exec('BEGIN');try{const r=statements.map(s=>s.run());db.exec('COMMIT');return r}catch(e){db.exec('ROLLBACK');throw e}}};
 const token='test-device-secret-'.repeat(4);db.prepare('INSERT INTO devices(id,name,location,token_hash,created_at) VALUES(?,?,?,?,?)').run('device-1','Reception tablet','Main office',await digest(token),new Date().toISOString());
 const config={DB,ADMIN_EMAIL:'owner@example.test',KIOSK_GATEWAY_TOKEN:'test-gateway'};
 const send=(data,credential=token)=>handleRequest(new Request(origin+'/api/kiosk/events',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+credential},body:JSON.stringify(data)}),config);
 const event={id:crypto.randomUUID(),visitId:crypto.randomUUID(),workerId:'bc-001',workerName:'Test Worker',arrival:Date.now()-60000,departure:null,revision:1};
 return{db,config,send,event};
}
test('confirmed arrival is visible with worker, device and location; retries do not duplicate',async()=>{const {db,config,send,event}=await setup();assert.equal((await send(event)).status,200);assert.equal((await send(event)).status,200);assert.equal(db.prepare('SELECT COUNT(*) n FROM visits').get().n,1);assert.equal(db.prepare('SELECT COUNT(*) n FROM sync_events').get().n,1);const r=await handleRequest(new Request(origin+'/api/admin/state',{headers:{'oai-authenticated-user-id':'owner','oai-authenticated-user-email':'owner@example.test'}}),config);const s=await r.json();assert.equal(s.workers[0].id,'BC-001');assert.equal(s.visits[0].device_name,'Reception tablet');assert.equal(s.visits[0].location,'Main office');assert.equal(s.visits[0].arrival,event.arrival);db.close();});
test('clock out updates the visit; an old retry cannot reopen it',async()=>{const {db,send,event}=await setup();const end={...event,id:crypto.randomUUID(),departure:Date.now(),revision:2};assert.equal((await send(end)).status,200);assert.equal((await send(event)).status,200);const v=db.prepare('SELECT * FROM visits').get();assert.equal(v.revision,2);assert.equal(v.departure,end.departure);db.close();});
test('event ID reuse with different content is rejected',async()=>{const {db,send,event}=await setup();await send(event);assert.equal((await send({...event,visitId:crypto.randomUUID()})).status,409);assert.equal(db.prepare('SELECT COUNT(*) n FROM visits').get().n,1);db.close();});
test('invalid credentials, revoked device, invalid times and name conflict cannot write attendance',async()=>{const {db,send,event}=await setup();assert.equal((await send(event,'wrong')).status,401);assert.equal((await send({...event,arrival:Date.now()+86400000})).status,400);await send(event);assert.equal((await send({...event,id:crypto.randomUUID(),visitId:crypto.randomUUID(),workerName:'Other Person'})).status,409);db.prepare('UPDATE devices SET revoked=1').run();assert.equal((await send({...event,id:crypto.randomUUID()})).status,401);assert.equal(db.prepare('SELECT COUNT(*) n FROM visits').get().n,1);db.close();});
test('device service requests cannot read admin data or register devices',async()=>{const {db,config}=await setup();assert.equal((await handleRequest(new Request(origin+'/api/admin/state'),config)).status,403);assert.equal((await handleRequest(new Request(origin+'/api/admin/devices',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'}),config)).status,403);db.close();});
test('admin writes require matching origin and owner identity',async()=>{const {db,config}=await setup();const headers={'oai-authenticated-user-id':'owner','oai-authenticated-user-email':'owner@example.test','Content-Type':'application/json',Origin:'https://wrong.example'};assert.equal((await handleRequest(new Request(origin+'/api/admin/devices',{method:'POST',headers,body:'{"name":"Phone","location":"HQ"}'}),config)).status,403);headers.Origin=origin;const r=await handleRequest(new Request(origin+'/api/admin/devices',{method:'POST',headers,body:'{"name":"Phone","location":"HQ"}'}),config);assert.equal(r.status,200);const data=await r.json();assert.ok(data.bundle);assert.equal(db.prepare('SELECT COUNT(*) n FROM audit').get().n,1);db.close();});

test('concurrent conflicting clock-outs cannot both be acknowledged',async()=>{const {db,send,event}=await setup();await send(event);const a={...event,id:crypto.randomUUID(),revision:2,departure:Date.now()-1000},b={...event,id:crypto.randomUUID(),revision:2,departure:Date.now()};const results=await Promise.all([send(a),send(b)]);assert.deepEqual(results.map(r=>r.status).sort(),[200,409]);db.close();});

test('enrolment sync creates a worker before any attendance, preserving assigned location separately',async()=>{
 const {db,config,send,event}=await setup();
 const profile={id:crypto.randomUUID(),type:'worker',workerId:event.workerId,workerName:event.workerName,department:'Operations',location:'Branch office'};
 assert.equal((await send(profile)).status,200);assert.equal((await send(profile)).status,200);
 assert.equal(db.prepare('SELECT COUNT(*) n FROM visits').get().n,0);
 assert.equal(db.prepare('SELECT COUNT(*) n FROM workers').get().n,1);
 await send(event);
 const r=await handleRequest(new Request(origin+'/api/admin/state',{headers:{'oai-authenticated-user-id':'owner','oai-authenticated-user-email':'owner@example.test'}}),config);
 const state=await r.json();assert.equal(state.workers[0].department,'Operations');assert.equal(state.workers[0].location,'Branch office');assert.equal(state.visits[0].location,'Main office');db.close();
});
test('legacy attendance accepts later profile details, and conflicting or incomplete profiles are rejected',async()=>{
 const {db,send,event}=await setup();await send(event);
 const profile={id:crypto.randomUUID(),type:'worker',workerId:event.workerId,workerName:event.workerName,department:'Finance',location:'HQ'};
 assert.equal((await send({...profile,department:''})).status,400);
 assert.equal((await send(profile)).status,200);
 assert.equal((await send({...profile,id:crypto.randomUUID(),department:'Sales'})).status,409);
 assert.equal((await send({...profile,id:crypto.randomUUID(),location:'Elsewhere'})).status,409);
 assert.equal(db.prepare('SELECT department FROM workers').get().department,'Finance');
 assert.equal((await send({...event,id:crypto.randomUUID(),revision:2,departure:Date.now()})).status,200);
 assert.equal(db.prepare('SELECT department FROM workers').get().department,'Finance');db.close();
});

const adminHeaders={'oai-authenticated-user-id':'owner','oai-authenticated-user-email':'owner@example.test','Content-Type':'application/json',Origin:origin};
const edit=(config,data,headers=adminHeaders)=>handleRequest(new Request(origin+'/api/admin/workers/update',{method:'POST',headers,body:JSON.stringify(data)}),config);
test('only the signed-in same-origin administrator may edit worker details',async()=>{
 const {db,config,send,event}=await setup();await send(event);
 const change={id:'BC-001',name:'Corrected Name',department:'Finance',location:'HQ',reason:'Correct worker details',revision:0};
 assert.equal((await edit(config,change,{'Content-Type':'application/json',Authorization:'Bearer '+'test-device-secret-'.repeat(4)})).status,403);
 assert.equal((await edit(config,change,{...adminHeaders,Origin:'https://other.example'})).status,403);
 assert.equal((await edit(config,{...change,reason:''})).status,400);
 assert.equal((await edit(config,change)).status,200);
 const w=db.prepare('SELECT * FROM workers').get();assert.equal(w.name,'Corrected Name');assert.equal(w.profile_revision,1);
 const log=db.prepare('SELECT * FROM audit').get();assert.equal(log.actor,'owner');assert.match(log.action,/Correct worker details/);
 assert.equal((await edit(config,{...change,name:'Overwrite'})).status,409);assert.equal(db.prepare('SELECT COUNT(*) n FROM audit').get().n,1);db.close();
});
test('admin edits survive old profile retries and queued attendance using the previous name',async()=>{
 const {db,config,send,event}=await setup();await send(event);
 const profile={id:crypto.randomUUID(),type:'worker',workerId:event.workerId,workerName:event.workerName,department:'Operations',location:'Branch office'};
 await send(profile);await edit(config,{id:'BC-001',name:'Updated Name',department:'Finance',location:'HQ',reason:'Transfer',revision:0});
 assert.equal((await send({...profile,id:crypto.randomUUID()})).status,200);
 assert.equal((await send({...event,id:crypto.randomUUID(),revision:2,departure:Date.now()})).status,200);
 const w=db.prepare('SELECT * FROM workers').get();assert.equal(w.name,'Updated Name');assert.equal(w.department,'Finance');assert.equal(w.location,'HQ');db.close();
});
test('authenticated kiosk downloads only requested profiles and revoked kiosk is rejected',async()=>{
 const {db,config,send,event}=await setup();await send(event);
 await edit(config,{id:'BC-001',name:'Updated Name',department:'Finance',location:'HQ',reason:'Correction',revision:0});
 const fetchProfiles=ids=>handleRequest(new Request(origin+'/api/kiosk/profiles',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+'test-device-secret-'.repeat(4)},body:JSON.stringify({ids})}),config);
 let r=await fetchProfiles(['bc-001','unknown']);assert.equal(r.status,200);let data=await r.json();assert.equal(data.workers.length,1);assert.equal(data.workers[0].name,'Updated Name');assert.equal(data.workers[0].profile_revision,1);
 assert.equal((await fetchProfiles(Array(101).fill('BC-001'))).status,400);
 db.prepare('UPDATE devices SET revoked=1').run();assert.equal((await fetchProfiles(['BC-001'])).status,401);db.close();
});
test('concurrent administrator edits cannot both succeed or create duplicate audit entries',async()=>{
 const {db,config,send,event}=await setup();await send(event);
 const change={id:'BC-001',name:'Corrected Name',department:'Finance',location:'HQ',reason:'Correct worker details',revision:0};
 const results=await Promise.all([edit(config,change),edit(config,{...change,name:'Other Name'})]);
 assert.deepEqual(results.map(r=>r.status).sort(),[200,409]);assert.equal(db.prepare('SELECT COUNT(*) n FROM audit').get().n,1);db.close();
});
