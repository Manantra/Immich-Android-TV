package nl.giejay.android.tv.immich.security

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineNavigationInstrumentedTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val automation = ins.uiAutomation
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.contains(text,true)==true || node.contentDescription?.toString()?.contains(text,true)==true) return node
        for (i in 0 until node.childCount) find(node.getChild(i),text)?.let { return it }
        return null
    }
    private fun await(text: String): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime()+15000
        while(SystemClock.elapsedRealtime()<deadline) {
            find(automation.rootInActiveWindow,text)?.let { return it }
            SystemClock.sleep(200)
        }
        error("Missing UI element: $text")
    }
    @Test fun openSignInAndReturn() {
        val ctx=ins.targetContext
        val intent=checkNotNull(ctx.packageManager.getLeanbackLaunchIntentForPackage(ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        val button=await("Continue")
        var clickable: AccessibilityNodeInfo?=button
        while(clickable!=null && !clickable.isClickable) clickable=clickable.parent
        assertTrue(checkNotNull(clickable).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await("API key")
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("Continue")
    }
}
