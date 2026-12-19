package org.jellyfin.mobile.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayCommand
import org.jellyfin.sdk.model.api.SessionInfoDto
import java.util.UUID

@Composable
fun RemoteExtendedControls(target: SessionInfoDto, connected: Boolean, audioMode: String?, controller: RemoteSessionController) {
    val scope = rememberCoroutineScope()
    var dialog by remember(target.id) { mutableStateOf<String?>(null) }
    val commands = target.supportedCommands.orEmpty()
    val playing = target.nowPlayingItem
    val streams = playing?.mediaStreams.orEmpty().ifEmpty {
        playing?.mediaSources?.find { it.id == target.playState?.mediaSourceId }?.mediaStreams.orEmpty()
    }
    if (playing != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (GeneralCommandType.SET_AUDIO_STREAM_INDEX in commands) {
                OutlinedButton(onClick = { dialog = "audio" }, enabled = connected) { Text(stringResource(R.string.remote_audio)) }
            }
            if (GeneralCommandType.SET_SUBTITLE_STREAM_INDEX in commands) {
                OutlinedButton(onClick = { dialog = "subtitles" }, enabled = connected) { Text(stringResource(R.string.remote_subtitles)) }
            }
            OutlinedButton(onClick = { dialog = "queue" }, enabled = connected) { Text(stringResource(R.string.remote_queue)) }
        }
        if (audioMode != null) {
            OutlinedButton(onClick = { dialog = "normalization" }, enabled = connected) {
                Text(stringResource(R.string.remote_audio_mode, audioModeLabel(audioMode)))
            }
        }
    }
    Button(onClick = { dialog = "library" }, enabled = connected) { Text(stringResource(R.string.remote_browse_library)) }
    when (dialog) {
        "audio", "subtitles" -> {
            val audio = dialog == "audio"
            val type = if (audio) MediaStreamType.AUDIO else MediaStreamType.SUBTITLE
            val selected = if (audio) target.playState?.audioStreamIndex else target.playState?.subtitleStreamIndex ?: -1
            val tracks = streams.filter { it.type == type }.map { it.index to (it.displayTitle ?: it.language ?: it.codec ?: it.index.toString()) }
            val choices = if (audio) tracks else listOf(-1 to stringResource(R.string.remote_off)) + tracks
            RemoteChoices(stringResource(if (audio) R.string.remote_audio else R.string.remote_subtitles), choices, selected, { dialog = null }) { index ->
                dialog = null
                scope.launch { controller.general(if (audio) GeneralCommandType.SET_AUDIO_STREAM_INDEX else GeneralCommandType.SET_SUBTITLE_STREAM_INDEX, mapOf("Index" to index.toString())) }
            }
        }
        "normalization" -> RemoteChoices(
            stringResource(R.string.remote_audio), listOf("Off", "Light", "TvMovies", "Night").map { it to audioModeLabel(it) },
            audioMode, { dialog = null },
        ) { mode ->
            dialog = null
            scope.launch { controller.audioNormalization(mode) }
        }
        "queue" -> RemoteQueueDialog(target, controller, { dialog = null })
        "library" -> RemoteLibraryDialog(controller, target, { dialog = null })
    }
}

@Composable
private fun audioModeLabel(mode: String): String = stringResource(when (mode) {
    "Light" -> R.string.audio_normalization_light
    "TvMovies" -> R.string.audio_normalization_tv_movies
    "Night" -> R.string.audio_normalization_night_mode
    else -> R.string.remote_off
})

@Composable
private fun <T> RemoteChoices(title: String, choices: List<Pair<T, String>>, selected: T?, dismiss: () -> Unit, choose: (T) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        if (choices.isEmpty()) Text(stringResource(R.string.remote_no_tracks))
        else LazyColumn(Modifier.heightIn(max = 400.dp)) {
            itemsIndexed(choices) { _, (value, label) ->
                Row(Modifier.fillMaxWidth().clickable { choose(value) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected == value, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text(label)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.remote_close)) } })
}

@Composable
private fun RemoteQueueDialog(target: SessionInfoDto, controller: RemoteSessionController, dismiss: () -> Unit) {
    val queue = target.nowPlayingQueue.orEmpty()
    val scope = rememberCoroutineScope()
    var titles by remember { mutableStateOf<Map<UUID, String>>(emptyMap()) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(queue) {
        try { titles = controller.queueItems(queue.map { it.id }).associate { it.id to it.name.orEmpty() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.remote_queue)) }, text = {
        Column {
            if (error) Text(stringResource(R.string.remote_connection_error))
            if (queue.isEmpty()) Text(stringResource(R.string.remote_queue_empty))
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                itemsIndexed(queue) { index, item ->
                    val current = item.playlistItemId == target.playlistItemId || (target.playlistItemId == null && item.id == target.nowPlayingItem?.id)
                    TextButton(onClick = {
                        scope.launch {
                            controller.play(queue.map { it.id }, startIndex = index)
                            dismiss()
                        }
                    }) { Text((if (current) "▶  " else "${index + 1}.  ") + (titles[item.id] ?: item.id.toString())) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.remote_close)) } })
}

@Composable
private fun RemoteLibraryDialog(controller: RemoteSessionController, target: SessionInfoDto, dismiss: () -> Unit) {
    var search by remember { mutableStateOf("") }
    var parents by remember { mutableStateOf<List<BaseItemDto>>(emptyList()) }
    var results by remember { mutableStateOf<List<BaseItemDto>>(emptyList()) }
    var error by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(search, parents) {
        results = emptyList()
        loading = true
        error = false
        if (search.isNotBlank()) delay(300)
        try {
            results = controller.browse(parents.lastOrNull()?.id, search, 0)
            more = results.size == 50
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
        finally { loading = false }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(parents.lastOrNull()?.name ?: stringResource(R.string.remote_browse_library)) }, text = {
        Column {
            OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text(stringResource(R.string.remote_search)) }, singleLine = true)
            if (parents.isNotEmpty() && search.isBlank()) TextButton(onClick = { parents = parents.dropLast(1) }) { Text(stringResource(R.string.remote_back)) }
            if (error) Text(stringResource(R.string.remote_connection_error))
            if (loading) CircularProgressIndicator()
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                itemsIndexed(results) { _, item ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(item.name.orEmpty(), style = MaterialTheme.typography.subtitle1)
                        val folder = item.isFolder == true
                        if (folder) TextButton(onClick = {
                            parents = parents + item
                            search = ""
                        }) { Text(stringResource(R.string.remote_open)) }
                        else {
                            Row {
                                TextButton(onClick = {
                                    scope.launch {
                                        controller.play(listOf(item.id))
                                        dismiss()
                                    }
                                }) { Text(stringResource(R.string.remote_play)) }
                                if (target.nowPlayingItem != null) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            controller.play(listOf(item.id), PlayCommand.PLAY_NEXT)
                                            dismiss()
                                        }
                                    }) { Text(stringResource(R.string.remote_play_next)) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            controller.play(listOf(item.id), PlayCommand.PLAY_LAST)
                                            dismiss()
                                        }
                                    }) { Text(stringResource(R.string.remote_add_to_queue)) }
                                }
                            }
                        }
                    }
                }
                if (more) item {
                    TextButton(enabled = !loading, onClick = {
                        val requestedSearch = search
                        val requestedParents = parents
                        scope.launch {
                            loading = true
                            try {
                                val next = controller.browse(requestedParents.lastOrNull()?.id, requestedSearch, results.size)
                                if (search == requestedSearch && parents == requestedParents) {
                                    results = results + next
                                    more = next.size == 50
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { error = true }
                            finally { loading = false }
                        }
                    }) { Text(stringResource(R.string.remote_more)) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.remote_close)) } })
}
