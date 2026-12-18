package nl.giejay.android.tv.immich.auth

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom

@RunWith(AndroidJUnit4::class)
class ReceiptRelayInstrumentedTest {
 @Test fun receiptRoundTrips() {
  assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
  val dir=File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"immich-hpke-receipt-qa-20261214")
  assertTrue(dir.mkdir())
  fun publish(name:String,data:String) {
   val tmp=File(dir,"$name.tmp");tmp.writeText(data,Charsets.US_ASCII)
   check(tmp.renameTo(File(dir,name)))
  }
  fun read(name:String):List<String> {
   val f=File(dir,name);val deadline=SystemClock.elapsedRealtime()+55_000L
   while(!f.isFile && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50)
   assertTrue(f.isFile && f.length() in 1..9000)
   return f.readLines(Charsets.US_ASCII).also{assertTrue(f.delete())}
  }
  try {
   for(i in 1..5) {
    val rng=SecureRandom();val id=ByteArray(16).also(rng::nextBytes);val root=ByteArray(32).also(rng::nextBytes)
    val suite=HPKE(HPKE.mode_psk,HPKE.kem_P256_SHA256,HPKE.kdf_HKDF_SHA256,HPKE.aead_AES_GCM128)
    var saves=0
    val s=try { OfflineHpkeWireSession(Hex.toHexString(id),root,suite.generatePrivateKey(),SystemClock::elapsedRealtime,
     {_,_->if(i==2) LoginVerification.INVALID_INPUT else LoginVerification.ACCEPTED},
     {_,_->saves++;i!=3}) } finally {root.fill(0)}
    try {
     publish("offer-$i",checkNotNull(s.offer()))
     val (wire,code)=read("delivery-$i").also{assertEquals(2,it.size)}
     assertTrue(File(dir,"offer-$i").delete())
     assertEquals(code,s.receive(wire));assertNull(s.receipt())
     publish("pending-$i","PASS")
     assertEquals("go",read("continue-$i").single())
     val expected=when(i){2->State.REJECTED;3->State.STORAGE_FAILED;4->State.CANCELLED;else->State.COMMITTED}
     if(i==4)assertTrue(s.cancelLocal()) else assertEquals(expected,s.confirmLocal(code))
     assertEquals(expected,s.state())
     assertEquals(if(i==2||i==4)0 else 1,saves)
     publish("receipt-$i",checkNotNull(s.receipt()))
     publish("result-$i","PASS")
    }finally{s.cancelLocal()}
   }
   assertEquals("done",read("host-done").single())
  }finally{check(dir.deleteRecursively())}
 }
}
