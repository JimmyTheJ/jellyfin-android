package org.jellyfin.mobile.player.ui

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.RadioGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatRadioButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.databinding.DialogEpisodeQueueBinding
import org.jellyfin.mobile.player.queue.QueueManager
import org.jellyfin.mobile.player.source.getPlaybackName
import java.text.NumberFormat
import java.util.UUID

internal class EpisodeQueueDialog(
    context: Context,
    private val scope: CoroutineScope,
    private val queue: QueueManager,
    onPresetSelected: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    private val builder = AlertDialog.Builder(context)
    private val dialogContext = builder.context
    private val binding = DialogEpisodeQueueBinding.inflate(LayoutInflater.from(dialogContext))
    private val rows = object : ArrayAdapter<String>(dialogContext, android.R.layout.simple_list_item_1) {
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false
    }
    private val titles = mutableMapOf<UUID, String>()
    private val presetIds = mutableMapOf<Int?, Int>()
    private var renderedIds = emptyList<UUID>()
    private var titleJob: Job? = null

    private val dialog = builder
        .setTitle(R.string.player_episode_queue_title)
        .setView(binding.root)
        .setPositiveButton(android.R.string.ok, null)
        .create()

    init {
        binding.episodeList.adapter = rows
        with(binding.episodePresets) {
            val numberFormat = NumberFormat.getIntegerInstance()
            val presets = listOf(null, 1, 2, 3, 4, 5)
            presets.forEach { preset ->
                val button = AppCompatRadioButton(dialogContext).apply {
                    id = View.generateViewId()
                    buttonDrawable = null
                    gravity = Gravity.CENTER
                    minWidth = (48 * resources.displayMetrics.density).toInt()
                    minHeight = minWidth
                    setPadding(minWidth / 6, 0, minWidth / 6, 0)
                    setBackgroundResource(R.drawable.episode_preset_background)
                    text = preset?.let { numberFormat.format(it) } ?: context.getString(R.string.player_episode_queue_default)
                    setOnClickListener { onPresetSelected(preset) }
                }
                addView(button, RadioGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                presetIds[preset] = button.id
            }
        }
        dialog.setOnDismissListener {
            titleJob?.cancel()
            onDismiss()
        }
    }

    fun show() = dialog.show()

    fun dismiss() = dialog.dismiss()

    fun render(autoPlayEnabled: Boolean) {
        presetIds[queue.episodeSession.remainingEpisodes]?.let(binding.episodePresets::check)
        val ids = queue.plannedQueue(autoPlayEnabled)
        if (renderedIds == ids) return
        renderedIds = ids

        val source = queue.getCurrentMediaSourceOrNull()
        val unavailable = dialogContext.getString(R.string.player_episode_queue_unknown)
        source?.let { titles[it.itemId] = it.getName(dialogContext).ifBlank { unavailable } }
        val missing = ids.distinct().filterNot(titles::containsKey)

        titleJob?.cancel()
        val loading = dialogContext.getString(R.string.player_episode_queue_loading)
        updateRows(ids, loading)
        titleJob = scope.launch {
            for (batch in missing.chunked(25)) {
                val items = queue.getQueueItems(batch).associateBy { it.id }
                batch.forEach { id ->
                    titles[id] = items[id]?.getPlaybackName(dialogContext) ?: unavailable
                }
                updateRows(ids, loading)
            }
        }
    }

    private fun updateRows(ids: List<UUID>, placeholder: String) {
        rows.setNotifyOnChange(false)
        rows.clear()
        rows.addAll(ids.mapIndexed { index, id ->
            val title = titles[id] ?: placeholder
            if (index == 0) dialogContext.getString(R.string.player_episode_queue_now_playing, title) else title
        })
        rows.notifyDataSetChanged()
    }
}
