package nl.giejay.android.tv.immich.auth

import android.content.Intent
import android.os.SystemClock
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Only in test APK. Normal TV UI, no exported receiver or network permission. */
@RunWith(AndroidJUnit4::class)
class ScreenQrBrowserInstrumentedTest {
 @Test fun decodedScreenToBrowserToSameView() {
  assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
  val ins=InstrumentationRegistry.getInstrumentation()
  val context=ins.targetContext
  val dir=File(context.cacheDir,"immich-hpke-screen-qr-qa-20261214")
  assertTrue(dir.mkdir())
  var activity: FragmentActivity?=null
  fun publish(name:String,data:String) {
   val tmp=File(dir,"$name.tmp");tmp.writeText(data,Charsets.US_ASCII)
   check(tmp.renameTo(File(dir,name)))
  }
  fun read(name:String):String {
   val f=File(dir,name);val deadline=SystemClock.elapsedRealtime()+55_000L
   while(!f.isFile && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50)
   assertTrue("Fixture message missing",f.isFile && f.length() in 1..4300)
   return f.readText(Charsets.US_ASCII).also{assertTrue(f.delete())}
  }
  fun find(list:List<Fragment>):OfflinePhonePreviewFragment? {
   for(f in list){
    if(f is OfflinePhonePreviewFragment && f.isResumed)return f
    find(f.childFragmentManager.fragments)?.let{return it}
   }
   return null
  }
  try {
   activity=ins.startActivitySync(Intent(Intent.ACTION_MAIN).setClassName(context.packageName,
    "nl.giejay.android.tv.immich.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FragmentActivity
   publish("ready","PASS")
   assertEquals("go",read("register"))
   var target:OfflinePhonePreviewFragment?=null
   var sid:String?=null
   ins.runOnMainSync {
    target=find(checkNotNull(activity).supportFragmentManager.fragments)
    sid=checkNotNull(target).registrationId()
   }
   publish("registration-id",checkNotNull(sid))
   val registration=read("registration").split(".")
   assertEquals(2,registration.size)
   ins.runOnMainSync {
    check(checkNotNull(target).provisionPhoneToken(registration[0],registration[1]))
   }
   publish("registered","PASS")
   val wire=read("delivery")
   ins.runOnMainSync {
    check(checkNotNull(target).acceptSyntheticEnvelope(wire))
    check(checkNotNull(target).syntheticReceipt()==null)
   }
   publish("pending","PASS")
   val deadline=SystemClock.elapsedRealtime()+30_000L
   var receipt:String?=null
   while(receipt==null && SystemClock.elapsedRealtime()<deadline){
    ins.runOnMainSync { receipt=target?.syntheticReceipt() }
    if(receipt==null)SystemClock.sleep(100)
   }
   val result=checkNotNull(receipt)
   assertTrue(result.split(".")[3]=="COMMITTED")
   publish("receipt",result)
   assertEquals("done",read("host-done"))
  }finally{
   activity?.let{a->ins.runOnMainSync{a.finish()}}
   check(dir.deleteRecursively())
  }
 }
}
