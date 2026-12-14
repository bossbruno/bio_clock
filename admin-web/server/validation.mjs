import { cutoffAfter } from './day-boundary.mjs';
export function validateEvent(x, now = Date.now()) {
 const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
 if(!x || !uuid.test(x.id) || !uuid.test(x.visitId)) throw Error('Invalid event identity.');
 if(typeof x.workerId!=='string'||!x.workerId.trim()||x.workerId.length>100||typeof x.workerName!=='string'||!x.workerName.trim()||x.workerName.length>160)throw Error('Invalid worker details.');
 if(!Number.isSafeInteger(x.arrival)||x.arrival<946684800000||x.arrival>now+300000)throw Error('Check the kiosk clock.');
 if(![1,2].includes(x.revision)||(x.revision===1&&x.departure!==null)||(x.revision===2&&(!Number.isSafeInteger(x.departure)||x.departure<x.arrival||x.departure>now+300000)))throw Error('Invalid attendance times or revision.');
 if(x.autoClockOutMinute!==undefined && (!Number.isInteger(x.autoClockOutMinute)||x.autoClockOutMinute<0||x.autoClockOutMinute>1439))throw Error('Invalid auto clock-out time.');
 if(x.clockOutReason!==undefined && (x.clockOutReason!=='auto'||x.revision!==2||x.departure!==cutoffAfter(x.arrival,x.autoClockOutMinute ?? 0)||x.departure>now))throw Error('Invalid automatic clock-out.');
 // Omit absent metadata to keep hashes of previously uploaded events unchanged.
 return {...(x.autoClockOutMinute===undefined?{}:{autoClockOutMinute:x.autoClockOutMinute}),...(x.clockOutReason===undefined?{}:{clockOutReason:x.clockOutReason}),id:x.id.toLowerCase(),visitId:x.visitId.toLowerCase(),workerId:x.workerId.trim().toUpperCase(),workerName:x.workerName.trim(),arrival:x.arrival,departure:x.departure,revision:x.revision};
}
export async function digest(value){return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(value))),b=>b.toString(16).padStart(2,'0')).join('');}

export function validateWorker(x) {
 const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
 if(!x || x.type!=='worker' || !uuid.test(x.id))throw Error('Invalid worker event identity.');
 for(const [key,max] of [['workerId',100],['workerName',160],['department',100],['location',100]]) {
  if(typeof x[key]!=='string'||!x[key].trim()||x[key].length>max)throw Error('Invalid worker '+key+'.');
 }
 return {id:x.id.toLowerCase(),type:'worker',workerId:x.workerId.trim().toUpperCase(),workerName:x.workerName.trim(),department:x.department.trim(),location:x.location.trim()};
}
