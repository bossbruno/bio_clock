let liveLoaded=false,loadedRange='',reportStatus='Loading attendance…';
function rangeQuery(){return new URLSearchParams({from:start,to:end}).toString();}
async function liveAPI(path,body){const r=await fetch('/api/admin/'+path,{method:body?'POST':'GET',headers:body?{'Content-Type':'application/json'}:{},body:body?JSON.stringify(body):undefined,cache:'no-store'});const data=await r.json().catch(()=>({error:'Sign in to the admin website and retry.'}));if(!r.ok)throw Error(data.error||'Request failed.');return data;}
function liveDecorate(){
 document.querySelectorAll('[data-edit-visit]').forEach(b=>{
  const v=state.visits.find(x=>x.id===b.dataset.editVisit);
  if(!v?.departure){b.replaceWith('Open');return;}
  delete b.dataset.editVisit;
  b.onclick=()=>reviewAttendance(v);
 });
 document.querySelectorAll('[data-edit-worker]').forEach(b=>{b.dataset.adminEditWorker=b.dataset.editWorker;delete b.dataset.editWorker;});
 document.querySelectorAll('[data-add-worker],[data-edit-worker],[data-delete-worker],[data-edit-visit],[data-add-location],[data-add-device]').forEach(b=>b.remove());
 const text=document.querySelector('.demo span');if(text)text.textContent=liveLoaded?'Live attendance · Automatic clock-out · Africa/Accra':'Connecting to the attendance database…';
 $('#reset').textContent='Refresh data';
 document.querySelectorAll('.table-foot span:last-child').forEach(el=>el.textContent='Live records · Africa/Accra');
 document.querySelectorAll('main > p.subtitle').forEach(el=>el.remove());
 if(page==='workers'){$('main .subtitle').textContent='Manage names, departments and assigned locations here. Changes are logged and downloaded when each kiosk next syncs; staff IDs and face enrolments stay unchanged.';}
 if(page==='audit'){$('main .subtitle').textContent='Recorded administrator changes to attendance, worker profiles and kiosk access.';const badge=$('main .badge');if(badge)badge.textContent='Server activity';}
 if(page==='locations'){
  $('main .actions').innerHTML='<button data-attendance-policy>Auto clock-out settings</button><button class="primary" data-register-kiosk>Register kiosk</button>';
  $('.settings-summary').textContent=`Daily auto clock-out: ${policyTime(state.policy?.autoClockOutMinute ?? 0)} Ghana time. Applies to new clock-ins after each kiosk syncs. `+'Register each phone or tablet separately. Connection codes are private credentials. Revoking a device stops future uploads; records already received are retained.';
  const grid=$('main .grid');grid.innerHTML=state.devices.length?state.devices.map(d=>`<section class="card"><div class="card-head"><div><h2>${esc(d.name)}</h2><p>${esc(d.location)}</p></div><span class="badge ${d.revoked?'gray':''}">${d.revoked?'Revoked':'Registered'}</span></div><div class="card-body"><p class="subtitle">${d.lastSeen?'Last update: '+esc(new Date(d.lastSeen).toLocaleString('en-GB',{timeZone:'Africa/Accra'})):'No updates received yet.'}</p><p class="subtitle">${esc(d.id)}</p>${d.revoked?'':`<button class="danger" data-revoke="${esc(d.id)}">Revoke device</button>`}</div></section>`).join(''):'<div class="empty"><strong>No kiosks connected yet</strong>Register your first device, then paste its connection code into BioClock.</div>';
 }
 if(page==='overview')$('main .subtitle').textContent='Confirmed attendance uploaded from your BioClock kiosks. Face templates remain on each device.';
}
let refreshGeneration=0,refreshPending=false;
async function loadLive(){
 const range=rangeQuery();
 const generation=++refreshGeneration;
 reportStatus='Loading attendance…';
 if(loadedRange!==range)render();
 refreshPending=true;
 try{
  const data=await liveAPI('state?'+range);
  while(data.nextCursor!=null){
   if(generation!==refreshGeneration)return;
   const page=await liveAPI('visits?'+range+'&before='+encodeURIComponent(data.nextCursor));
   data.visits.push(...page.visits);
   data.nextCursor=page.nextCursor;
  }
  if(generation!==refreshGeneration)return;
  state={version:1,workers:data.workers.map(w=>({...w,department:w.department,location:w.location,active:true})),visits:data.visits.map(v=>({...v,id:v.id,worker:v.worker,arrival:new Date(v.arrival).toISOString(),departure:v.departure?new Date(v.departure).toISOString():null,clockOutReason:v.clock_out_reason,location:v.location,device:v.device_name})),devices:data.devices.map(d=>({id:d.id,name:d.name,location:d.location,revoked:!!d.revoked,lastSeen:d.last_seen})),locations:[...new Set([...data.devices.map(d=>d.location),...data.workers.map(w=>w.location).filter(Boolean)])],audit:data.audit,policy:data.policy};liveLoaded=true;loadedRange=range;render();}catch(e){if(generation!==refreshGeneration)return;reportStatus='Attendance could not be loaded. Use Refresh data to retry.';render();const span=document.querySelector('.demo span');if(span)span.textContent='Could not refresh live data: '+e.message;toast(e.message);}finally{if(generation===refreshGeneration)refreshPending=false;}}
function pairingDialog(){const dialog=document.createElement('dialog');dialog.innerHTML='<form><div class="dialog-head"><h2>Register a kiosk</h2><button type="button" class="icon-button" aria-label="Close">×</button></div><div id="pairFields"><p>Use a distinct name for each shared phone or tablet.</p><label>Device name<input name="name" required maxlength="100" placeholder="Reception tablet"></label><label>Location<input name="location" required maxlength="100" value="Main office"></label></div><p class="pairError" role="alert"></p><div class="dialog-actions"><button class="primary" type="submit">Create connection code</button></div></form>';document.body.append(dialog);dialog.querySelector('.icon-button').onclick=()=>dialog.close();dialog.onclose=()=>dialog.remove();dialog.querySelector('form').onsubmit=async e=>{e.preventDefault();const button=dialog.querySelector('button[type=submit]');button.disabled=true;try{const form=new FormData(e.target),data=await liveAPI('devices',{name:form.get('name'),location:form.get('location')});const fields=dialog.querySelector('#pairFields');fields.innerHTML='<p><strong>Copy this private code now.</strong> It is shown only once. In the Android app, tap the cloud icon → Admin connection → paste the code → Connect kiosk.</p><label>Private connection code<textarea readonly rows="6" spellcheck="false"></textarea></label><p>Keep this code off screenshots and messages. It permits this kiosk to upload attendance. Close this dialog after pairing.</p><button type="button" id="copyPair">Copy code</button>';fields.querySelector('textarea').value=data.bundle;fields.querySelector('#copyPair').onclick=async()=>{try{await navigator.clipboard.writeText(data.bundle);toast('Connection code copied.');}catch{fields.querySelector('textarea').select();toast('Select and copy the code manually.');}};dialog.querySelector('.dialog-actions').remove();await loadLive();}catch(err){dialog.querySelector('.pairError').textContent=err.message;button.disabled=false;}};dialog.showModal();}
function editAdminWorker(id){
 const w=state.workers.find(w=>w.id===id);if(!w)return;
 const dialog=document.createElement('dialog');
 dialog.innerHTML=`<form><div class="dialog-head"><h2>Edit worker</h2><button type="button" class="icon-button" aria-label="Close">×</button></div><p>Staff ID <strong>${esc(w.id)}</strong> stays fixed. Changes reach enrolled kiosks on their next successful sync.</p><div class="profile-fields"><label>Full name<input name="name" required maxlength="160" value="${esc(w.name)}"></label><label>Department<input name="department" required maxlength="100" value="${esc(w.department)}"></label><label>Assigned location<input name="location" required maxlength="100" value="${esc(w.location)}"></label><label>Reason for change<textarea name="reason" required maxlength="500" rows="3"></textarea></label></div><p class="pairError" role="alert"></p><div class="dialog-actions"><button type="button" data-cancel>Cancel</button><button type="submit" class="primary">Save changes</button></div></form>`;
 document.body.append(dialog);dialog.querySelector('.icon-button').onclick=dialog.querySelector('[data-cancel]').onclick=()=>dialog.close();dialog.onclose=()=>dialog.remove();
 dialog.querySelector('form').onsubmit=async e=>{e.preventDefault();const button=dialog.querySelector('[type=submit]');button.disabled=true;try{const f=new FormData(e.target);await liveAPI('workers/update',{id:w.id,revision:w.profile_revision,name:f.get('name'),department:f.get('department'),location:f.get('location'),reason:f.get('reason')});dialog.close();await loadLive();toast('Worker updated. Kiosks receive these details on their next sync.');}catch(err){dialog.querySelector('.pairError').textContent=err.message;button.disabled=false;}};
 dialog.showModal();
}
function policyTime(minute){return String(Math.floor(minute/60)).padStart(2,'0')+':'+String(minute%60).padStart(2,'0');}
function editAttendancePolicy(){
 const dialog=document.createElement('dialog');
 dialog.innerHTML=`<form><div class="dialog-head"><h2>Automatic clock-out</h2><button type="button" class="icon-button" aria-label="Close">×</button></div><p>Close missed clock-outs at this daily time across all locations.</p><label>Daily clock-out time (Ghana)<input type="time" name="cutoff" required step="60" value="${policyTime(state.policy?.autoClockOutMinute ?? 0)}"></label><p>Tablets receive this setting on their next successful sync and keep it offline. It applies to new clock-ins only; existing visits keep their original cutoff.</p><p>A clock-in at or after this time closes at the following day's cutoff. Automatic departures remain labelled as missed clock-outs and need review.</p><p class="pairError" role="alert"></p><div class="dialog-actions"><button type="button" data-cancel>Cancel</button><button type="submit" class="primary">Save time</button></div></form>`;
 document.body.append(dialog);dialog.querySelector('.icon-button').onclick=dialog.querySelector('[data-cancel]').onclick=()=>dialog.close();dialog.onclose=()=>dialog.remove();
 dialog.querySelector('form').onsubmit=async e=>{e.preventDefault();const button=dialog.querySelector('[type=submit]');button.disabled=true;try{const value=new FormData(e.target).get('cutoff');if(!/^\d{2}:\d{2}$/.test(value))throw Error('Choose a valid time.');const [hour,minute]=value.split(':').map(Number);await liveAPI('policy',{autoClockOutMinute:hour*60+minute});dialog.close();await loadLive();toast('Time saved. Kiosks receive it on their next sync.');}catch(err){dialog.querySelector('.pairError').textContent=err.message;button.disabled=false;}};
 dialog.showModal();
}
if(LIVE){
 $('#reset').onclick=loadLive;
 document.querySelector('.account small').textContent='Private admin workspace';
 document.addEventListener('click',async e=>{const b=e.target.closest('button');if(!b)return;if(b.dataset.adminEditWorker)editAdminWorker(b.dataset.adminEditWorker);if('attendancePolicy'in b.dataset)editAttendancePolicy();if('registerKiosk'in b.dataset)pairingDialog();if(b.dataset.revoke){openModal('Revoke kiosk access','<p>This stops future uploads from the device. Received attendance stays in the database. Continue?</p>',()=>{liveAPI('devices/revoke',{id:b.dataset.revoke}).then(loadLive).catch(err=>toast(err.message));});}});
 render();loadLive();
 setInterval(()=>{if(!refreshPending&&!document.hidden&&!document.querySelector("dialog[open]"))loadLive();},60000);
 document.addEventListener("visibilitychange",()=>{if(!document.hidden)loadLive();});
}

function reviewAttendance(v){
 const dialog=document.createElement('dialog');
 const stamp=t=>new Date(t).toISOString().slice(0,16);
 const display=t=>stamp(t).replace('T',' ');
 const c=v.correction;
 dialog.innerHTML=`<form><div class="dialog-head"><h2>Review attendance</h2><button type="button" class="icon-button" aria-label="Close">×</button></div>
 <p><strong>${esc(worker(v.worker)?.name)} · ${esc(v.worker)}</strong><br>${esc(v.device)} · Ghana time</p>
 <p>Original · ${(v.originalReason??v.clockOutReason)==='auto'?'Auto clock-out':'Manual'}<br>${display(v.originalArrival??v.arrival)} – ${display(v.originalDeparture??v.departure)}</p>
 ${c?`<p>Last corrected by ${esc(c.actor)} on ${display(c.at)}<br>${esc(c.reason)}</p>`:''}
 <div class="profile-fields"><label>Clock in<input type="datetime-local" name="arrival" required value="${stamp(v.arrival)}"></label>
 <label>Clock out<input type="datetime-local" name="departure" required value="${stamp(v.departure)}"></label>
 <label>Reason for correction<textarea name="reason" required maxlength="500" rows="3"></textarea></label></div>
 <p>Saving counts this time in reports and records the change in the activity log.</p>
 <p role="alert" class="pairError"></p><div class="dialog-actions"><button type="button" data-cancel>Cancel</button><button type="submit" class="primary">Save correction</button></div></form>`;
 document.body.append(dialog);
 dialog.querySelector('.icon-button').onclick=dialog.querySelector('[data-cancel]').onclick=()=>dialog.close();
 dialog.onclose=()=>dialog.remove();
 dialog.querySelector('form').onsubmit=async e=>{
  e.preventDefault();
  const button=dialog.querySelector('[type=submit]'),form=new FormData(e.target);
  const read=k=>form.get(k)===stamp(v[k])?Date.parse(v[k]):Date.parse(form.get(k)+'Z');
  button.disabled=true;
  try{
   await liveAPI('attendance/correct',{id:v.id,arrival:read('arrival'),departure:read('departure'),reason:form.get('reason'),revision:v.revision,previous:c?.id??null});
   dialog.close();await loadLive();toast('Attendance correction saved.');
  }catch(err){dialog.querySelector('.pairError').textContent=err.message;button.disabled=false;}
 };
 dialog.showModal();
}
