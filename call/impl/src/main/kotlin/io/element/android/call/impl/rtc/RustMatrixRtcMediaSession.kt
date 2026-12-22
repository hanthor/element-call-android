/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl.rtc

import android.content.Context
import io.element.android.call.api.ElementCallDispatchers
import io.element.android.call.api.rtc.MatrixRtcAudioLevel
import io.element.android.call.api.rtc.MatrixRtcCallEvent
import io.element.android.call.api.rtc.MatrixRtcDetailWindow
import io.element.android.call.api.rtc.MatrixRtcFrameEncryptionDiagnostic
import io.element.android.call.api.rtc.MatrixRtcFrameEncryptionState
import io.element.android.call.api.rtc.MatrixRtcInterruptions
import io.element.android.call.api.rtc.MatrixRtcLocalState
import io.element.android.call.api.rtc.MatrixRtcMediaSession
import io.element.android.call.api.rtc.MatrixRtcReceiveStats
import io.element.android.call.api.rtc.MatrixRtcScreenCaptureToken
import io.element.android.call.api.rtc.MatrixRtcStreamKind
import io.element.android.call.api.rtc.MatrixRtcStreamRef
import io.element.android.call.api.rtc.MatrixRtcTileId
import io.element.android.call.api.rtc.MatrixRtcTileKind
import io.element.android.call.api.rtc.MatrixRtcTileRef
import io.element.android.call.api.rtc.MatrixRtcTileRoster
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.api.rtc.MatrixRtcVideoFrame
import io.element.android.call.impl.rtc.media.AudioCapture
import io.element.android.call.impl.rtc.media.AudioFormat
import io.element.android.call.impl.rtc.media.AudioPlayback
import io.element.android.call.impl.rtc.media.ScreenVideoCapture
import io.element.android.call.impl.rtc.media.VideoFormat
import io.element.android.call.impl.util.runCatchingExceptions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rtc.FfiAudioSourceConfig
import org.matrix.rtc.FfiLocalTrack
import org.matrix.rtc.FfiMediaConstraints
import org.matrix.rtc.FfiPublishOptions
import org.matrix.rtc.FfiQualityLimit
import org.matrix.rtc.FfiStreamKind
import org.matrix.rtc.FfiVideoCodecPreference
import org.matrix.rtc.FfiVideoDetail
import org.matrix.rtc.FfiVideoSourceConfig
import org.matrix.rtc.MediaSession
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal class RustMatrixRtcMediaSession(
    override val localMemberId: String,
    private val mediaSession: MediaSession,
    private val callScope: CoroutineScope,
    private val ffiDispatcher: CoroutineDispatcher,
    /** Needed for the screen capture. */
    private val context: Context,
    /** Our camera, already running from the lobby or started here; its owner stops it, not this session (feature-hq 045 R49). */
    private val camera: RustMatrixRtcLocalCamera,
    /**
     * For the remote video flows, which are collected by the UI: without moving them off the
     * collector's thread every decoded frame would be copied on the main one, thirty times a second.
     */
    private val dispatchers: ElementCallDispatchers,
    /** The camera's and every screen share's, fixed for the session (feature-hq 043 C1, C2). The microphone keeps the core's. */
    private val videoCodec: MatrixRtcVideoCodec,
) : MatrixRtcMediaSession {
    private val _events = MutableSharedFlow<MatrixRtcCallEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<MatrixRtcCallEvent> = _events

    private val _isMicrophoneMuted = MutableStateFlow(false)
    override val isMicrophoneMuted: StateFlow<Boolean> = _isMicrophoneMuted

    private val _isAudioTestToneEnabled = MutableStateFlow(false)
    override val isAudioTestToneEnabled: StateFlow<Boolean> = _isAudioTestToneEnabled

    private val _isCameraEnabled = MutableStateFlow(false)
    override val isCameraEnabled: StateFlow<Boolean> = _isCameraEnabled

    override val isFrontCamera: StateFlow<Boolean> = camera.isFrontFacing

    private val _tiles = MutableStateFlow(MatrixRtcTileRoster.EMPTY)
    override val tiles: StateFlow<MatrixRtcTileRoster> = _tiles

    private val _localState = MutableStateFlow<MatrixRtcLocalState?>(null)
    override val localState: StateFlow<MatrixRtcLocalState?> = _localState

    private val _interruptions = MutableStateFlow(MatrixRtcInterruptions.NONE)
    override val interruptions: StateFlow<MatrixRtcInterruptions> = _interruptions

    // From the publication rather than from what we asked for, so a share that ends any other way
    // still reads false. Keeping it true is on us: an OS-level stop has to become an unpublish.
    override val isScreenSharing: StateFlow<Boolean> = _localState
        .map { it?.isScreenSharing == true }
        .stateIn(callScope, SharingStarted.Eagerly, false)

    // What we last asked for, so a second stop - ours racing the projection's own - is a no-op.
    private var isCapturingScreen = false

    /**
     * The flow object for one of a member's video streams, built once. Cheap to keep - a cold flow
     * holds nothing until it is collected - and the identity matters: a Compose effect keyed on the
     * flow would restart, and so reopen the video stream, every time a caller asked again.
     *
     * Keyed by member *and* kind, because a member sharing their screen while their camera is on has
     * two independent video streams. Keyed by member alone, as this was, the second one to be asked
     * for would silently get the first one's frames.
     */
    private val remoteVideoFlows = ConcurrentHashMap<MatrixRtcStreamRef, Flow<MatrixRtcVideoFrame>>()

    /**
     * Our own camera frames come from capture, which is already running and already shared.
     * Everything else is decoded on demand: opening the stream is what makes the core decode at all,
     * so a stream nobody draws costs nothing.
     *
     * The same member and kind always get the same flow instance, so a caller may ask as often as it
     * likes.
     *
     * Our own *screen* is not special-cased and goes down the remote path: we publish it but keep no
     * local copy, because the one person who does not need to be shown their screen is the person
     * sharing it.
     */
    override fun videoFrames(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> =
        if (memberId == localMemberId && kind == MatrixRtcStreamKind.CAMERA) {
            camera.frames
        } else {
            remoteVideoFlows.getOrPut(MatrixRtcStreamRef(memberId, kind)) { remoteVideoFrames(memberId, kind) }
        }

    /** Bumped on each `StreamStarted` of a stream we read, see [reopenStream]. */
    private val trackReplacements = ConcurrentHashMap<MatrixRtcStreamRef, MutableStateFlow<Int>>()

    private fun remoteVideoFrames(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> =
        readFollowingReplacements(trackReplacements.getOrPut(MatrixRtcStreamRef(memberId, kind)) { MutableStateFlow(0) }) {
            readVideoTrack(memberId, kind)
        }
            // `stream.next()` blocks, so the whole producer above belongs off the collector's thread.
            .flowOn(dispatchers.io)
            // Conflated for the same reason capture drops frames: a renderer that falls behind must not
            // become backpressure on the decoder.
            //
            // A Channel rather than `buffer(...)`, and that is not a style choice. A dropped frame is
            // never collected, so nothing downstream can release it - and now that a frame owns native
            // memory, every drop would leak most of a megabyte. Dropping is the *normal* case for a
            // renderer that has fallen behind, so this would be a leak under exactly the conditions that
            // cause it. `buffer(...)` has no undelivered-element hook; `Channel` does, which is the only
            // reason this is spelled out by hand.
            //
            // **The order of these two lines is load-bearing.** Conflation releases each frame as soon as
            // `emit` returns, so nothing downstream of it may buffer: `flowOn` after this put a 64-deep
            // channel between the release and the renderer, so every frame was freed while still queued
            // and the renderer got a dead frame it had to refuse. The core kept decoding at 30fps and
            // about one frame in a hundred reached the screen. Conflating last means `emit` returns only
            // once a subscriber has actually taken the frame.
            .conflateReleasingDropped()

    private fun readVideoTrack(memberId: String, kind: MatrixRtcStreamKind): Flow<MatrixRtcVideoFrame> = flow {
        val stream = withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.videoStream(memberId, kind.map()) }
                .onFailure { Timber.w(it, "MatrixRTC: cannot open $kind video stream for $memberId") }
                .getOrNull()
        } ?: return@flow

        // try/finally rather than `use`, which uniffi also defines on its own Disposable and which
        // resolves ambiguously here. The finally is the point either way: cancelling the collector -
        // a tile leaving the screen - has to close the stream, or the core keeps decoding for nobody.
        try {
            var frameCount = 0L
            while (true) {
                val frame = runCatchingExceptions { stream.next() }
                    .onFailure { Timber.w(it, "MatrixRTC: $kind video stream for $memberId ended") }
                    .getOrNull()
                    ?: break
                // Wrapped where it lies rather than copied out, so the ref stays alive until the
                // frame is released - see `mapZeroCopy`. Nothing closes the ref here any more: doing
                // so would free the very memory being handed downstream.
                val mapped = frame.mapZeroCopy()
                frameCount++
                if (frameCount == 1L || frameCount % FRAMES_PER_VIDEO_LOG == 0L) {
                    Timber.i("MatrixRTC: decoded $frameCount $kind frame(s) from $memberId, ${mapped.width}x${mapped.height}")
                }
                emit(mapped)
            }
        } finally {
            stream.close()
        }
    }

    private val _audioLevels = MutableStateFlow<Map<String, MatrixRtcAudioLevel>>(emptyMap())
    override val audioLevels: StateFlow<Map<String, MatrixRtcAudioLevel>> = _audioLevels

    private val _receiveStats = MutableStateFlow<Map<MatrixRtcStreamRef, MatrixRtcReceiveStats>>(emptyMap())
    override val receiveStats: StateFlow<Map<MatrixRtcStreamRef, MatrixRtcReceiveStats>> = _receiveStats

    /** Last logged frame-encryption state per member, so only transitions are logged. Event pump only. */
    private val lastFrameEncryption = mutableMapOf<String, MatrixRtcFrameEncryptionState>()

    /** Streams the core has answered with no counters, so the "no stats yet" line is said once. */
    private val streamsWithoutStats = mutableSetOf<MatrixRtcStreamRef>()

    /** What the screen composes, see [setComposedTiles]; the stats poll asks about nothing else. */
    private val composedTiles = MutableStateFlow<Set<MatrixRtcTileId>>(emptySet())

    /**
     * Members already reported as publishing no microphone, so the warning appears once each. Cleared
     * per member when one appears, so a stream arriving late and then going away is reported twice
     * rather than being swallowed as already-said.
     */
    private val membersWithoutMicrophone = mutableSetOf<String>()

    /**
     * Members whose playback we have taken on. The sweep in [start] and a `StreamStarted` event race
     * for anyone already publishing when we connect, and both would otherwise open a stream.
     */
    private val playbackClaims = ConcurrentHashMap.newKeySet<String>()

    private val audioCapture = AudioCapture(callScope, onLevel = { publishAudioLevel(localMemberId, it) })
    private val audioPlayback = AudioPlayback(callScope, onLevel = ::publishAudioLevel)
    private var microphoneTrack: FfiLocalTrack? = null

    /**
     * Published on the first [setCameraEnabled] and kept for the rest of the call, even while the
     * camera is off. Republishing would renegotiate, and a peer would see the track disappear and
     * come back rather than simply mute.
     */
    private var cameraTrack: FfiLocalTrack? = null

    private val screenCapture = ScreenVideoCapture(context)

    /**
     * Published for the duration of one share and retracted when it stops, unlike [cameraTrack].
     *
     * A screen has no "off" for a publication to represent while idle - see [unpublishScreenShare].
     */
    private var screenTrack: FfiLocalTrack? = null

    // The meters run on the capture and playback reader threads, so both sides use update().
    private fun publishAudioLevel(memberId: String, level: MatrixRtcAudioLevel) {
        _audioLevels.update { it + (memberId to level) }
    }

    private fun stopPlayback(memberId: String) {
        audioPlayback.stop(memberId)
        playbackClaims.remove(memberId)
        _audioLevels.update { it - memberId }
        _receiveStats.update { stats -> stats.filterKeys { it.memberId != memberId } }
        // A member who left will not come back under this id - the core mints a fresh one on rejoin -
        // so their cached flows are dead weight from here on. All of them: a member who was sharing
        // their screen as well as their camera has one per kind.
        remoteVideoFlows.keys.removeAll { it.memberId == memberId }
        trackReplacements.keys.removeAll { it.memberId == memberId }
        appliedConstraints.keys.removeAll { it.memberId == memberId }
    }

    fun start() {
        pumpEvents()
        pumpTiles()
        followPlayback()
        pollReceiveStats()
    }

    /**
     * Who we play follows the tile roster, not the event stream: every remote person tile is a
     * candidate, and a candidate we have no player for is opened on each push - `audioStream` answers
     * null at once for a member with no microphone track, so the retries cost nothing and a mic that
     * appears later is picked up on the push it causes. Anyone gone from the order loses their player.
     * A missed `StreamStarted` can therefore never leave someone silent, and a missed
     * `ParticipantLeft` never leaks a player.
     */
    private fun followPlayback() {
        callScope.launch {
            _tiles
                .map { playbackCandidates(it.order, localMemberId) }
                .collect { wanted ->
                    (playbackClaims - wanted).forEach { stopPlayback(it) }
                    (wanted - playbackClaims).forEach { playAudioOf(it) }
                }
        }
    }

    /**
     * The single consumer of `nextRoster()` and `nextLocalState()`, seeded from their pulls first so
     * the stage has everyone from its first frame. Both long-poll and return the latest value, so a
     * slow collector skips superseded rosters rather than queueing them.
     */
    private fun pumpTiles() {
        callScope.launch {
            pump("tile roster", seed = { mediaSession.roster() }, next = { mediaSession.nextRoster() }) { roster ->
                val mapped = roster.map()
                if (mapped.order != _tiles.value.order) {
                    Timber.d("MatrixRTC: tile order ${mapped.order.map { "${it.id.memberId}/${it.id.kind}${if (it.isHero) " (hero)" else ""}" }}")
                }
                _tiles.value = mapped
            }
        }
        callScope.launch {
            pump("local state", seed = { mediaSession.localState() }, next = { mediaSession.nextLocalState() }) {
                _localState.value = it.map()
            }
        }
        callScope.launch {
            pump("interruptions", seed = { mediaSession.interruptions() }, next = { mediaSession.nextInterruptions() }) {
                val mapped = it.map()
                if (mapped != _interruptions.value) Timber.i("MatrixRTC: interruptions $mapped")
                _interruptions.value = mapped
            }
        }
    }

    private suspend fun <T : Any> pump(name: String, seed: () -> T?, next: suspend () -> T?, apply: (T) -> Unit) {
        withContext(ffiDispatcher) { runCatchingExceptions { seed() } }.getOrNull()?.let(apply)
        while (currentCoroutineContext().isActive) {
            val value = withContext(ffiDispatcher) { runCatchingExceptions { next() } }
                .onFailure { Timber.w(it, "MatrixRTC: $name pump stopped") }
                .getOrNull()
                ?: break
            apply(value)
        }
    }

    /**
     * The single consumer of `nextEvent()`. It suspends until the core has something, so it owns
     * the loop and everything else reacts to what it emits.
     */
    private fun pumpEvents() {
        callScope.launch {
            while (isActive) {
                // On the FFI dispatcher like every other call into the session: nextEvent suspends
                // rather than blocking, so it does not hold the thread while waiting.
                val event = withContext(ffiDispatcher) {
                    runCatchingExceptions { mediaSession.nextEvent() }
                }
                    .onFailure { Timber.w(it, "MatrixRTC: media event pump stopped") }
                    .getOrNull()
                    ?: break

                val mapped = event.map()
                handleInternally(mapped)
                _events.emit(mapped)
            }
        }
    }

    override fun setComposedTiles(tileIds: Set<MatrixRtcTileId>) {
        composedTiles.value = tileIds
    }

    /** The last window declared, so a scroll that lands on the same rows costs the core nothing. */
    private var declaredWindow: MatrixRtcDetailWindow? = null

    override fun setDetailWindow(window: MatrixRtcDetailWindow) {
        if (declaredWindow == window) return
        declaredWindow = window
        val (offset, length) = window.rankRange()
        callScope.launch(ffiDispatcher) {
            runCatchingExceptions {
                mediaSession.setDetailWindow(offset, length, window.also.map { it.map() })
            }.onFailure {
                Timber.w(it, "MatrixRTC: could not declare the detail window")
            }
        }
    }

    override fun setRankingThreshold(tiles: Int) {
        callScope.launch(ffiDispatcher) {
            runCatchingExceptions {
                mediaSession.setRankingThreshold(tiles.coerceAtLeast(0).toUInt())
            }.onFailure {
                Timber.w(it, "MatrixRTC: could not set the ranking threshold")
            }
        }
    }

    /**
     * The counters come from RTCP, which reports about once a second, so polling faster would only
     * repeat values. One batched call a second for the streams of the tiles the screen composes, plus
     * their members' microphones - never the whole roster, which at two hundred members was two
     * round trips per member per second on this one lane. Our own streams have nothing to receive.
     */
    private fun pollReceiveStats() {
        callScope.launch {
            while (isActive) {
                delay(STATS_POLL_INTERVAL)
                pollReceiveStatsOnce()
            }
        }
    }

    private suspend fun pollReceiveStatsOnce() {
        // The members we play are the members with a microphone: opening their audio is what found out.
        val streams = streamsToPoll(composedTiles.value.filterNot { it.memberId == localMemberId }, playbackClaims.toSet())
        if (streams.isEmpty()) {
            _receiveStats.value = emptyMap()
            streamsWithoutStats.clear()
            return
        }
        val answered = withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.receiveStatsFor(streams.map { it.map() }) }
                .onFailure { Timber.w(it, "MatrixRTC: cannot read receive stats") }
                .getOrNull()
        } ?: return
        // Null until the first RTCP report lands, which is not the same as zero.
        val stats = answered.associate { it.map() }
        _receiveStats.value = stats.mapNotNull { (stream, streamStats) -> streamStats?.let { stream to it } }.toMap()
        logReceiveStats(stats)
    }

    /**
     * On logcat at info, because these counters are what tell a starved stream apart from a silent
     * one and a pasted log is often all we have to go on. Once a second per composed stream, which is
     * nothing next to the SDK's own output.
     *
     * A stream the core has no stats for is reported too, once: otherwise an absent `rx` line reads
     * the same whether there was nothing to poll or every read came back null.
     */
    private fun logReceiveStats(stats: Map<MatrixRtcStreamRef, MatrixRtcReceiveStats?>) {
        stats.forEach { (stream, streamStats) ->
            if (streamStats == null) {
                if (streamsWithoutStats.add(stream)) {
                    Timber.i("MatrixRTC: no receive stats yet for ${stream.memberId}/${stream.kind}")
                }
                return@forEach
            }
            streamsWithoutStats.remove(stream)
            if (stream.kind == MatrixRtcStreamKind.MICROPHONE) {
                // No frame counters here on purpose: an audio stream has no frames to decode, and
                // logging them would only ever print zero and read as "no video is arriving".
                val invented = streamStats.concealedFraction?.let { "${(it * 100).roundToInt()}%" } ?: "unknown"
                Timber.i(
                    "MatrixRTC: rx audio ${stream.memberId} - ${streamStats.packetsReceived} pkts, ${streamStats.packetsLost} lost, " +
                        "$invented invented, jitter ${"%.3f".format(streamStats.jitter)}s"
                )
            } else {
                // The pair that tells a decode stall from a delivery one when a tile goes black:
                // frames flat while packets climb is the decoder stuck on what arrived; both climbing
                // with nothing drawn puts the loss between the core and us.
                Timber.i(
                    "MatrixRTC: rx video ${stream.memberId}/${stream.kind} - ${streamStats.packetsReceived} pkts, " +
                        "${streamStats.packetsLost} lost, ${streamStats.framesDecoded} decoded, ${streamStats.framesDropped} dropped"
                )
            }
        }
    }

    private suspend fun handleInternally(event: MatrixRtcCallEvent) {
        when (event) {
            is MatrixRtcCallEvent.StreamStarted -> reopenStream(event.memberId, event.kind)
            // Both directions of the transition are logged, and at warn: the difference between a
            // quiet call and a broken one has to survive the log level being turned down, and a
            // failure that clears on its own is a rotation delay rather than a bug - which is only
            // visible if the recovery is logged too. Only changes, since the core can repeat a state.
            is MatrixRtcCallEvent.FrameEncryption -> {
                val previous = lastFrameEncryption.put(event.memberId, event.state)
                if (previous != event.state) {
                    // The diagnostic is what splits a MISSING_KEY in two: nothing was ever installed
                    // for this member, or frames are arriving stamped with an index we have not been
                    // given. Those need entirely different investigations and read identically
                    // without it.
                    Timber.w(
                        "MatrixRTC: frame encryption ${event.state} for ${event.memberId} " +
                            "(was ${previous ?: "unknown"}, ${event.diagnostic.describe()})"
                    )
                }
            }
            // A refused key and a key that never arrived both leave the member at MISSING_KEY, and
            // the reason used to stay inside the core. SenderNotConfirmed in particular is something the
            // user can act on rather than a fault.
            is MatrixRtcCallEvent.KeyDiscarded ->
                Timber.w(
                    "MatrixRTC: key index ${event.keyIndex} for ${event.memberId} discarded, " +
                        "${event.reason} (from ${event.senderUserId}/${event.senderDeviceId})"
                )
            // The only report of what the media layer actually installed, and the one thing that
            // separates the three ways a member can sit at MISSING_KEY: we never fed the key, we fed
            // it and the media layer refused it, or it was installed at an index the frame cryptor is
            // not asking for. Paired with the fed-key line, which carries the same index, and with our
            // own member id here, which needs no network at all to go wrong.
            is MatrixRtcCallEvent.KeyImported ->
                Timber.i("MatrixRTC: key index ${event.keyIndex} imported for ${event.memberId}")
            else -> Unit
        }
    }

    /**
     * A stream that starts while we already read it is a new track under the same name: the core reports a start only after
     * a stop, and a LiveKit full restart or a peer moving to another SFU replaces tracks that way (feature-hq 034 C6). The
     * reader on the old track never yields again, so without this everyone froze on their last frame after an outage.
     */
    private suspend fun reopenStream(memberId: String, kind: MatrixRtcStreamKind) {
        when (kind) {
            MatrixRtcStreamKind.MICROPHONE -> if (playbackClaims.contains(memberId)) {
                Timber.i("MatrixRTC: reopening the audio of $memberId on its new track")
                audioPlayback.stop(memberId)
                playbackClaims.remove(memberId)
                playAudioOf(memberId)
            }
            MatrixRtcStreamKind.CAMERA, MatrixRtcStreamKind.SCREEN_SHARE -> trackReplacements[MatrixRtcStreamRef(memberId, kind)]?.let {
                Timber.i("MatrixRTC: reopening the $kind of $memberId on its new track")
                it.update { generation -> generation + 1 }
            }
            MatrixRtcStreamKind.SCREEN_SHARE_AUDIO, MatrixRtcStreamKind.DATA -> Unit
        }
    }

    private suspend fun playAudioOf(memberId: String) {
        // Claiming before opening the stream, not after: two callers that both got past a check on
        // the playback map would each end up with a reader and an AudioTrack on the same member,
        // playing their audio twice and slightly out of step.
        if (!playbackClaims.add(memberId)) return
        val stream = withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.audioStream(memberId, FfiStreamKind.MICROPHONE) }
                .onFailure { Timber.w(it, "MatrixRTC: cannot open audio stream for $memberId") }
                .getOrNull()
        }
        if (stream == null) {
            // Released, so the next roster push tries again. Said once: a member the SFU relays to
            // everyone else but whose microphone never reaches our roster used to look exactly like a
            // quiet participant, and took a side-by-side with Element Call to find.
            playbackClaims.remove(memberId)
            if (membersWithoutMicrophone.add(memberId)) {
                Timber.w("MatrixRTC: $memberId publishes no microphone stream, so they cannot be heard here and are drawn as muted")
            }
            return
        }
        membersWithoutMicrophone.remove(memberId)
        audioPlayback.start(memberId, stream)
    }

    override suspend fun setVideoConstraints(
        memberId: String,
        kind: MatrixRtcStreamKind,
        constraints: MatrixRtcVideoConstraints,
    ): Result<Unit> = runCatchingExceptions {
        // Skipped when nothing changed, because a tile's size is recomputed on every layout pass and
        // most of those land on the same numbers. The FFI call is cheap but it reaches the SFU.
        val key = MatrixRtcStreamRef(memberId, kind)
        if (appliedConstraints[key] == constraints) return@runCatchingExceptions
        appliedConstraints[key] = constraints
        sendConstraints(key, constraints)
    }.onFailure {
        Timber.w(it, "MatrixRTC: could not set video constraints for $memberId")
    }

    private suspend fun sendConstraints(key: MatrixRtcStreamRef, constraints: MatrixRtcVideoConstraints) {
        val sent = constraints.toFfi(key.kind, isLowBandwidth)
        withContext(ffiDispatcher) { mediaSession.setConstraints(key.memberId, key.kind.map(), sent) }
        Timber.d(
            "MatrixRTC: constraints for ${key.memberId} ${key.kind} - " +
                when {
                    !sent.enabled -> "released"
                    !sent.visible -> "paused"
                    else -> "${sent.detail}"
                }
        )
    }

    /**
     * Not the core's `setReceiveVideo`: it pauses screen shares too, and hides a share published while it is off from
     * the roster (feature-hq 055 core feedback, 2026-12-03). The stage's constraints are rewritten instead.
     */
    override suspend fun setLowBandwidth(enabled: Boolean) {
        if (isLowBandwidth == enabled) return
        isLowBandwidth = enabled
        Timber.i("MatrixRTC: low bandwidth ${if (enabled) "on" else "off"}, ${appliedConstraints.size} streams constrained again")
        // Streams never constrained need nothing: the core keeps an unconstrained video paused.
        appliedConstraints.forEach { (key, constraints) ->
            runCatchingExceptions { sendConstraints(key, constraints) }
                .onFailure { Timber.w(it, "MatrixRTC: could not constrain ${key.memberId} ${key.kind} again") }
        }
    }

    /** Last constraints the stage asked for per stream, so unchanged ones are not sent again. */
    private val appliedConstraints = ConcurrentHashMap<MatrixRtcStreamRef, MatrixRtcVideoConstraints>()

    @Volatile
    private var isLowBandwidth = false

    @Volatile
    private var isOnHold = false

    override suspend fun publishMicrophone(muted: Boolean): Result<Unit> = runCatchingExceptions {
        if (microphoneTrack != null) return@runCatchingExceptions
        val track = withContext(ffiDispatcher) {
            mediaSession.publish(
                FfiPublishOptions(
                    kind = FfiStreamKind.MICROPHONE,
                    audio = FfiAudioSourceConfig(
                        sampleRate = AudioFormat.SAMPLE_RATE.toUInt(),
                        numChannels = AudioFormat.CHANNEL_COUNT.toUInt(),
                    ),
                    video = null,
                    simulcast = false,
                    // Published in the state the user is already in - the microphone button is on
                    // screen while the call connects - so no peer sees this member unmuted for the
                    // moment between the publication and the replay below.
                    muted = muted || isOnHold,
                    videoCodec = FfiVideoCodecPreference.AUTO,
                )
            )
        }
        microphoneTrack = track
        audioCapture.setTestToneEnabled(_isAudioTestToneEnabled.value)
        audioCapture.start(track)
        // Replayed onto the freshly published track: the publication above carried the mute to the
        // transport, this is what carries it to the capturer and to isMicrophoneMuted.
        setMicrophoneMuted(muted)
        Timber.d("MatrixRTC: publishing microphone as $localMemberId")
    }.onFailure {
        Timber.w(it, "MatrixRTC: failed to publish microphone")
    }

    override suspend fun setMicrophoneMuted(muted: Boolean) {
        _isMicrophoneMuted.value = muted
        applyMicrophoneMute()
    }

    override suspend fun setOnHold(onHold: Boolean) {
        isOnHold = onHold
        audioPlayback.setSilenced(onHold)
        applyMicrophoneMute()
    }

    private suspend fun applyMicrophoneMute() {
        audioCapture.setMuted(_isMicrophoneMuted.value || isOnHold)
        // Both ends of the mute, deliberately. Stopping capture is what saves the bandwidth, but on
        // its own it is indistinguishable to a peer from a client that has wedged and stopped
        // pushing frames - so the transport is told as well, and our own roster entry picks up the
        // muted stream the same way everyone else's does.
        withContext(ffiDispatcher) {
            // Read here, on the dispatcher that orders the writes: of a mute and a hold that overlap, the last one tells the whole truth.
            val muted = _isMicrophoneMuted.value || isOnHold
            runCatchingExceptions { mediaSession.setLocalMuted(FfiStreamKind.MICROPHONE, muted) }
                .onFailure { Timber.w(it, "MatrixRTC: could not tell the transport we are ${if (muted) "muted" else "unmuted"}") }
        }
    }

    override suspend fun setCameraEnabled(enabled: Boolean): Result<Unit> = runCatchingExceptions {
        if (_isCameraEnabled.value == enabled) return@runCatchingExceptions

        if (enabled) {
            // A no-op when the lobby left it running: the device opens once from the lobby into the call (R49).
            camera.start().getOrThrow()
            val prepared = checkNotNull(camera.prepared) { "the camera stopped as it was published" }
            val track = cameraTrack ?: withContext(ffiDispatcher) {
                mediaSession.publish(
                    FfiPublishOptions(
                        kind = FfiStreamKind.CAMERA,
                        audio = null,
                        // What LiveKit derives the layers from, so the frames are scaled to exactly this.
                        video = FfiVideoSourceConfig(
                            width = prepared.format.output.width.toUInt(),
                            height = prepared.format.output.height.toUInt(),
                        ),
                        // Not optional, whatever it looks like. LiveKit's dynacast pauses any
                        // encoding the SFU reports nobody subscribed to, and a peer rendering us in
                        // a small tile asks for the *low* layer. With one full-resolution encoding
                        // the only layer we produce is the only one never asked for, so it is paused
                        // and no video leaves the device - while capture, the self view and every log
                        // line on this side stay perfectly healthy. The far end simply shows grey and
                        // never creates an inbound stream at all.
                        //
                        // The evidence, from the core's own log:
                        //   dynacast: SFU quality update: subscribed_codecs="vp8:[Low=true, Medium=false, High=false]"
                        //
                        // There is no way to turn dynacast off from here - FfiPublishOptions offers
                        // this flag and nothing else - so publishing several layers is the only
                        // defence. See item 13 in `libraries/rustrtc/FEEDBACK.md`.
                        simulcast = true,
                        // Unmuted by setTransportMuted below, once capture is running: a peer told
                        // to expect frames before there are any is shown a grey tile meanwhile.
                        muted = true,
                        videoCodec = videoCodec.toFfi(),
                    )
                )
            }.also { cameraTrack = it }
            camera.attach(track)
            // Both ends, for the same reason as the microphone: unmuting the transport is what tells
            // a peer to expect frames again, and starting capture is what produces them.
            setTransportMuted(muted = false)
        } else {
            // The transport first. Capture stops within a frame or two either way, but a peer that
            // learns about it afterwards has already been shown a frozen picture.
            setTransportMuted(muted = true)
            camera.detach()
            camera.stop()
        }
        _isCameraEnabled.value = enabled
        Timber.i("MatrixRTC: camera ${if (enabled) "enabled" else "disabled"} for $localMemberId")
    }.onFailure {
        Timber.w(it, "MatrixRTC: failed to ${if (enabled) "enable" else "disable"} the camera")
    }

    private suspend fun setTransportMuted(muted: Boolean) {
        withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.setLocalMuted(FfiStreamKind.CAMERA, muted) }
                .onFailure { Timber.w(it, "MatrixRTC: could not tell the transport the camera is ${if (muted) "off" else "on"}") }
        }
    }

    override suspend fun setScreenShareEnabled(enabled: Boolean, token: MatrixRtcScreenCaptureToken?): Result<Unit> =
        runCatchingExceptions {
            if (isCapturingScreen == enabled) return@runCatchingExceptions

            if (enabled) {
                val resultData = token?.resultData
                if (resultData == null) {
                    Timber.w("MatrixRTC: cannot share the screen without the user's grant")
                    return@runCatchingExceptions
                }
                // Always a fresh publication: stopping unpublishes, which kills the handle, so unlike
                // the camera there is never a track left over to reuse. The elvis is a guard against
                // an enable that failed after publishing, not a reuse path.
                val track = screenTrack ?: withContext(ffiDispatcher) {
                    mediaSession.publish(
                        FfiPublishOptions(
                            kind = FfiStreamKind.SCREEN_SHARE,
                            audio = null,
                            video = FfiVideoSourceConfig(
                                width = VideoFormat.SCREEN_MAX_EDGE.toUInt(),
                                height = VideoFormat.SCREEN_MAX_EDGE.toUInt(),
                            ),
                            // For the same dynacast reason as the camera - see setCameraEnabled and
                            // item 13 in `libraries/rustrtc/FEEDBACK.md`. Arguably wrong for a screen,
                            // where one sharp layer beats three soft ones and text is the whole point,
                            // but a single layer is the one dynacast pauses, and shipping something
                            // that silently sends nothing is worse than shipping something soft.
                            simulcast = true,
                            // Unmuted by setScreenShareMuted below, once the projection has actually
                            // started - the reason that call is ordered after screenCapture.start.
                            muted = true,
                            videoCodec = videoCodec.toFfi(),
                        )
                    )
                }.also { screenTrack = it }

                // Capture before unmuting: the projection can still be refused here - the token is
                // spent, the foreground service may not have the right type - and a peer told to
                // expect a screen that never arrives is shown a grey rectangle indefinitely.
                val started = screenCapture.start(
                    track = track,
                    permissionData = resultData,
                    // The user can end the share from the cast notification, which no part of the
                    // capturer interface reports. Without this the button would go on saying "stop
                    // sharing" for a share that had already stopped.
                    onStopped = { callScope.launch { setScreenShareEnabled(enabled = false) } },
                )
                if (!started) {
                    // Retracted rather than left muted: nothing will ever capture into this
                    // publication, and a peer that can see it draws a tile for it.
                    unpublishScreenShare()
                    return@runCatchingExceptions
                }
                setScreenShareMuted(muted = false)
            } else {
                // Capture first here, unlike the camera, which mutes the transport first so a peer is
                // never shown a frozen picture. Unpublishing is not a state a peer can be shown - the
                // stream goes away - so there is nothing to order against, and stopping capture first
                // is what guarantees no frame reaches a track that is being torn down.
                // `stopCapture()` blocks until the capture thread is done.
                // Latched first: stopping fires the projection's own onStop, which comes back here.
                isCapturingScreen = false
                screenCapture.stop()
                unpublishScreenShare()
            }
            if (enabled) isCapturingScreen = true
            Timber.i("MatrixRTC: screen share ${if (enabled) "started" else "stopped"} for $localMemberId")
        }.onFailure {
            Timber.w(it, "MatrixRTC: failed to ${if (enabled) "start" else "stop"} the screen share")
        }

    /**
     * Retract the screen-share publication, so receivers drop the stream rather than keep an empty
     * tile for a share that ended.
     *
     * The [FfiLocalTrack] `publish` handed us is dead once this returns - `captureVideo` on it fails
     * with a transport error - so the handle is dropped whatever happens, a failed unpublish included:
     * a stale handle would capture into nothing at all, while a fresh publish on the next share costs
     * only a renegotiation.
     */
    private suspend fun unpublishScreenShare() {
        withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.unpublish(FfiStreamKind.SCREEN_SHARE) }
                .onFailure { Timber.w(it, "MatrixRTC: could not unpublish the screen share") }
        }
        screenTrack = null
    }

    /**
     * Only ever called to *unmute*, on a publication that is one call old. A stopped share is
     * unpublished instead, see [unpublishScreenShare]; the parameter is kept so the pair reads like
     * the camera's, whose track really does outlive its capture.
     */
    private suspend fun setScreenShareMuted(muted: Boolean) {
        withContext(ffiDispatcher) {
            runCatchingExceptions { mediaSession.setLocalMuted(FfiStreamKind.SCREEN_SHARE, muted) }
                .onFailure { Timber.w(it, "MatrixRTC: could not tell the transport the screen share is ${if (muted) "off" else "on"}") }
        }
    }

    override suspend fun switchCamera(): Result<Unit> = runCatchingExceptions {
        // Asynchronous by nature - the camera has to close and another open - so the state lands in
        // the callback rather than when this returns.
        camera.switchCamera().getOrThrow()
    }.onFailure {
        Timber.w(it, "MatrixRTC: failed to switch camera")
    }

    override fun setAudioTestToneEnabled(enabled: Boolean) {
        _isAudioTestToneEnabled.value = enabled
        audioCapture.setTestToneEnabled(enabled)
        Timber.i("MatrixRTC: audio test tone enabled=$enabled")
    }

    override suspend fun disconnect(): Result<Unit> = runCatchingExceptions {
        audioCapture.stop()
        camera.detach()
        screenCapture.stop()
        audioPlayback.stopAll()
        withContext(ffiDispatcher) { mediaSession.disconnect() }
    }.onFailure {
        Timber.w(it, "MatrixRTC: failed to disconnect media session")
    }

    override fun close() {
        audioCapture.stop()
        // The camera is the controller's to stop, with the attempt (feature-hq 045 C4); only the track goes here.
        camera.detach()
        // Same reasoning, and more visible: an abandoned MediaProjection leaves the system's screen
        // recording indicator up for a call that has ended.
        screenCapture.stop()
        audioPlayback.stopAll()
        callScope.cancel()
        microphoneTrack = null
        cameraTrack = null
        screenTrack = null
    }

    private companion object {
        /** RTCP reports arrive about once a second, so a faster poll would only repeat itself. */
        val STATS_POLL_INTERVAL = 1.seconds

        /** Roughly five seconds of a 30 fps stream, matching the capture and audio meter cadence. */
        const val FRAMES_PER_VIDEO_LOG = 150L
    }
}

private fun MatrixRtcFrameEncryptionDiagnostic.describe(): String = when (this) {
    MatrixRtcFrameEncryptionDiagnostic.NotApplicable -> "nothing to explain"
    MatrixRtcFrameEncryptionDiagnostic.NoKeyInstalled -> "no key installed"
    is MatrixRtcFrameEncryptionDiagnostic.KeysInstalled -> "keys installed at $keyIndices"
}

/**
 * The streams one stats sample asks about: each composed tile's own stream, then one microphone per
 * member among them who publishes one. In that order, without repeats, so the answer reads as the
 * screen does.
 */
internal fun streamsToPoll(composed: Collection<MatrixRtcTileId>, withMicrophone: Set<String>): List<MatrixRtcStreamRef> {
    val tiles = composed.map { MatrixRtcStreamRef(it.memberId, it.kind.videoStreamKind) }
    val microphones = composed.map { it.memberId }.distinct()
        .filter { it in withMicrophone }
        .map { MatrixRtcStreamRef(it, MatrixRtcStreamKind.MICROPHONE) }
    return (tiles + microphones).distinct()
}

/**
 * What the core is asked for one video stream. `enabled = false` releases it as far as the transport allows,
 * `visible = false` pauses the sender with the subscription kept; a shown stream asks for its drawn size rather than a
 * quality band, which would be our guess at that same number. In Low bandwidth mode a camera is paused and a shown
 * share is held at its lowest layer, whatever its tile's size (feature-hq 055 R1, R21).
 */
internal fun MatrixRtcVideoConstraints.toFfi(kind: MatrixRtcStreamKind, isLowBandwidth: Boolean): FfiMediaConstraints = when {
    isLowBandwidth && kind == MatrixRtcStreamKind.CAMERA -> FfiMediaConstraints(enabled = isEnabled, visible = false, detail = FfiVideoDetail.Auto)
    isLowBandwidth && kind == MatrixRtcStreamKind.SCREEN_SHARE && isEnabled && isVisible ->
        FfiMediaConstraints(enabled = true, visible = true, detail = FfiVideoDetail.Quality(FfiQualityLimit.LOW))
    else -> FfiMediaConstraints(
        enabled = isEnabled,
        visible = isVisible,
        detail = if (isVisible) FfiVideoDetail.Dimensions(widthPx.toUInt(), heightPx.toUInt()) else FfiVideoDetail.Auto,
    )
}

/** Whose audio we try to play: every remote person tile in the order. Whether they have a microphone, opening it tells us. */
internal fun playbackCandidates(order: List<MatrixRtcTileRef>, localMemberId: String): Set<String> =
    order
        .filter { it.id.kind == MatrixRtcTileKind.PERSON && it.id.memberId != localMemberId }
        .mapTo(mutableSetOf()) { it.id.memberId }
