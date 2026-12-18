package nl.giejay.android.tv.immich.auth

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import nl.giejay.android.tv.immich.security.AmazonCredentialStore
import nl.giejay.android.tv.immich.security.AmazonBoundApiKeyCipher
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

@RunWith(AndroidJUnit4::class)
class AccountFixtureInstrumentedTest {
 @Test fun realVerifierAndEncryptedStore() {
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
  val dir=File(context.cacheDir,"immich-account-fixture-qa")
  val port=File(dir,"port").readText().trim().toInt()
  val ca=File(dir,"ca.pem").inputStream().use{CertificateFactory.getInstance("X.509").generateCertificate(it)}
  val ks=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null,null);setCertificateEntry("fixture",ca)}
  val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(ks)}
  val manager=tm.trustManagers.single() as X509TrustManager
  val trust=SSLContext.getInstance("TLS").apply{init(null,arrayOf(manager),null)}.socketFactory to manager
  val prefs=context.getSharedPreferences("immich_account_fixture_only",0)
  assertTrue(prefs.all.isEmpty())
  val store=AmazonCredentialStore(prefs,"host","key",resetSelectionKeys=setOf("selection"))
  val epoch=AmazonAccountEpoch()
  val pool=Executors.newSingleThreadExecutor()
  fun publish(name:String,data:String){
   val tmp=File(dir,"$name.tmp");tmp.writeText(data);check(tmp.renameTo(File(dir,name)))
  }
  fun wait(name:String){
   val f=File(dir,name);val deadline=SystemClock.elapsedRealtime()+25_000
   while(!f.isFile && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50)
   assertTrue("fixture control missing",f.isFile);assertEquals("go",f.readText());assertTrue(f.delete())
  }
  fun binding()=OfflineFixtureAccountBinding(port,trust,store,epoch,SystemClock::elapsedRealtime)
  fun pending(b:OfflineFixtureAccountBinding):String{
   val (wire,code)=simulateWireSender(checkNotNull(b.session.offer()))
   assertEquals(code,b.session.receive(wire));assertNull(b.session.receipt());return code
  }
  try{
   assertTrue(prefs.edit().putStringSet("selection",setOf("synthetic-album")).commit())
   for(mode in listOf("ok","unauthorized","forbidden","invalid","redirect","oversize","slow","stale")){
    val b=binding()
    try{
     val previous=prefs.all.toMap()
     val code=pending(b)
     assertEquals(previous,prefs.all)
     publish("mode",mode);wait("ready")
     val result=if(mode=="slow" || mode=="stale"){
      val f=pool.submit<State>{b.session.confirmLocal(code)}
      wait("verifying")
      if(mode=="slow"){
       val start=SystemClock.elapsedRealtime()
       assertTrue(b.cancelLocal())
       val state=f.get(2,TimeUnit.SECONDS)
       assertTrue(SystemClock.elapsedRealtime()-start<2000)
       state
      }else{
       // New account intent supersedes the verified but uncommitted old ticket.
       epoch.reserve()
       f.get(8,TimeUnit.SECONDS)
      }
     }else b.session.confirmLocal(code)
     val expected=when(mode){"ok"->State.COMMITTED;"slow"->State.CANCELLED;"stale"->State.REJECTED;else->State.REJECTED}
     assertEquals(expected,result)
     assertEquals(expected.name,checkNotNull(b.session.receipt()).split(".")[3])
     if(mode=="ok"){
      assertEquals(OfflineFixtureAccountBinding.HOST,prefs.getString("host",""))
      val encrypted=checkNotNull(prefs.getString("key",null))
      assertTrue(AmazonBoundApiKeyCipher.isBound(encrypted))
      assertFalse(encrypted.contains(OfflineFixtureAccountBinding.KEY))
      assertEquals(OfflineFixtureAccountBinding.KEY,AmazonBoundApiKeyCipher.decrypt(OfflineFixtureAccountBinding.HOST,encrypted))
      assertFalse(prefs.contains("selection"))
      assertTrue(store.sessionGuard(OfflineFixtureAccountBinding.HOST,OfflineFixtureAccountBinding.KEY)())
     }else assertEquals(previous,prefs.all)
     publish("result",mode+":PASS");wait("next")
    }finally{b.dispose()}
   }
   val guard=store.sessionGuard(OfflineFixtureAccountBinding.HOST,OfflineFixtureAccountBinding.KEY)
   assertTrue(guard());assertTrue(store.clear());assertFalse(guard())
   assertEquals("",prefs.getString("key",null))
   assertTrue(prefs.edit().clear().commit())
   publish("complete","PASS");wait("done")
  }finally{pool.shutdownNow();prefs.edit().clear().commit();check(dir.deleteRecursively())}
 }
}
