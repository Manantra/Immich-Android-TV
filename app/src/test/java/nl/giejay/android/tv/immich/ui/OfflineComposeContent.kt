package nl.giejay.android.tv.immich.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/** Fixture-only rendering: use existing image placeholders, never load remote media. */
internal fun ComposeContentTestRule.setOfflineContent(content: @Composable () -> Unit) {
    setContent {
        CompositionLocalProvider(LocalInspectionMode provides true) { content() }
    }
}
