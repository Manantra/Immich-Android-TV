// OFFLINE experimental wire format. Public/synthetic fixtures only.
import {CipherSuite,KEM_DHKEM_P256_HKDF_SHA256,KDF_HKDF_SHA256,AEAD_AES_128_GCM} from "./browser-lib/index.js";
const suite=new CipherSuite(KEM_DHKEM_P256_HKDF_SHA256,KDF_HKDF_SHA256,AEAD_AES_128_GCM);
const text=s=>new TextEncoder().encode(s);
const hex=a=>Array.from(a,x=>x.toString(16).padStart(2,"0")).join("");
function unhex(s){if(!/^(?:[0-9a-f]{2})+$/.test(s))throw Error("Invalid hex");return Uint8Array.from(s.match(/../g),x=>parseInt(x,16))}
function parseOffer(offer){
 if(typeof offer!=="string"||offer.length!==234||!/^IMTV2\.[0-9a-f]{32}\.04[0-9a-f]{128}\.[0-9a-f]{64}$/.test(offer))throw Error("Invalid offer");
 const [,id,pub,secret]=offer.split(".");return {id,pub:unhex(pub),psk:unhex(secret)};
}
const info=id=>text("immich-tv-hpke-wire-v2|"+id);
const aad=id=>text("immich-tv-hpke-envelope-v2|"+id);
const label=text("immich-tv-hpke-confirm-v2");
// RFC 5869 HKDF, independent role keys bound to ID and recipient public key.
async function derive(root,id,pub,role){
 const k=await crypto.subtle.importKey("raw",root,"HKDF",false,["deriveBits"]);
 return new Uint8Array(await crypto.subtle.deriveBits({name:"HKDF",hash:"SHA-256",salt:unhex(id),info:text("immich-tv-hpke-key-v2|"+role+"|"+id+"|"+hex(pub))},k,256));
}
async function mac(psk,msg){const k=await crypto.subtle.importKey("raw",psk,{name:"HMAC",hash:"SHA-256"},false,["sign"]);return hex(new Uint8Array(await crypto.subtle.sign("HMAC",k,text(msg))))}
async function code(ctx){const a=await ctx.Export(label,32);try{return String(new DataView(a.buffer,a.byteOffset,a.byteLength).getUint32(0)%1000000).padStart(6,"0")}finally{a.fill(0)}}
async function sealFixture(offer,plain){
 const {id,pub,psk}=parseOffer(offer);
 const data=text(plain);
 let key;
 try{
  if(data.length<1||data.length>2049)throw Error("Invalid payload size");
  key=await derive(psk,id,pub,"hpke-psk");
  const {ctx,encapsulatedSecret}=await suite.SetupSender(await suite.DeserializePublicKey(pub),{info:info(id),psk:key,pskId:unhex(id)});
  const envelope=["IMTV2",id,hex(encapsulatedSecret),hex(await ctx.Seal(data,aad(id)))].join(".");
  const receiptKey=await ctx.Export(text("immich-tv-hpke-terminal-receipt-v2"),32);
  try {
   const hash=hex(new Uint8Array(await crypto.subtle.digest("SHA-256",text(envelope))));
   const k=await crypto.subtle.importKey("raw",receiptKey,{name:"HMAC",hash:"SHA-256"},false,["verify"]);
   const verifyReceipt=async value=>{
    if(typeof value!=="string"||value.length>240)return null;
    const fields=value.split(".");
    if(fields.length!==5||fields[0]!=="IMTV2R"||fields[1]!==id||fields[2]!==hash||
       !["COMMITTED","REJECTED","STORAGE_FAILED","CANCELLED"].includes(fields[3])||!/^[0-9a-f]{64}$/.test(fields[4]))return null;
    return await crypto.subtle.verify("HMAC",k,unhex(fields[4]),text("immich-tv-hpke-terminal-receipt-v2|"+id+"|"+hash+"|"+fields[3]))?fields[3]:null;
   };
   return {envelope,code:await code(ctx),verifyReceipt};
  }finally{receiptKey.fill(0)}
 }finally{key?.fill(0);psk.fill(0);data.fill(0)}
}
export async function seal(offer,host,key){
 if(host!=="https://fixture.invalid"||key!=="synthetic-only")throw Error("Synthetic fixtures only");
 return sealFixture(offer,host+"\n"+key);
}
export async function cancel(offer){
 const {id,pub,psk}=parseOffer(offer);
 let c,a;
 try{
  c=await derive(psk,id,pub,"cancel-request");
  a=await derive(psk,id,pub,"cancel-ack");
  return {request:"IMTV2C."+id+"."+await mac(c,"immich-tv-hpke-cancel-v2|"+id+"|"+hex(pub)),ack:"IMTV2A."+id+"."+await mac(a,"immich-tv-hpke-cancel-ack-v2|"+id+"|"+hex(pub))}
 }finally{c?.fill(0);a?.fill(0);psk.fill(0)}
}
