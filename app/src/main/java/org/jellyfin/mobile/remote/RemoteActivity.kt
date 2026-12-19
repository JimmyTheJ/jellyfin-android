package org.jellyfin.mobile.remote

import android.os.Bundle
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
                    if (!controller.serviceRunning) controller.refresh()
                    delay(2_000)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                controller.state.map { it.selectedId }.distinctUntilChanged().collect { selected ->
                    val service = Intent(this@RemoteActivity, RemoteControlService::class.java)
                    if (selected != null) ContextCompat.startForegroundService(this@RemoteActivity, service)
                    else stopService(service)
                }
            }
        }
    }
}
