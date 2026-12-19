package org.jellyfin.mobile.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.jellyfin.sdk.model.api.SessionInfoDto
import java.util.Locale

@Composable
fun RemoteScreen(controller: RemoteSessionController, close: () -> Unit) {
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val target = state.target
    Scaffold(modifier = Modifier.systemBarsPadding(), topBar = {
        TopAppBar(title = { Text(stringResource(R.string.remote_title)) }, navigationIcon = {
            TextButton(onClick = close) { Text(stringResource(R.string.remote_back)) }
        })
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box {
                OutlinedButton(onClick = { expanded = true }, enabled = state.connected) {
                    Text(target?.deviceName ?: stringResource(R.string.remote_choose_device))
                }
                DropdownMenu(expanded, { expanded = false }) {
                    state.sessions.forEach { session ->
                        DropdownMenuItem(onClick = {
                            controller.select(session.id)
                            expanded = false
                        }) {
                            Column {
                                Text(session.deviceName.orEmpty())
                                Text(session.client.orEmpty(), style = MaterialTheme.typography.caption)
                                session.nowPlayingItem?.name?.let { Text(it, style = MaterialTheme.typography.caption) }
                            }
                        }
                    }
                }
            }
            if (state.loading) CircularProgressIndicator()
            if (state.error) Text(stringResource(R.string.remote_connection_error), color = MaterialTheme.colors.error)
            if (state.needsLogin) Text(stringResource(R.string.remote_login_required))
            else if (!state.loading && state.sessions.isEmpty()) Text(stringResource(R.string.remote_no_devices))
            if (state.selectedId != null && target == null) Text(stringResource(R.string.remote_device_unavailable))
            if (target != null) {
                RemotePlayback(target, state.connected, controller)
                RemoteExtendedControls(target, state.connected, state.audioModes[target.id], controller)
            } else if (!state.loading && state.sessions.isNotEmpty()) {
                Text(stringResource(R.string.remote_select_help), textAlign = TextAlign.Center)
            }
            if (state.selectedId != null) OutlinedButton(onClick = { controller.select(null) }) { Text(stringResource(R.string.remote_disconnect)) }
            TextButton(onClick = { scope.launch { controller.refresh() } }) { Text(stringResource(R.string.remote_refresh)) }
        }
    }
}

@Composable
private fun RemotePlayback(target: SessionInfoDto, connected: Boolean, controller: RemoteSessionController) {
    val item = target.nowPlayingItem
    val play = target.playState
    val scope = rememberCoroutineScope()
    if (item == null || play == null) {
        Text(stringResource(R.string.remote_idle))
        return
    }
    controller.imageUrl(item)?.let { image ->
        AsyncImage(
            model = image, contentDescription = null,
            modifier = Modifier.fillMaxWidth().height(144.dp), contentScale = ContentScale.Fit,
        )
    }
    Text(item.seriesName ?: item.name.orEmpty(), style = MaterialTheme.typography.h5, textAlign = TextAlign.Center)
    if (item.seriesName != null) Text(item.name.orEmpty(), textAlign = TextAlign.Center)
    val total = item.runTimeTicks ?: 0L
    val position = (play.positionTicks ?: 0L).coerceAtLeast(0).let { if (total > 0) it.coerceAtMost(total) else it }
    var seeking by remember(target.id, item.id) { mutableStateOf<Float?>(null) }
    if (total > 0L) {
        Slider(
            value = seeking ?: (position.toDouble() / total).toFloat(),
            onValueChange = { seeking = it },
            onValueChangeFinished = {
                val ticks = ((seeking ?: 0f) * total.toDouble()).toLong()
                seeking = null
                scope.launch { controller.playback(PlaystateCommand.SEEK, ticks) }
            },
            enabled = connected && play.canSeek,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(remoteTime(seeking?.let { (it * total).toLong() } ?: position))
            Text(remoteTime(total))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(enabled = connected && play.canSeek, onClick = {
            scope.launch { controller.playback(PlaystateCommand.SEEK, (position - 100_000_000L).coerceAtLeast(0)) }
        }) { Text("−10s") }
        Button(enabled = connected, onClick = {
            scope.launch { controller.playback(if (play.isPaused) PlaystateCommand.UNPAUSE else PlaystateCommand.PAUSE) }
        }) { Text(stringResource(if (play.isPaused) R.string.remote_play else R.string.remote_pause)) }
        OutlinedButton(enabled = connected && play.canSeek && total > 0, onClick = {
            scope.launch { controller.playback(PlaystateCommand.SEEK, (position + 300_000_000L).coerceAtMost(total)) }
        }) { Text("+30s") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = connected, onClick = { scope.launch { controller.playback(PlaystateCommand.PREVIOUS_TRACK) } }) {
            Text(stringResource(R.string.remote_previous))
        }
        OutlinedButton(enabled = connected, onClick = { scope.launch { controller.playback(PlaystateCommand.STOP) } }) {
            Text(stringResource(R.string.remote_stop))
        }
        OutlinedButton(enabled = connected, onClick = { scope.launch { controller.playback(PlaystateCommand.NEXT_TRACK) } }) {
            Text(stringResource(R.string.remote_next))
        }
    }
    val volume = play.volumeLevel
    val commands = target.supportedCommands.orEmpty()
    if (volume != null && GeneralCommandType.SET_VOLUME in commands) {
        var changing by remember(target.id) { mutableStateOf<Float?>(null) }
        Text(stringResource(R.string.remote_volume, (changing ?: volume.toFloat()).toInt()))
        Slider(
            value = changing ?: volume.toFloat().coerceIn(0f, 100f), valueRange = 0f..100f,
            onValueChange = { changing = it }, enabled = connected,
            onValueChangeFinished = {
                val value = changing?.toInt() ?: volume
                changing = null
                scope.launch { controller.general(GeneralCommandType.SET_VOLUME, mapOf("Volume" to value.toString())) }
            },
        )
    }
    if (GeneralCommandType.TOGGLE_MUTE in commands || (GeneralCommandType.MUTE in commands && GeneralCommandType.UNMUTE in commands)) {
        OutlinedButton(enabled = connected, onClick = {
            val command = if (GeneralCommandType.TOGGLE_MUTE in commands) GeneralCommandType.TOGGLE_MUTE
            else if (play.isMuted) GeneralCommandType.UNMUTE else GeneralCommandType.MUTE
            scope.launch { controller.general(command) }
        }) { Text(stringResource(if (play.isMuted) R.string.remote_unmute else R.string.remote_mute)) }
    }
}

private fun remoteTime(ticks: Long): String {
    val seconds = ticks / 10_000_000
    return if (seconds >= 3600) String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
}
