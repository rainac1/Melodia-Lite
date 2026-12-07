package com.lin0721.linmusic.core.widget

import android.content.Context
import androidx.glance.GlanceId
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.player.CurrentTrackLike
import com.lin0721.linmusic.core.player.NowPlaying
import com.lin0721.linmusic.core.player.PlaybackController
import com.lin0721.linmusic.core.player.PlayerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "WidgetUpdateCoordinator"
private const val PLAYBACK_COVER_PX = 320
// 合并切歌瞬间的连续状态变化
private const val SETTLE_MS = 150L

// 随播放服务存活，把播放状态推给桌面小组件
class WidgetUpdateCoordinator(
    private val context: Context,
    private val controller: PlaybackController,
    private val playerManager: PlayerManager,
    private val currentTrackLike: CurrentTrackLike,
    private val covers: WidgetCoverStore
) {
    // 服务销毁后的收尾推送仍需存活
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val widgetChanges = MutableStateFlow(0)
    private var runningJob: Job? = null
    private var latestPlayback: PlaybackSnapshot? = null
    // 新封面取色完成前沿用上一首的颜色
    private var lastTone: WidgetTone? = null

    fun start(parent: CoroutineScope) {
        runningJob?.cancel()
        runningJob = parent.launch {
            launch { guard("播放状态刷新") { observePlayback() } }
        }
    }

    fun stop() {
        val running = runningJob ?: return
        running.cancel()
        runningJob = null
        val playback = latestPlayback?.copy(isPlaying = false)
        latestPlayback = null
        scope.launch {
            playback?.let { PlaybackWidget().publishSnapshot(context, it) }
        }
    }

    fun onWidgetsChanged() {
        widgetChanges.update { it + 1 }
    }

    // 新会话先按当前状态补齐，服务未运行时回落到上次播放记录
    suspend fun seedPlayback(context: Context, id: GlanceId): PlaybackSnapshot = withContext(Dispatchers.Main.immediate) {
        var seeded = PlaybackSnapshot()
        guard("补齐播放状态") {
            val initialLatest = latestPlayback
            val snapshot = initialLatest
                ?: controller.nowPlaying.value?.let(::currentPlayback)
                ?: restoredPlayback()
            val resolved = withArtwork(snapshot)
            val currentLatest = latestPlayback
            val currentMediaId = controller.nowPlaying.value?.mediaId
            // 挂起加载期间若已有新推送或已切歌，避免用旧曲目回写覆盖
            seeded = when {
                currentLatest != null && currentLatest !== initialLatest -> currentLatest
                currentMediaId != null && snapshot.mediaId.isNotEmpty() && currentMediaId != snapshot.mediaId -> {
                    currentLatest ?: currentPlayback(controller.nowPlaying.value!!)
                }
                else -> {
                    writeSnapshot(context, id, resolved)
                    resolved
                }
            }
        }
        seeded
    }

    suspend fun previewPlayback(): PlaybackSnapshot = withContext(Dispatchers.Main.immediate) {
        val snapshot = latestPlayback ?: restoredPlayback()
        if (snapshot.hasTrack) {
            withArtwork(snapshot)
        } else {
            val system = AppI18n.current.system
            PlaybackSnapshot(title = system.widgetPreviewTrackTitle, artist = system.widgetPreviewSongArtist)
        }
    }

    private suspend fun observePlayback() {
        val liked = combine(
            currentTrackLike.liked,
            controller.nowPlaying,
            controller.currentQueueItem
        ) { snapshot, track, item ->
            snapshot.isLiked(track?.songId ?: -1L, item)
        }.distinctUntilChanged()
        combine(
            controller.nowPlaying,
            controller.isPlaying,
            controller.duration,
            liked,
            widgetChanges
        ) { track, _, _, isLiked, _ ->
            track to isLiked
        }.collectLatest { (track, isLiked) ->
            if (!isWidgetPlaced(context, PlaybackWidgetReceiver::class.java)) {
                latestPlayback = null
                return@collectLatest
            }
            delay(SETTLE_MS)
            val snapshot = track
                ?.let { currentPlayback(it).copy(liked = isLiked) }
                ?: restoredPlayback()
            publishPlayback(snapshot)
            val resolved = withArtwork(snapshot)
            if (resolved != snapshot) publishPlayback(resolved)
        }
    }

    private suspend fun publishPlayback(snapshot: PlaybackSnapshot) {
        latestPlayback = snapshot
        lastTone = snapshot.tone
        PlaybackWidget().publishSnapshot(context, snapshot)
    }

    private suspend fun withArtwork(snapshot: PlaybackSnapshot): PlaybackSnapshot = snapshot.copy(
        coverPath = snapshot.coverPath ?: covers.load(snapshot.coverUrl, PLAYBACK_COVER_PX),
        tone = loadTone(context, snapshot.mediaId, snapshot.coverUrl)
    )

    private fun currentPlayback(track: NowPlaying): PlaybackSnapshot {
        val coverUrl = track.artworkUri.orEmpty()
        return PlaybackSnapshot(
            mediaId = track.mediaId,
            title = track.title,
            artist = track.artist,
            coverUrl = coverUrl,
            coverPath = covers.cachedPath(coverUrl, PLAYBACK_COVER_PX),
            isPlaying = controller.isPlaying.value,
            positionMs = controller.currentPosition.value,
            durationMs = controller.duration.value,
            tone = cachedTone(track.mediaId) ?: lastTone ?: FallbackWidgetTone
        )
    }

    private suspend fun restoredPlayback(): PlaybackSnapshot {
        val last = playerManager.loadLastTrack() ?: return PlaybackSnapshot()
        val mediaId = last.songId.toString()
        return PlaybackSnapshot(
            mediaId = mediaId,
            title = last.title,
            artist = last.artist,
            coverUrl = last.coverUrl,
            coverPath = covers.cachedPath(last.coverUrl, PLAYBACK_COVER_PX),
            positionMs = last.lastPositionMs,
            durationMs = last.durationMs,
            tone = cachedTone(mediaId) ?: lastTone ?: FallbackWidgetTone
        )
    }

    // 小组件刷新异常不能波及播放服务
    private suspend fun guard(label: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e(TAG, "小组件${label}失败", e)
        }
    }
}
