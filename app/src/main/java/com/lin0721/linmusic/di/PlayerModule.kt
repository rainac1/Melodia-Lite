package com.lin0721.linmusic.di

import com.lin0721.linmusic.core.dlna.AndroidDlnaMulticastHook
import com.lin0721.linmusic.core.dlna.AndroidDlnaStreamOpener
import com.lin0721.linmusic.core.dlna.DlnaCastManager
import com.lin0721.linmusic.core.lanlink.LanLinkSyncState
import com.lin0721.linmusic.core.lanlink.PlaybackTarget
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.lin0721.linmusic.core.offline.CachedAudioIndex
import com.lin0721.linmusic.core.player.AndroidCachedAudioIndex
import com.lin0721.linmusic.core.player.PlaybackController
import com.lin0721.linmusic.core.player.PlaybackTrackMeta
import com.lin0721.linmusic.core.player.PlatformPlaybackRouter
import com.lin0721.linmusic.core.player.PlayerManager
import com.lin0721.linmusic.core.player.PlayerPageRequests
import com.lin0721.linmusic.core.player.CurrentTrackLike
import com.lin0721.linmusic.core.player.SleepTimerRequests
import com.lin0721.linmusic.core.player.ExternalInterruptionResumeController
import com.lin0721.linmusic.core.player.ffmpeg.FfmpegComponentManager
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.songquality.SongQualityCache
import com.lin0721.linmusic.core.songquality.warmQueue
import com.lin0721.linmusic.feature.podcast.data.PodcastProgressTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.lin0721.linmusic.core.lanlink.LanLinkAndroidClient
import com.lin0721.linmusic.core.lanlink.LanLinkRemoteCoordinator
import com.lin0721.linmusic.core.lanlink.RoutingPlaybackController
import com.lin0721.linmusic.core.player.AndroidVolumeBridge
import com.lin0721.linmusic.core.player.LanLinkMediaRouteCoordinator
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val playerModule = module {
    single { FfmpegComponentManager(androidContext()) }
    single { ExternalInterruptionResumeController(androidContext(), get()) }
    single {
        PlayerManager(
            androidContext(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            getOrNull(),
            getOrNull(),
            getOrNull(),
            getOrNull()
        ).also { manager ->
            // 随播放器一同创建，进程内常驻记录播客收听进度
            PodcastProgressTracker(manager, get()).start(CoroutineScope(SupervisorJob() + Dispatchers.Default))
        }
    }
    single { AndroidVolumeBridge(androidContext()) }
    single {
        LanLinkRemoteCoordinator(
            localController = get<PlayerManager>(),
            transport = get<LanLinkAndroidClient>(),
            volumeBridge = get<AndroidVolumeBridge>(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            playbackModeStore = get<SettingsPreferences>(),
            autoRemoteAllowed = get<LanLinkAndroidClient>().syncState
                .map { it == LanLinkSyncState.SYNCED }
                .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, false)
        )
    }
    single {
        RoutingPlaybackController(
            localController = get<PlayerManager>(),
            coordinator = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        ).also { controller ->
            getOrNull<SongQualityCache>()?.warmQueue(controller.queue, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        }
    }
    single<PlaybackController> { get<RoutingPlaybackController>() }
    single {
        val coordinator = get<LanLinkRemoteCoordinator>()
        DlnaCastManager(
            streamOpener = AndroidDlnaStreamOpener(androidContext()),
            multicastHook = AndroidDlnaMulticastHook(androidContext()),
            beforeCastStart = {
                if (coordinator.activeTarget.value is PlaybackTarget.Remote) {
                    withContext(Dispatchers.Main.immediate) {
                        coordinator.switchToLocal()
                    }
                }
            }
        ).also { manager ->
            get<PlayerManager>().attachDlnaCastManager(manager)
        }
    }
    single { LanLinkMediaRouteCoordinator(androidContext(), get(), get(), get()) }
    single { SleepTimerRequests() }
    single { PlayerPageRequests() }
    single { CurrentTrackLike(get<PlayerManager>(), get(), get(), get(), get()) }
    // 离线时的可播放判定：已下载 + 播放缓存已完整
    single<CachedAudioIndex> { AndroidCachedAudioIndex(androidContext(), get(), get()) }
}
