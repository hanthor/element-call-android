/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.test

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
import io.element.android.call.api.rtc.MatrixRtcStreamRef
import io.element.android.call.api.rtc.MatrixRtcTileId
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.api.rtc.MatrixRtcVideoFrame
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/**
 * A controller that records what it is asked and lets the test write the snapshot.
 *
 * Nothing here reacts: asking to mute does not mute. The behaviour lives in `DefaultElementCallController`
 * and is tested there; what a screen or a sample app built over this fake checks is that the right
 * request left it, and how it draws whatever [state] says.
 */
class FakeElementCallController(
    initialState: ElementCallSnapshot? = null,
    override val isDeveloperModeEnabled: Boolean = true,
    /** What the Developer options sheet offers, Auto first. */
    override val videoCodecs: List<MatrixRtcVideoCodec> = listOf(
        MatrixRtcVideoCodec.AUTO,
        MatrixRtcVideoCodec.VP8,
        MatrixRtcVideoCodec.H264,
        MatrixRtcVideoCodec.VP9,
    ),
) : ElementCallController {
    override val state = MutableStateFlow(initialState)
    override val shouldEnterPictureInPicture = MutableStateFlow(false)
    override val isInPictureInPicture = MutableStateFlow(false)
    override val pictureInPictureSource = MutableStateFlow<ElementCallWindowRect?>(null)
    override val pictureInPictureEntry = MutableStateFlow<ElementCallWindowRect?>(null)

    val startedCalls = mutableListOf<ElementCallData>()
    val microphonePermissionAnswers = mutableListOf<Boolean>()
    val cameraPermissionAnswers = mutableListOf<Boolean>()
    val microphoneMutedCalls = mutableListOf<Boolean>()
    val cameraEnabledCalls = mutableListOf<Boolean>()
    var switchCameraCount = 0
        private set
    val audioTestToneCalls = mutableListOf<Boolean>()
    val selectedAudioDevices = mutableListOf<CallAudioDevice>()
    val maximizedCalls = mutableListOf<Boolean>()
    var toggleTileStatsCount = 0
        private set

    /** Every stream asked for, in order, so a test can see what a screen opened. */
    val videoFramesRequests = mutableListOf<MatrixRtcStreamRef>()

    /** Every share request, in order: a token to start, null to stop. */
    val screenShareTokens = mutableListOf<MatrixRtcScreenCaptureToken?>()
    val videoConstraints = mutableListOf<Pair<MatrixRtcStreamRef, MatrixRtcVideoConstraints>>()
    var hangUpCount = 0
        private set

    /** The stored membership format at each [hangUp], to show what was saved before the call closed. */
    val membershipFormatsAtHangUp = mutableListOf<MatrixRtcMembershipFormat>()
    val handRaisedCalls = mutableListOf<Boolean>()
    var clearHandRequestFailureCount = 0
        private set

    /**
     * One flow per stream, stable for the life of the fake, as the real controller's are: the tile
     * layout keys its collection on the instance, so a fresh flow per call would look like a stream
     * being reopened.
     */
    private val videoFlows = mutableMapOf<MatrixRtcStreamRef, Flow<MatrixRtcVideoFrame>>()

    override fun setInPictureInPicture(isInPictureInPicture: Boolean) {
        this.isInPictureInPicture.value = isInPictureInPicture
    }

    override fun setPictureInPictureSource(source: ElementCallWindowRect?) {
        pictureInPictureSource.value = source
    }

    override fun setPictureInPictureEntry(entry: ElementCallWindowRect?) {
        pictureInPictureEntry.value = entry
    }

    override fun startCall(callData: ElementCallData) {
        startedCalls += callData
    }

    var joinCount = 0
        private set

    override fun join() {
        joinCount++
    }

    /** Every [setCallScreenVisible], in order. */
    val callScreenVisibility = mutableListOf<Boolean>()

    override fun setCallScreenVisible(visible: Boolean) {
        callScreenVisibility += visible
    }

    /** What [ownCameraFrames] carries; one flow for the controller's life, as the real one. */
    val ownCameraFrameSource = MutableSharedFlow<MatrixRtcVideoFrame>(extraBufferCapacity = 1)

    override val ownCameraFrames: Flow<MatrixRtcVideoFrame> = ownCameraFrameSource

    override fun setMicrophonePermissionGranted(granted: Boolean) {
        microphonePermissionAnswers += granted
    }

    override fun setCameraPermissionGranted(granted: Boolean) {
        cameraPermissionAnswers += granted
    }

    override fun setMicrophoneMuted(muted: Boolean) {
        microphoneMutedCalls += muted
    }

    override fun setCameraEnabled(enabled: Boolean) {
        cameraEnabledCalls += enabled
    }

    override fun switchCamera() {
        switchCameraCount++
    }

    /** Every [setOnHold] call, in order. The snapshot is the test's to set. */
    val onHoldCalls = mutableListOf<Boolean>()

    override fun setOnHold(onHold: Boolean) {
        onHoldCalls += onHold
    }

    override fun setAudioTestToneEnabled(enabled: Boolean) {
        audioTestToneCalls += enabled
    }

    override fun selectAudioDevice(device: CallAudioDevice) {
        selectedAudioDevices += device
    }

    override fun setMaximized(maximized: Boolean) {
        maximizedCalls += maximized
    }

    override val preferences = MutableStateFlow(ElementCallPreferences.DEFAULT)

    /** What a test pushes here is what the screen draws, as if each had just finished its spread. */
    override val reactions = MutableSharedFlow<MatrixRtcReaction>(extraBufferCapacity = 64)

    var soundEffectsVolumeSampleCount = 0

    override fun setShowsReactions(shows: Boolean) {
        preferences.value = preferences.value.copy(showsReactions = shows)
    }

    override fun setPlaysReactionSounds(plays: Boolean) {
        preferences.value = preferences.value.copy(playsReactionSounds = plays)
    }

    override fun setMembershipFormat(format: MatrixRtcMembershipFormat) {
        preferences.value = preferences.value.copy(membershipFormat = format)
    }

    override fun setVideoCodec(codec: MatrixRtcVideoCodec) {
        preferences.value = preferences.value.copy(videoCodec = codec)
    }

    override fun setAllowsLivekitGetToken(allows: Boolean) {
        preferences.value = preferences.value.copy(allowsLivekitGetToken = allows)
    }

    override fun setSoundEffectsVolume(volume: Float) {
        preferences.value = preferences.value.copy(soundEffectsVolume = volume)
    }

    override fun playSoundEffectsVolumeSample() {
        soundEffectsVolumeSampleCount++
    }

    override fun toggleTileStats() {
        toggleTileStatsCount++
    }

    /** Every [setLowBandwidthMode] call, in order. The snapshot is the test's to set. */
    val lowBandwidthModeCalls = mutableListOf<Boolean>()

    override fun setLowBandwidthMode(enabled: Boolean) {
        lowBandwidthModeCalls += enabled
    }

    override fun videoFrames(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> {
        val ref = MatrixRtcStreamRef(memberId, kind)
        videoFramesRequests += ref
        return videoFlows.getOrPut(ref) { flow { awaitCancellation() } }
    }

    override fun setScreenShareEnabled(token: MatrixRtcScreenCaptureToken?) {
        screenShareTokens += token
    }

    /** Every set [setComposedTiles] was given, in order. */
    val composedTiles = mutableListOf<Set<MatrixRtcTileId>>()

    override fun setComposedTiles(tileIds: Set<MatrixRtcTileId>) {
        composedTiles += tileIds
    }

    /** Every window [setDetailWindow] was given, in order. */
    val detailWindows = mutableListOf<MatrixRtcDetailWindow>()

    override fun setDetailWindow(window: MatrixRtcDetailWindow) {
        detailWindows += window
    }

    /** Every threshold [setRankingThreshold] was given, in order. */
    val rankingThresholds = mutableListOf<Int>()

    override fun setRankingThreshold(tiles: Int) {
        rankingThresholds += tiles
    }

    override fun setVideoConstraints(memberId: String, kind: MatrixRtcStreamKind, constraints: MatrixRtcVideoConstraints) {
        videoConstraints += MatrixRtcStreamRef(memberId, kind) to constraints
    }

    override fun setHandRaised(raised: Boolean) {
        handRaisedCalls += raised
    }

    override fun clearHandRequestFailure() {
        clearHandRequestFailureCount++
    }

    override var reactionCatalogue: List<MatrixRtcReactionKind> = listOf(MatrixRtcReactionKind(name = "thumbsup", emoji = "👍"))

    /** Every [sendReaction], in order. */
    val sentReactions = mutableListOf<MatrixRtcReactionKind>()

    override fun sendReaction(kind: MatrixRtcReactionKind) {
        sentReactions += kind
    }

    /** Every [reportConnectivity], in order. */
    val connectivityReports = mutableListOf<Boolean>()

    override fun reportConnectivity(isOnline: Boolean) {
        connectivityReports += isOnline
    }

    override fun hangUp() {
        hangUpCount++
        membershipFormatsAtHangUp += preferences.value.membershipFormat
    }
}
