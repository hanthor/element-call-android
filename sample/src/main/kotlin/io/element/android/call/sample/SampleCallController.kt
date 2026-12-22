/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.sample

import android.content.Context
import io.element.android.call.api.ElementCallController
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallPreferences
import io.element.android.call.api.ElementCallSnapshot
import io.element.android.call.api.ElementCallWindowRect
import io.element.android.call.api.audio.CallAudioDevice
import io.element.android.call.api.rtc.MatrixRtcDetailWindow
import io.element.android.call.api.rtc.MatrixRtcMembershipFormat
import io.element.android.call.api.rtc.MatrixRtcReaction
import io.element.android.call.api.rtc.MatrixRtcReactionKind
import io.element.android.call.api.rtc.MatrixRtcScreenCaptureToken
import io.element.android.call.api.rtc.MatrixRtcStreamKind
import io.element.android.call.api.rtc.MatrixRtcTileId
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.api.rtc.MatrixRtcVideoFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A call on the real controller over a scripted core: a ringing or an outage fixture. */
interface SampleLiveCall {
    val controller: ElementCallController

    fun start()

    fun close()
}

/**
 * The one controller the sample's screen and Picture in Picture hold: the [fixtures] controller, or a live
 * call on the real controller while one runs, which hands back to the fixtures once it has ended.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SampleCallController(private val context: Context, private val scope: CoroutineScope) : ElementCallController {
    val fixtures = SampleElementCallController(scope)

    private var live: SampleLiveCall? = null
    private val current = MutableStateFlow<ElementCallController>(fixtures)
    private val target: ElementCallController get() = current.value

    override val state: StateFlow<ElementCallSnapshot?> = current.flatMapLatest { it.state }.stateIn(scope, SharingStarted.Eagerly, null)
    override val shouldEnterPictureInPicture: StateFlow<Boolean> =
        current.flatMapLatest { it.shouldEnterPictureInPicture }.stateIn(scope, SharingStarted.Eagerly, false)

    // Its own rather than the target's through stateIn, so it changes when it is set, as the real controller's does.
    private val pictureInPicture = MutableStateFlow(false)
    override val isInPictureInPicture: StateFlow<Boolean> = pictureInPicture

    /** Open a fixture, ending a live call first. */
    fun start(snapshot: ElementCallSnapshot) {
        endLiveCall()
        fixtures.start(snapshot)
    }

    fun startRinging(fixture: SampleRingingFixture) = startLive(SampleRingingCall(context, scope, fixture))

    fun startOutage(fixture: SampleOutageFixture) = startLive(SampleOutageCall(context, scope, fixture))

    fun startLobby(fixture: SampleLobbyFixture) = startLive(SampleLobbyCall(context, scope, fixture))

    fun startReactions(pace: Duration = 1.seconds) = startLive(SampleReactionsCall(context, scope, pace))

    fun startPermissionProbe() = startLive(SamplePermissionProbeCall(context, scope))

    /** A real call in the lab (`lab/SampleLab.kt`). */
    fun startLab(call: SampleLiveCall) = startLive(call)

    private fun startLive(call: SampleLiveCall) {
        endLiveCall()
        fixtures.hangUp()
        live = call
        current.value = call.controller
        call.start()
        scope.launch {
            // Back to the fixtures once the call has come and gone, sounds included.
            call.controller.state.dropWhile { it == null }.first { it == null }
            if (live === call) endLiveCall()
        }
    }

    fun endLiveCall() {
        val call = live ?: return
        live = null
        current.value = fixtures
        call.controller.hangUp()
        call.close()
    }

    override fun setInPictureInPicture(isInPictureInPicture: Boolean) {
        pictureInPicture.value = isInPictureInPicture
        target.setInPictureInPicture(isInPictureInPicture)
    }

    private val pictureInPictureSourceFlow = MutableStateFlow<ElementCallWindowRect?>(null)
    override val pictureInPictureSource: StateFlow<ElementCallWindowRect?> = pictureInPictureSourceFlow

    // Frozen in the window, as the real controller does, so the window keeps its shape.
    override fun setPictureInPictureSource(source: ElementCallWindowRect?) {
        if (!pictureInPicture.value) pictureInPictureSourceFlow.value = source
    }

    private val pictureInPictureEntryFlow = MutableStateFlow<ElementCallWindowRect?>(null)
    override val pictureInPictureEntry: StateFlow<ElementCallWindowRect?> = pictureInPictureEntryFlow

    override fun setPictureInPictureEntry(entry: ElementCallWindowRect?) {
        pictureInPictureEntryFlow.value = entry
    }
    override fun startCall(callData: ElementCallData) = target.startCall(callData)
    override fun join() = target.join()
    override fun setCallScreenVisible(visible: Boolean) = target.setCallScreenVisible(visible)
    override val ownCameraFrames: Flow<MatrixRtcVideoFrame> = current.flatMapLatest { it.ownCameraFrames }
    override fun setMicrophonePermissionGranted(granted: Boolean) = target.setMicrophonePermissionGranted(granted)
    override fun setCameraPermissionGranted(granted: Boolean) = target.setCameraPermissionGranted(granted)
    override fun setMicrophoneMuted(muted: Boolean) = target.setMicrophoneMuted(muted)
    override fun setCameraEnabled(enabled: Boolean) = target.setCameraEnabled(enabled)
    override fun switchCamera() = target.switchCamera()
    override fun setOnHold(onHold: Boolean) = target.setOnHold(onHold)
    override fun setAudioTestToneEnabled(enabled: Boolean) = target.setAudioTestToneEnabled(enabled)
    override fun selectAudioDevice(device: CallAudioDevice) = target.selectAudioDevice(device)
    override fun setMaximized(maximized: Boolean) = target.setMaximized(maximized)
    override fun toggleTileStats() = target.toggleTileStats()
    override fun setLowBandwidthMode(enabled: Boolean) = target.setLowBandwidthMode(enabled)
    override val isDeveloperModeEnabled: Boolean get() = target.isDeveloperModeEnabled
    override val preferences: StateFlow<ElementCallPreferences> =
        current.flatMapLatest { it.preferences }.stateIn(scope, SharingStarted.Eagerly, ElementCallPreferences.DEFAULT)
    override val reactions: Flow<MatrixRtcReaction> = current.flatMapLatest { it.reactions }
    override fun setShowsReactions(shows: Boolean) = target.setShowsReactions(shows)
    override fun setPlaysReactionSounds(plays: Boolean) = target.setPlaysReactionSounds(plays)
    override fun setMembershipFormat(format: MatrixRtcMembershipFormat) = target.setMembershipFormat(format)
    override fun setVideoCodec(codec: MatrixRtcVideoCodec) = target.setVideoCodec(codec)
    override fun setAllowsLivekitGetToken(allows: Boolean) = target.setAllowsLivekitGetToken(allows)
    override val videoCodecs: List<MatrixRtcVideoCodec> get() = target.videoCodecs
    override fun setSoundEffectsVolume(volume: Float) = target.setSoundEffectsVolume(volume)
    override fun playSoundEffectsVolumeSample() = target.playSoundEffectsVolumeSample()
    override fun videoFrames(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> = target.videoFrames(memberId, kind)
    override fun setScreenShareEnabled(token: MatrixRtcScreenCaptureToken?) = target.setScreenShareEnabled(token)
    override fun setVideoConstraints(memberId: String, kind: MatrixRtcStreamKind, constraints: MatrixRtcVideoConstraints) =
        target.setVideoConstraints(memberId, kind, constraints)
    override fun setComposedTiles(tileIds: Set<MatrixRtcTileId>) = target.setComposedTiles(tileIds)
    override fun setDetailWindow(window: MatrixRtcDetailWindow) = target.setDetailWindow(window)
    override fun setRankingThreshold(tiles: Int) = target.setRankingThreshold(tiles)
    override fun setHandRaised(raised: Boolean) = target.setHandRaised(raised)
    override fun clearHandRequestFailure() = target.clearHandRequestFailure()
    override val reactionCatalogue: List<MatrixRtcReactionKind> get() = target.reactionCatalogue
    override fun sendReaction(kind: MatrixRtcReactionKind) = target.sendReaction(kind)
    override fun reportConnectivity(isOnline: Boolean) = target.reportConnectivity(isOnline)
    override fun hangUp() = target.hangUp()
}
