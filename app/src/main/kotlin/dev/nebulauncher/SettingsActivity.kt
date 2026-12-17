package dev.nebulauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.ui.settings.SettingsPage
import dev.nebulauncher.ui.settings.SettingsPages

class SettingsActivity : InstantActivity() {
    private val stack = mutableStateListOf<SettingsPage>()

    override fun create(savedInstanceState: Bundle?) {
        // Android brings this back on its own after it ended the process.
        runtime.start()
        // Android ends the process when a permission is turned off on its page: back from it, the same screens show.
        val saved = savedInstanceState?.getStringArrayList(STATE_STACK)?.mapNotNull { name -> SettingsPage.entries.firstOrNull { it.name == name } }
        if (saved.isNullOrEmpty()) {
            open(intent)
        } else {
            stack += saved
        }
        setInstantContent {
            SettingsPages(runtime, stack, onClose = ::closeInstantly)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_STACK, ArrayList(stack.map { it.name }))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        val page = intent.getStringExtra(EXTRA_PAGE)?.let { name -> SettingsPage.entries.firstOrNull { it.name == name } } ?: SettingsPage.Settings
        if (page == SettingsPage.Settings && stack.firstOrNull() == SettingsPage.Settings) return
        stack.clear()
        stack += page
    }

    companion object {
        private const val EXTRA_PAGE = "page"
        private const val STATE_STACK = "stack"

        fun intent(
            context: Context,
            page: SettingsPage,
        ): Intent =
            Intent(context, SettingsActivity::class.java)
                .putExtra(EXTRA_PAGE, page.name)
    }
}
