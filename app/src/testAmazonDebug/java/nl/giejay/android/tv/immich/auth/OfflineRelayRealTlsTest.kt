package nl.giejay.android.tv.immich.auth

import kotlinx.serialization.json.*
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import nl.giejay.android.tv.immich.auth.OfflineRelayHttpsClient.Failure
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Actual Python relay and independent Node WebCrypto sender, with normal TLS validation. */
class OfflineRelayRealTlsTest {
    private val dir=File(checkNotNull(System.getenv("IMMICH_RELAY_TLS_FIXTURE")))
    private val cert=File(checkNotNull(System.getenv("IMMICH_RELAY_TLS_CA")))
    private val leaf=File(checkNotNull(System.getenv("IMMICH_RELAY_TLS_LEAF")))
    private val key=File(checkNotNull(System.getenv("IMMICH_RELAY_TLS_KEY")))
    private val python=checkNotNull(System.getenv("IMMICH_RELAY_PYTHON"))
    private val node=checkNotNull(System.getenv("IMMICH_RELAY_NODE"))
    private fun trust(): Pair<javax.net.ssl.SSLSocketFactory,X509TrustManager> {
        val ca=cert.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val ks=KeyStore.getInstance(KeyStore.getDefaultType()).apply {load(null,null);setCertificateEntry("isolated-ca",ca)}
        val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(ks)}
        val manager=tm.trustManagers.single() as X509TrustManager
        return SSLContext.getInstance("TLS").apply{init(null,arrayOf(manager),null)}.socketFactory to manager
    }
    private fun startServer(): Process = ProcessBuilder(python,"-B","-u",File(dir,"tls_relay.py").path,leaf.path,key.path)
        .redirectError(File("/dev/null")).start()
    private fun line(p:Process,reader:java.io.BufferedReader):String {
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(12)
        while(!reader.ready() && p.isAlive && System.nanoTime()<deadline) Thread.sleep(20)
        check(reader.ready()){"fixture subprocess response missing"}
        return checkNotNull(reader.readLine())
    }
    private fun stop(p:Process) {
        try{p.outputStream.close()}catch(_:Exception){}
        if(!p.waitFor(5,TimeUnit.SECONDS)){p.destroyForcibly();p.waitFor(5,TimeUnit.SECONDS)}
    }
    private fun withRelay(block:(String)->Unit) {
        val server=startServer()
        val reader=server.inputStream.bufferedReader()
        try{
            val origin=line(server,reader)
            check(origin.matches(Regex("https://127\\.0\\.0\\.1:[0-9]+/")))
            block(origin)
            server.outputStream.close()
            assertTrue(server.waitFor(5,TimeUnit.SECONDS))
            assertEquals(0,server.exitValue())
            val report=Json.parseToJsonElement(checkNotNull(reader.readLine())).jsonObject
            assertEquals(true,report.getValue("stopped").jsonPrimitive.boolean)
            assertEquals(0,report.getValue("remaining_sessions").jsonPrimitive.int)
        }finally{stop(server);reader.close()}
    }
    private inner class Phone:AutoCloseable {
        private val process=ProcessBuilder(node,File(dir,"phone.mjs").path).apply{
            environment()["NODE_EXTRA_CA_CERTS"]=cert.path
            environment().remove("NODE_TLS_REJECT_UNAUTHORIZED")
            redirectError(File("/dev/null"))
        }.start()
        private val reader=process.inputStream.bufferedReader()
        private val writer=process.outputStream.bufferedWriter()
        fun op(name:String,vararg fields:Pair<String,JsonElement>):JsonObject {
            val message=buildJsonObject{put("op",name);for((k,v) in fields)put(k,v)}
            writer.write(message.toString());writer.newLine();writer.flush()
            val out=Json.parseToJsonElement(line(process,reader)).jsonObject
            assertFalse("sender failed",out.containsKey("error"))
            return out
        }
        override fun close(){
            try {writer.write("{\"op\":\"close\"}");writer.newLine();writer.flush()}catch(_:Exception){}
            try {writer.close()}catch(_:Exception){}
            stop(process);reader.close()
        }
    }
    private fun begin(phone:Phone,origin:String,offer:String,token:String,submit:Boolean):String {
        val result=phone.op("start","origin" to JsonPrimitive(origin),"offer" to JsonPrimitive(offer),"token" to JsonPrimitive(token),"submit" to JsonPrimitive(submit))
        assertTrue(result.getValue("ready").jsonPrimitive.boolean)
        return result.getValue("code").jsonPrimitive.content.also{assertTrue(it.matches(Regex("[0-9]{6}")))}
    }
    private fun roundTrip(cancelMode:Int)=withRelay { origin ->
        val session=OfflineHpkeWireSession.create{System.nanoTime()/1_000_000L}
        val offer=checkNotNull(session.offer())
        val id=offer.split('.')[1]
        val c=OfflineRelayHttpsClient(origin,id,trust())
        try {
            val registration=c.register()
            assertEquals(201,registration.status);assertNull(registration.failure)
            val phoneToken=checkNotNull(registration.payload)
            assertTrue(phoneToken.matches(Regex("[0-9a-f]{64}")))
            assertEquals(204,c.poll().status)
            Phone().use { phone ->
                val code=begin(phone,origin,offer,phoneToken,cancelMode!=1)
                assertEquals(404,phone.op("phonePoll").getValue("status").jsonPrimitive.int)
                assertEquals("waiting",phone.op("receipt").getValue("result").jsonPrimitive.content)
                if(cancelMode==1){
                    assertTrue(phone.op("cancel").getValue("accepted").jsonPrimitive.boolean)
                    val cancel=checkNotNull(c.poll().payload)
                    val ack=checkNotNull(session.cancelRemote(cancel))
                    assertEquals(202,c.acknowledge(ack).status)
                    assertEquals("authenticated",phone.op("ack").getValue("result").jsonPrimitive.content)
                    assertEquals(State.CANCELLED,session.state())
                    assertNull(session.receipt())
                } else {
                    val wire=checkNotNull(c.poll().payload)
                    assertTrue(wire.startsWith("E:"))
                    assertFalse(wire.contains(offer.substringAfterLast(".")))
                    assertEquals(code,session.receive(wire.substring(2)))
                    assertNull(session.receipt())
                    if(cancelMode==2){
                        assertTrue(phone.op("cancel").getValue("accepted").jsonPrimitive.boolean)
                        val ack=checkNotNull(session.cancelRemote(checkNotNull(c.poll().payload)))
                        assertEquals(202,c.acknowledge(ack).status)
                        assertEquals("authenticated",phone.op("ack").getValue("result").jsonPrimitive.content)
                        assertEquals(State.CANCELLED,session.confirmLocal(code))
                    }else{
                        assertEquals(State.COMMITTED,session.confirmLocal(code))
                    }
                    val receipt=checkNotNull(session.receipt())
                    assertEquals(202,c.publishReceipt(receipt).status)
                    assertEquals(202,c.publishReceipt(receipt).status)
                    assertEquals(if(cancelMode==2)"CANCELLED" else "COMMITTED",phone.op("receipt").getValue("result").jsonPrimitive.content)
                }
                assertEquals(204,c.poll().status)
                assertEquals(204,c.closeRemote().status)
                assertEquals("unknown",phone.op("receipt").getValue("result").jsonPrimitive.content)
            }
        }finally{c.dispose();session.dispose()}
    }
    @Test fun actualRelayCommit()=roundTrip(0)
    @Test fun actualRelayCancelBeforeDelivery()=roundTrip(1)
    @Test fun actualRelayCancelAfterDelivery()=roundTrip(2)
    @Test fun actualRelayUntrustedCertificateRejected()=withRelay{origin->
        val c=OfflineRelayHttpsClient(origin,"1".repeat(32))
        try{assertEquals(Failure.TLS,c.register().failure)}finally{c.dispose()}
    }
    @Test fun actualRelayWrongHostnameRejected()=withRelay{origin->
        val c=OfflineRelayHttpsClient(origin.replace("127.0.0.1","localhost"),"1".repeat(32),trust())
        try{assertEquals(Failure.TLS,c.register().failure)}finally{c.dispose()}
    }
}
