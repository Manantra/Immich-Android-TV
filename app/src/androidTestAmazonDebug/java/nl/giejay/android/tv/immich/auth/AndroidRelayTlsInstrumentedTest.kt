package nl.giejay.android.tv.immich.auth

import android.Manifest
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import nl.giejay.android.tv.immich.auth.OfflineRelayHttpsClient.Failure
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Real Android TLS transport, isolated debug emulator; synthetic fixture only.
 * ADB provides only the loopback socket tunnel, fixture control and public CA.
 * No encrypted relay messages or TV bearer capabilities pass through files.
 */
@RunWith(AndroidJUnit4::class)
class AndroidRelayTlsInstrumentedTest {
 @Test fun androidTlsRoundTrips() {
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
  assertEquals(context.applicationInfo.uid,Process.myUid())
  assertTrue(Process.myUid()>=10000)
  assertEquals(PackageManager.PERMISSION_GRANTED,context.checkSelfPermission(Manifest.permission.INTERNET))
  val dir=File(context.cacheDir,"immich-android-tls-qa-20261214")
  assertTrue(dir.isDirectory)
  val ca=File(dir,"ca.pem").inputStream().use{CertificateFactory.getInstance("X.509").generateCertificate(it)}
  val ks=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null,null);setCertificateEntry("fixture-ca",ca)}
  val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(ks)}
  val manager=tm.trustManagers.single() as X509TrustManager
  val trust=SSLContext.getInstance("TLS").apply{init(null,arrayOf(manager),null)}.socketFactory to manager
  val ports=File(dir,"ports").readLines().map{it.toInt()}
  assertEquals(3,ports.size);assertEquals(3,ports.toSet().size)
  assertTrue(ports.all{it in 1024..65535})
  fun publish(name:String,data:String){
   val tmp=File(dir,"$name.tmp");tmp.writeText(data,Charsets.US_ASCII)
   check(tmp.renameTo(File(dir,name)))
  }
  fun read(name:String):String{
   val f=File(dir,name);val deadline=SystemClock.elapsedRealtime()+30_000L
   while(!f.isFile && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50)
   assertTrue("Fixture control message missing",f.isFile && f.length() in 1..16)
   return f.readText(Charsets.US_ASCII).also{assertTrue(f.delete())}
  }
  try{
   val origin="https://127.0.0.1:${ports[0]}/"
   val untrusted=OfflineRelayHttpsClient(origin,"1".repeat(32))
   try{assertEquals(Failure.TLS,untrusted.register().failure)}finally{untrusted.dispose()}
   val mismatch=OfflineRelayHttpsClient("https://localhost:${ports[0]}/","2".repeat(32),trust)
   try{assertEquals(Failure.TLS,mismatch.register().failure)}finally{mismatch.dispose()}
   assertThrows(IllegalArgumentException::class.java){
    OfflineRelayHttpsClient("https://example.invalid:8443/","1".repeat(32),trust)
   }
   publish("negative","PASS")
   for(i in 0..2){
    val s=OfflineHpkeWireSession.create(SystemClock::elapsedRealtime)
    val offer=checkNotNull(s.offer());val id=offer.split('.')[1]
    val c=OfflineRelayHttpsClient("https://127.0.0.1:${ports[i]}/",id,trust)
    try{
     val registration=c.register()
     assertEquals(201,registration.status);assertNull(registration.failure)
     val phone=checkNotNull(registration.payload)
     assertTrue(phone.matches(Regex("[0-9a-f]{64}")))
     assertEquals(204,c.poll().status)
     publish("offer-$i",offer+"&phone="+phone)
     assertEquals("go",read("deliver-$i"))
     val response=c.poll();assertEquals(200,response.status)
     val wire=checkNotNull(response.payload)
     if(i==1){
      val ack=checkNotNull(s.cancelRemote(wire))
      assertEquals(202,c.acknowledge(ack).status)
      assertEquals(State.CANCELLED,s.state());assertNull(s.receipt())
     }else{
      assertTrue(wire.startsWith("E:"))
      val code=checkNotNull(s.receive(wire.substring(2)))
      assertNull(s.receipt());publish("code-$i",code)
      assertEquals("go",read("confirm-$i"))
      if(i==2){
       val ack=checkNotNull(s.cancelRemote(checkNotNull(c.poll().payload)))
       assertEquals(202,c.acknowledge(ack).status)
       assertEquals(State.CANCELLED,s.confirmLocal(code))
      }else assertEquals(State.COMMITTED,s.confirmLocal(code))
      val receipt=checkNotNull(s.receipt())
      assertEquals(202,c.publishReceipt(receipt).status)
      assertEquals(202,c.publishReceipt(receipt).status)
     }
     assertEquals(204,c.poll().status)
     publish("terminal-$i","PASS")
     assertEquals("go",read("close-$i"))
     assertEquals(204,c.closeRemote().status)
     assertEquals(Failure.CLOSED,c.poll().failure)
     publish("closed-$i","PASS")
    }finally{c.dispose();s.dispose()}
   }
   assertEquals("done",read("host-done"))
  }finally{check(dir.deleteRecursively())}
 }
}
