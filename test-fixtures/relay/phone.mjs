import {createInterface} from "node:readline";
import {seal,cancel} from "./wire.mjs";
const lines=createInterface({input:process.stdin,crlfDelay:Infinity});
let state=null;
async function post(kind,body=""){
 if(!state)throw Error("no state");
 const r=await fetch(state.origin+"v1/"+kind,{method:"POST",headers:{"Content-Type":"text/plain","X-Pairing-Session":state.id,"Authorization":"Bearer "+state.token},body,redirect:"error",cache:"no-store",credentials:"omit",signal:AbortSignal.timeout(3000)});
 return {status:r.status,body:await r.text()};
}
for await(const line of lines){
 try{
  const x=JSON.parse(line);
  if(x.op==="start"){
   if(state||!/^https:\/\/127\.0\.0\.1:[0-9]+\/$/.test(x.origin)||!/^[0-9a-f]{64}$/.test(x.token))throw Error("invalid fixture");
   const result=await seal(x.offer,"https://fixture.invalid","synthetic-only");
   const c=await cancel(x.offer);
   state={origin:x.origin,id:x.offer.split(".")[1],token:x.token,verify:result.verifyReceipt,cancel:c.request,ack:c.ack};
   if(x.submit){const r=await post("submit","E:"+result.envelope);if(r.status!==202||r.body!=="")throw Error("submit rejected")}
   console.log(JSON.stringify({code:result.code,ready:true}));
  }else if(x.op==="cancel"){
   const r=await post("cancel",state.cancel);console.log(JSON.stringify({accepted:r.status===202&&r.body===""}));
  }else if(x.op==="ack"){
   const r=await post("status");console.log(JSON.stringify({result:r.status===200?(r.body===state.ack?"authenticated":"unverified"):(r.status===204?"waiting":"unknown")}));
  }else if(x.op==="receipt"){
   const r=await post("receipt-status");console.log(JSON.stringify({result:r.status===200?(await state.verify(r.body)||"unverified"):(r.status===204?"waiting":"unknown")}));
  }else if(x.op==="phonePoll"){
   const r=await post("poll");console.log(JSON.stringify({status:r.status}));
  }else if(x.op==="close"){state=null;break}
  else throw Error("unknown op");
 }catch{console.log(JSON.stringify({error:"fixture operation failed"}));process.exitCode=1;break}
}
state=null;
