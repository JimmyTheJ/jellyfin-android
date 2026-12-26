package org.jellyfin.mobile.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.PlaystateCommand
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
            else if (state.connected && state.sessions.isEmpty()) Text(stringResource(R.string.remote_no_devices))
            if (state.connected && state.selectedId != null && target == null) Text(stringResource(R.string.remote_device_unavailable))
            if (target != null) {
                RemotePlayback(target, state.connected, state.volumeLevel, controller)
                RemoteExtendedControls(target, state.connected, target.playState?.audioNormalizationMode, controller)
            } else if (!state.loading && state.sessions.isNotEmpty()) {
                Text(stringResource(R.string.remote_select_help), textAlign = TextAlign.Center)
            }
            if (state.selectedId != null) OutlinedButton(onClick = { controller.select(null) }) { Text(stringResource(R.string.remote_disconnect)) }
            TextButton(onClick = { scope.launch { controller.refresh() } }) { Text(stringResource(R.string.remote_refresh)) }
        }
    }
}

@Composable
private fun RemotePlayback(target: RemoteSession, connected: Boolean, volume: Int?, controller: RemoteSessionController) {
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
    val commands = target.supportedCommands.orEmpty()
    if (volume != null) {
        key(target.id) { RemoteVolumeControls(target, volume, connected, controller) }
    }
    if (GeneralCommandType.TOGGLE_MUTE in commands || (GeneralCommandType.MUTE in commands && GeneralCommandType.UNMUTE in commands)) {
        OutlinedButton(enabled = connected, onClick = {
            val command = if (GeneralCommandType.TOGGLE_MUTE in commands) GeneralCommandType.TOGGLE_MUTE
            else if (play.isMuted) GeneralCommandType.UNMUTE else GeneralCommandType.MUTE
            scope.launch { controller.general(command) }
        }) { Text(stringResource(if (play.isMuted) R.string.remote_unmute else R.string.remote_mute)) }
    }
}

@Composable
private fun RemoteVolumeControls(target: RemoteSession, volume: Int, connected: Boolean, controller: RemoteSessionController) {
    val scope = rememberCoroutineScope()
    val step = controller.volumeStep
    val stepped = target.playState?.supportsVolumeAdjustment == true
    var editing by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(enabled = connected && (stepped || GeneralCommandType.VOLUME_DOWN in target.supportedCommands), onClick = {
            scope.launch { controller.adjustVolume(-1) }
        }) { Text(if (stepped) stringResource(R.string.remote_volume_decrease, step) else "−") }
        OutlinedButton(enabled = connected && GeneralCommandType.SET_VOLUME in target.supportedCommands, onClick = { editing = true }) {
            Text(stringResource(R.string.remote_volume, volume))
        }
        OutlinedButton(enabled = connected && (stepped || GeneralCommandType.VOLUME_UP in target.supportedCommands), onClick = {
            scope.launch { controller.adjustVolume(1) }
        }) { Text(if (stepped) stringResource(R.string.remote_volume_increase, step) else "+") }
    }
    if (editing) {
        VolumeEntryDialog(volume, connected, dismiss = { editing = false }, submit = { value ->
            editing = false
            scope.launch { controller.setVolume(value) }
        })
    }
}

@Composable
private fun VolumeEntryDialog(initialVolume: Int, connected: Boolean, dismiss: () -> Unit, submit: (Int) -> Unit) {
    val initialText = initialVolume.toString()
    var entry by remember { mutableStateOf(TextFieldValue(initialText, TextRange(0, initialText.length))) }
    val value = entry.text.toIntOrNull()?.takeIf { it in 0..100 }
    val focusRequester = remember { FocusRequester() }
    val applyVolume = { if (connected && value != null) submit(value) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.remote_set_volume)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = entry,
                    onValueChange = { if (it.text.length <= 3 && it.text.all(Char::isDigit)) entry = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    label = { Text(stringResource(R.string.remote_volume_percent)) },
                    singleLine = true,
                    isError = entry.text.isNotEmpty() && value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applyVolume() }),
                )
                if (entry.text.isNotEmpty() && value == null) {
                    Text(stringResource(R.string.remote_volume_range), color = MaterialTheme.colors.error)
                }
            }
        },
        confirmButton = { TextButton(enabled = connected && value != null, onClick = applyVolume) { Text(stringResource(R.string.remote_set)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

private fun remoteTime(ticks: Long): String {
    val seconds = ticks / 10_000_000
    return if (seconds >= 3600) String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
}
