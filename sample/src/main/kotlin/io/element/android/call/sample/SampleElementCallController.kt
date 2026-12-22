/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.sample

import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallController
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallFailure
import io.element.android.call.api.ElementCallPreferences
import io.element.android.call.api.ElementCallRoomMember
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
import io.element.android.call.api.rtc.MatrixRtcTileRoster
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.api.rtc.MatrixRtcVideoFrame
import io.element.android.call.test.ElementCallTestPattern
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.matrix.rtc.reactionCatalog
import timber.log.Timber
import kotlin.time.Duration

/**
 * A controller with no call behind it, whose controls nevertheless do what they say.
 *
 * `FakeElementCallController` in `call/test` only records; a harness needs mute to mute, the camera to
 * come on, minimize to minimize and hang up to end, so a layout can be walked through by hand. The
 * snapshot is the whole truth here, edited in place, and the video is [ElementCallTestPattern] frames
 * through the same `videoFrames` lambda the product passes.
 */
class SampleElementCallController(
    private val scope: CoroutineScope,
) : ElementCallController {
    private val _state = MutableStateFlow<ElementCallSnapshot?>(null)
    override val state: StateFlow<ElementCallSnapshot?> = _state.asStateFlow()

    // The same rule as the real controller, so picture-in-picture behaves the same way from the sample.
    override val shouldEnterPictureInPicture: StateFlow<Boolean> = _state
        .map { it != null && it.isMaximized }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _isInPictureInPicture = MutableStateFlow(false)
    override val isInPictureInPicture: StateFlow<Boolean> = _isInPictureInPicture.asStateFlow()

    private val patterns = mutableMapOf<Pair<String, MatrixRtcStreamKind>, Flow<MatrixRtcVideoFrame>>()

    /** Our camera is upright in the stage's orientation, as a real one is, so our own pattern follows it. */
    private val isStageLandscape = MutableStateFlow(false)

    fun setStageLandscape(isLandscape: Boolean) {
        isStageLandscape.value = isLandscape
    }

    /** Open a fixture as the running call, replacing whatever was running. */
    fun start(snapshot: ElementCallSnapshot) {
        _state.value = snapshot
    }

    override fun setInPictureInPicture(isInPictureInPicture: Boolean) {
        _isInPictureInPicture.value = isInPictureInPicture
        if (!isInPictureInPicture && _state.value != null) setMaximized(true)
    }

    private val _pictureInPictureSource = MutableStateFlow<ElementCallWindowRect?>(null)
    override val pictureInPictureSource: StateFlow<ElementCallWindowRect?> = _pictureInPictureSource.asStateFlow()

    // Frozen in the window, as the real controller does, so the sample's window keeps its shape.
    override fun setPictureInPictureSource(source: ElementCallWindowRect?) {
        if (!_isInPictureInPicture.value) _pictureInPictureSource.value = source
    }

    private val _pictureInPictureEntry = MutableStateFlow<ElementCallWindowRect?>(null)
    override val pictureInPictureEntry: StateFlow<ElementCallWindowRect?> = _pictureInPictureEntry.asStateFlow()

    override fun setPictureInPictureEntry(entry: ElementCallWindowRect?) {
        _pictureInPictureEntry.value = entry
    }

    override fun startCall(callData: ElementCallData) {
        if (_state.value != null) return
        _state.value = ElementCallSnapshot(callData = callData, connection = ElementCallConnection.RequestingPermission)
    }

    /** The fixtures open connected; the lobby's are live calls on the real controller. */
    override fun join() = Unit

    override fun setCallScreenVisible(visible: Boolean) = Unit

    override val ownCameraFrames: Flow<MatrixRtcVideoFrame> get() = videoFrames(OWN_MEMBER, MatrixRtcStreamKind.CAMERA)

    override fun setMicrophonePermissionGranted(granted: Boolean) = update {
        it.copy(
            isMicrophonePermissionGranted = granted,
            connection = when {
                !granted -> ElementCallConnection.Failed(ElementCallFailure.MicrophoneRefused)
                it.connection == ElementCallConnection.RequestingPermission -> ElementCallConnection.Connected
                else -> it.connection
            },
        )
    }

    override fun setCameraPermissionGranted(granted: Boolean) {
        update { it.copy(isCameraPermissionGranted = granted) }
        if (granted) setCameraEnabled(true)
    }

    override fun setMicrophoneMuted(muted: Boolean) = update {
        it.copy(isMicrophoneMuted = muted, ownTile = it.ownTile?.copy(isMicrophoneMuted = muted))
    }

    override fun setCameraEnabled(enabled: Boolean) = update {
        it.copy(isCameraEnabled = enabled, ownTile = it.ownTile?.copy(hasVideo = enabled))
    }

    override fun switchCamera() = update { it.copy(isFrontCamera = !it.isFrontCamera) }

    override fun setOnHold(onHold: Boolean) = update { it.copy(isOnHold = onHold) }

    override fun setAudioTestToneEnabled(enabled: Boolean) = update { it.copy(isAudioTestToneEnabled = enabled) }

    override fun selectAudioDevice(device: CallAudioDevice) = update { it.copy(selectedAudioDevice = device) }

    override fun setMaximized(maximized: Boolean) = update { it.copy(isMaximized = maximized) }

    override fun toggleTileStats() = update { it.copy(isTileStatsVisible = !it.isTileStatsVisible) }

    /** The roster as the scenario gave it, so turning Low bandwidth mode off brings its cameras back. */
    private var givenRoster: MatrixRtcTileRoster? = null
    private var cameraToRestore = false

    override fun setLowBandwidthMode(enabled: Boolean) {
        val current = _state.value ?: return
        if (current.isLowBandwidthMode == enabled) return
        if (enabled) {
            cameraToRestore = current.isCameraEnabled
            givenRoster = current.roster
            update { it.copy(isLowBandwidthMode = true, isScreenSharing = false, roster = it.roster.withCamerasOff()) }
            setCameraEnabled(false)
        } else {
            update { it.copy(isLowBandwidthMode = false, roster = givenRoster ?: it.roster) }
            if (cameraToRestore) setCameraEnabled(true)
        }
    }

    override val isDeveloperModeEnabled = true
    override val preferences = MutableStateFlow(ElementCallPreferences.DEFAULT)
    private val sentReactions = MutableSharedFlow<MatrixRtcReaction>(extraBufferCapacity = 8)

    // Only ours: a fixture has no room, so what we send comes back as it would from the core.
    override val reactions: Flow<MatrixRtcReaction> = sentReactions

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

    // A fixture has no core to ask: a plausible device's list.
    override val videoCodecs = listOf(MatrixRtcVideoCodec.AUTO, MatrixRtcVideoCodec.VP8, MatrixRtcVideoCodec.H264, MatrixRtcVideoCodec.VP9)

    override fun setSoundEffectsVolume(volume: Float) {
        preferences.value = preferences.value.copy(soundEffectsVolume = volume)
    }

    override fun playSoundEffectsVolumeSample() = Unit

    /**
     * One pattern per stream, stable for the life of the controller, as the real controller's flows are.
     * Bob's and Erin's cameras are portrait and everything else landscape, as on iOS (feature-hq
     * `harness/fixtures.md`), so both aspects are on the stage at once. Ours follows the stage.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun videoFrames(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> =
        patterns.getOrPut(memberId to kind) {
            when {
                kind == MatrixRtcStreamKind.CAMERA && memberId == OWN_MEMBER -> {
                    val portrait = ElementCallTestPattern.portrait()
                    val landscape = ElementCallTestPattern.landscape()
                    isStageLandscape.flatMapLatest { if (it) landscape.frames() else portrait.frames() }
                }
                kind == MatrixRtcStreamKind.CAMERA && memberId in PORTRAIT_MEMBERS -> ElementCallTestPattern.portrait().frames()
                else -> ElementCallTestPattern.landscape().frames()
            }
        }

    override fun setScreenShareEnabled(token: MatrixRtcScreenCaptureToken?) = update { it.copy(isScreenSharing = token != null) }

    override fun setComposedTiles(tileIds: Set<MatrixRtcTileId>) {
        // Nothing to poll: the harness has no transport.
    }

    /** The core's roster as a scenario states it: the order whole, detail as given. Names come from the user ids. */
    fun setRoster(roster: MatrixRtcTileRoster) {
        update { snapshot ->
            val members = roster.order.associate { ref ->
                ref.userId to ElementCallRoomMember(
                    ref.userId,
                    displayName = ref.userId.value.substringAfter('@').substringBefore(':').replaceFirstChar(Char::uppercase),
                    avatarUrl = null,
                )
            }
            givenRoster = roster
            val next = snapshot.copy(
                roster = if (snapshot.isLowBandwidthMode) roster.withCamerasOff() else roster,
                memberCount = roster.order.map { it.id.memberId }.distinct().size + 1,
                roomMembers = (snapshot.roomMembers + members).toImmutableMap(),
            )
            // Our hand stays last in the queue as the remote ones come and go.
            if (next.ownTile?.handRaisedAtMs != null) next.withOwnHand(raised = true) else next
        }
    }

    /** A scenario's `me ^`: what the core publishes, so no round trip. */
    fun setOwnHandRaised(raised: Boolean) = update { it.withOwnHand(raised) }

    fun currentRoster(): MatrixRtcTileRoster = _state.value?.roster ?: MatrixRtcTileRoster.EMPTY

    override fun setDetailWindow(window: MatrixRtcDetailWindow) {
        // The fixtures carry detail for everything; logged so the window a layout asks for can be read off.
        Timber.d("Sample: detail window $window")
    }

    override fun setRankingThreshold(tiles: Int) {
        // The fixtures list their rosters in the order the scenarios mean, which is already join order.
        Timber.d("Sample: ranking threshold $tiles")
    }

    override fun setVideoConstraints(memberId: String, kind: MatrixRtcStreamKind, constraints: MatrixRtcVideoConstraints) {
        // Logged rather than acted on: there is no encoder to tell, but seeing the sizes tiles ask for is
        // exactly what the harness is for.
        Timber.d("Sample: $memberId/$kind wants $constraints")
    }

    /** Shown at once, as the core shows a request on our tile. */
    override fun setHandRaised(raised: Boolean) {
        if (_state.value?.ownTile == null) return
        update { it.withOwnHand(raised) }
    }

    override fun clearHandRequestFailure() = update { it.copy(handRequestFailure = null) }

    override val reactionCatalogue: List<MatrixRtcReactionKind> by lazy {
        reactionCatalog().map { MatrixRtcReactionKind(name = it.name, emoji = it.emoji) }
    }

    private var nextReactionId = 0L

    override fun sendReaction(kind: MatrixRtcReactionKind) {
        val own = _state.value?.ownTile ?: return
        Timber.d("Sample: reaction ${kind.name}")
        // As the real controller: nothing shows with reactions hidden (043 R6).
        if (!preferences.value.showsReactions) return
        sentReactions.tryEmit(
            MatrixRtcReaction(id = ++nextReactionId, memberId = own.id.memberId, userId = own.userId, emoji = kind.emoji, spread = Duration.ZERO)
        )
    }

    /** The fixtures script the homeserver's reach themselves. */
    override fun reportConnectivity(isOnline: Boolean) = Unit

    override fun hangUp() {
        _state.value = null
    }

    /** Ours goes to the back of the queue; when it comes down, the hands after it move up one (009 R6). */
    private fun ElementCallSnapshot.withOwnHand(raised: Boolean): ElementCallSnapshot {
        val own = ownTile ?: return this
        val remotes = roster.detail.values
        val ownPosition = own.handRaisedPosition
        val newOwn = if (raised) {
            own.copy(handRaisedAtMs = 1L, handRaisedPosition = 1 + remotes.count { it.handRaisedPosition != null })
        } else {
            own.copy(handRaisedAtMs = null, handRaisedPosition = null)
        }
        val detail = if (!raised && ownPosition != null) {
            roster.detail.mapValues { (_, tile) ->
                val position = tile.handRaisedPosition
                if (position != null && position > ownPosition) tile.copy(handRaisedPosition = position - 1) else tile
            }
        } else {
            roster.detail
        }
        return copy(ownTile = newOwn, roster = roster.copy(detail = detail))
    }

    private fun update(block: (ElementCallSnapshot) -> ElementCallSnapshot) {
        _state.update { it?.let(block) }
    }

    private companion object {
        val PORTRAIT_MEMBERS = setOf(SampleFixture.memberIdOf("Bob"), SampleFixture.memberIdOf("Erin"))
        val OWN_MEMBER = SampleFixture.memberIdOf("Alice")
    }
}
