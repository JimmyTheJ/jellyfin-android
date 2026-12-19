package org.jellyfin.mobile.remote

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.mobile.ui.utils.AppTheme
import org.koin.android.ext.android.inject

class RemoteActivity : AppCompatActivity() {
    private val controller: RemoteSessionController by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ComposeView(this).apply {
            setContent { AppTheme { RemoteScreen(controller, ::finish) } }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    controller.refresh()
                    delay(2_000)
                }
            }
        }
    }
}
