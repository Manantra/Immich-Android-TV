package nl.giejay.android.tv.immich.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf

/** Register the synthetic host in Robolectric only, before ActivityScenario starts. */
internal class LocalComposeHostRule : TestRule {
    override fun apply(base: Statement, description: org.junit.runner.Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                val component = ComponentName(context, ComponentActivity::class.java)
                val manager = shadowOf(context.packageManager)
                val info = manager.addActivityIfNotPresent(component)
                info.enabled = true
                info.exported = false
                manager.addOrUpdateActivity(info)
                manager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    addCategory(Intent.CATEGORY_DEFAULT)
                })
                check(Intent.makeMainActivity(component).resolveActivity(context.packageManager) != null)
                base.evaluate()
            }
        }
}
