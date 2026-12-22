/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.api

import io.element.android.call.api.audio.CallAudioDevice
import io.element.android.call.api.rtc.MatrixRtcAudioLevel
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcConnectionLossReason
import io.element.android.call.api.rtc.MatrixRtcFrameEncryptionState
import io.element.android.call.api.rtc.MatrixRtcMembershipFormat
import io.element.android.call.api.rtc.MatrixRtcReceiveStats
import io.element.android.call.api.rtc.MatrixRtcSignallingHealth
import io.element.android.call.api.rtc.MatrixRtcStreamRef
import io.element.android.call.api.rtc.MatrixRtcTile
import io.element.android.call.api.rtc.MatrixRtcTileKind
import io.element.android.call.api.rtc.MatrixRtcTileRoster
import io.element.android.call.api.rtc.id.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

/**
 * Everything known about the call currently running, as one immutable value.
 *
 * Held by [ElementCallController] rather than by a presenter, because a call outlives any one screen:
 * the same snapshot backs the full-screen call UI and the minimized bar, and survives both.
 *
 * Deliberately free of anything that needs a live handle on the RTC library - video frames in
 * particular are reached through [ElementCallController.videoFrames], so this stays a value that can
 * be constructed in a test or a preview without a call existing at all.
 */
data class ElementCallSnapshot(
    val callData: ElementCallData,
    val connection: ElementCallConnection,
    /**
     * The room's display name, or null until it has been read.
     *
     * Null is a real state rather than a defect - the name is resolved asynchronously and the call
     * bar appears before it arrives - so anything drawing this needs a fallback rather than an
     * assertion.
     */
    val roomName: String? = null,
    /** Whether the room is a DM, as the host said when it opened the call: the one-to-one or the group layout. */
    val isDm: Boolean = false,
    /** Us, for our avatar before the core reports our tile (feature-hq 045 R9). Null only in a fixture that does not need it. */
    val ownUserId: UserId? = null,
    /**
     * Voice or video, as the core settled it from the host's intent, else the call's, else video (045 R17); null until
     * it has. What the camera starts from, what a start notifies or rings with, and what the default output follows.
     */
    val settledIntent: MatrixRtcCallIntent? = null,
    /**
     * Room profiles by user id, for putting names and faces to [tiles] and [ownTile].
     *
     * The RTC layer only ever knows a member id and a user id, so this is the join between the call
     * and the room. Empty, or missing an entry, is normal rather than exceptional - the member list
     * loads asynchronously - so a tile has to be able to draw without one.
     */
    val roomMembers: ImmutableMap<UserId, ElementCallRoomMember> = persistentMapOf(),
    /**
     * Members the RTC core sees in the slot, including us. Known before media connects, and in every
     * compatibility mode - the core is fed a membership in all three.
     *
     * Zero until the first snapshot arrives, which on a call we have joined is a passing state rather
     * than a claim that the call is empty.
     */
    val memberCount: Int = 0,
    /** Meter readings by member id, ours included: what we capture and what we decode. */
    val audioLevels: ImmutableMap<String, MatrixRtcAudioLevel> = persistentMapOf(),
    /**
     * RTP receive counters by remote stream - each composed tile's, and its member's microphone.
     * Empty until the transport's first report, so a stream missing here is not yet known rather than
     * receiving nothing.
     */
    val receiveStats: ImmutableMap<MatrixRtcStreamRef, MatrixRtcReceiveStats> = persistentMapOf(),
    /**
     * Last per-member frame-encryption state the core has reported.
     *
     * A member absent from this map is one the core has said nothing about since we connected, which is
     * not the same as one it reports as fine - and says nothing at all about the wire, which the transport
     * encrypts to the SFU either way. This is only about media being *also* encrypted end to end.
     */
    val frameEncryption: ImmutableMap<String, MatrixRtcFrameEncryptionState> = persistentMapOf(),
    /**
     * The remote tiles: every one of them in the core's rank order, and full records for the ones
     * inside the declared detail window ([ElementCallController.setDetailWindow]). A member sharing
     * their screen is two of them. Our own is [ownTile], never in here. Render the order as given;
     * the core already damped it. A tile without a record is drawn from its reference, as a name
     * and an avatar, never dropped.
     */
    val roster: MatrixRtcTileRoster = MatrixRtcTileRoster.EMPTY,
    /**
     * Our camera tile, as the core publishes it: null until our membership reaches the core's roster,
     * which can be a moment after media connects.
     */
    val ownTile: MatrixRtcTile? = null,
    /** Whether the microphone is muted, and before the media connects whether it will be published muted. */
    val isMicrophoneMuted: Boolean = false,
    /** Whether the host has put the call on hold, see [ElementCallController.setOnHold]. The others hear and see nothing from us. */
    val isOnHold: Boolean = false,
    /** Whether we are publishing a test tone instead of the microphone. */
    val isAudioTestToneEnabled: Boolean = false,
    /**
     * Everywhere call audio could come out of, best candidate first, and live: a headset paired
     * mid-call appears here without anything being asked.
     */
    val audioDevices: ImmutableList<CallAudioDevice> = persistentListOf(),
    /** Where call audio is going, or null before the route has been taken. */
    val selectedAudioDevice: CallAudioDevice? = null,
    val isMicrophonePermissionGranted: Boolean = false,
    /** The microphone was asked for and refused. In the lobby it disables Join; muted is [isMicrophoneMuted], which never does (045 R27, R30). */
    val isMicrophonePermissionRefused: Boolean = false,
    /**
     * Whether our camera is capturing and publishing - and, until the media connects, whether it is
     * going to: the control bar is on screen throughout the join, so this is what the button reads
     * and what a tap on it changes, and the call is joined in whatever state it is left in.
     */
    val isCameraEnabled: Boolean = false,
    /** Whether the camera in use faces the user, which is what decides if the self view mirrors. */
    val isFrontCamera: Boolean = true,
    /** Whether the device has a camera on each side; without, our tile offers no switch (019 R24). */
    val isCameraSwitchAvailable: Boolean = true,
    /**
     * Whether the camera permission has been granted. False also covers "never asked" - the camera is
     * only requested when the user reaches for it, so the two are the same thing as far as the screen
     * is concerned: tapping the button is what resolves either.
     */
    val isCameraPermissionGranted: Boolean = false,
    /** The camera was asked for and refused: the lobby's frame says why (045 R28). */
    val isCameraPermissionRefused: Boolean = false,
    /**
     * Whether the host has turned screen sharing on, see `ElementCallOptions.isScreenSharingEnabled`.
     *
     * Fixed for the life of the call and carried here rather than read from the options, because the
     * screen only ever sees snapshots. False hides the share control altogether.
     */
    val isScreenShareAvailable: Boolean = false,
    /**
     * Whether we are capturing and publishing the screen.
     *
     * Can go false without the app asking: the user can end a share from the system's cast
     * notification, which is why this is observed from the call rather than set when we act.
     */
    val isScreenSharing: Boolean = false,
    /**
     * `SystemClock.elapsedRealtime()` at the moment media first connected, or null before that.
     *
     * Elapsed realtime rather than wall clock so a duration counted from it cannot jump when the
     * clock is corrected mid-call. Null is the honest answer while connecting: a call has no
     * duration before it has connected.
     */
    val connectedAtElapsedMs: Long? = null,
    /** Whether the call is showing full screen, as opposed to docked in the minimized bar. */
    val isMaximized: Boolean = true,
    /**
     * Whether tiles are showing their debug readout, toggled from the Developer options sheet (feature-hq 043 R10).
     *
     * Deliberately per call rather than persisted: it is answering a question about *this* call, and
     * a developer who left it on last week should not be handed a screen full of numbers today.
     */
    val isTileStatsVisible: Boolean = false,
    /**
     * Low bandwidth mode (feature-hq 055): no camera either way, screen shares received at their lowest layer. Per call,
     * never stored: a new call starts with it off (R3). While on, [roster] draws every remote camera as off (R11).
     */
    val isLowBandwidthMode: Boolean = false,
    /**
     * The membership format this call joined with, null until the join starts. The store's value may have changed since
     * (043 R14); a failure is judged by this one (R18).
     */
    val joiningFormat: MatrixRtcMembershipFormat? = null,
    /** The last raise or lower the homeserver refused for good, until the user has been told or asks again. */
    val handRequestFailure: ElementCallHandRequestFailure? = null,
    /** Whether our homeserver answers, from the join on (feature-hq 034 C4): the controls are live before media is. */
    val signalling: MatrixRtcSignallingHealth = MatrixRtcSignallingHealth.Reachable,
    /**
     * The service interruptions list, for the stage's indicator and the minimized bar (feature-hq 034 R13, R35, R37). Empty
     * until some cause has lasted a moment, and emptied the moment none is left.
     */
    val interruptions: ImmutableList<ElementCallInterruption> = persistentListOf(),
    /** Members the core has reported unable to decrypt for long enough that their tile says the keys are missing (034 Q8). */
    val membersMissingKeys: ImmutableSet<String> = persistentSetOf(),
) {
    /**
     * Whether anybody in the call is sending a picture - a camera or a screen, ours or theirs.
     *
     * Three separate decisions turn on this one fact, which is why it lives here rather than in any of
     * them: a minimized call floats as a tile rather than docking as a bar, backgrounding it hands
     * over to picture-in-picture, and the proximity sensor is left alone. All three follow from the
     * same thing being true - there is something to look at, so the user is looking at the screen
     * rather than holding it against their ear.
     *
     * Answered from the records inside the detail window, which is all the core sends: with the
     * window narrowed to a scrolled grid, a camera outside it is not seen here. The core is asked
     * for a call-wide flag (feature-hq `003` core feedback); until then the layout keeps the head of
     * the order in its window so the tiles most likely to carry video are in it.
     *
     * In Low bandwidth mode a received screen share does not count: leaving the app, the call is a call without video
     * (055 R18).
     */
    val hasVideo: Boolean
        get() = isCameraEnabled || !isLowBandwidthMode && roster.detail.values.any { it.hasVideo }

    /**
     * Two people, the other filling the stage: our tile and one remote person, and no remote screen share. Such
     * a call shows no raised hand and makes no sound for one (009 R33, R34).
     */
    val isOneToOne: Boolean
        get() = ownTile != null &&
            roster.order.none { it.id.kind == MatrixRtcTileKind.SCREEN_SHARE } &&
            roster.order.count { it.id.kind == MatrixRtcTileKind.PERSON } == 1
}

/** The lobby's button: "Start group call", "Join call", "Join anyway" (feature-hq 045 R21, R57). */
enum class ElementCallLobbyJoinLabel {
    START,
    JOIN,
    JOIN_ANYWAY,
}

/** Which request on our hand failed. */
enum class ElementCallHandRequestFailure {
    RAISE,
    LOWER,
}

sealed interface ElementCallConnection {
    /**
     * The lobby (feature-hq 045): nothing has reached the room (R6). [memberCount] is the core's count of the call, null
     * while the lobby loads, until the room is open, the intent settled and the first count in (R59). [hasSeenMembers]
     * once the count has been above zero, so an empty call reads as ended rather than as one to start (R57).
     */
    data class Lobby(val memberCount: Int?, val hasSeenMembers: Boolean) : ElementCallConnection {
        val isLoading: Boolean get() = memberCount == null

        /** The button shown, and so what a tap does: only Start notifies the room (R21, R57). Null while loading. */
        val joinLabel: ElementCallLobbyJoinLabel?
            get() = when {
                memberCount == null -> null
                memberCount > 0 -> ElementCallLobbyJoinLabel.JOIN
                hasSeenMembers -> ElementCallLobbyJoinLabel.JOIN_ANYWAY
                else -> ElementCallLobbyJoinLabel.START
            }
    }

    /** Waiting for the microphone permission before anything can start. */
    data object RequestingPermission : ElementCallConnection

    data object Joining : ElementCallConnection

    data object ConnectingMedia : ElementCallConnection

    /**
     * A DM call ringing the other person (feature-hq 030), until they pick up. [callee] is null until the
     * core names them, [isRinging] false until the ring has gone out.
     */
    data class Calling(val callee: UserId?, val isRinging: Boolean) : ElementCallConnection

    /** The ring to [callee] could not be sent, so nobody was called (030 R4). The call is over; the host dismisses it. */
    data class RingNotSent(val callee: UserId?) : ElementCallConnection

    data object Connected : ElementCallConnection

    /** The call could not start or could not be kept. Final; the screen says why until the user closes it with a hang-up (034 R27). */
    data class Failed(val failure: ElementCallFailure) : ElementCallConnection

    data object Ended : ElementCallConnection
}

/** Why a call failed, typed so each cause is worded the same on every platform (feature-hq 034 R27). */
sealed interface ElementCallFailure {
    /** Our own media server was lost and not back within the core's budget, refused us, or was never reached. */
    data class ConnectionLost(val reason: MatrixRtcConnectionLossReason) : ElementCallFailure

    /** The homeserver did not let the join complete in time. */
    data object JoinTimedOut : ElementCallFailure

    /** The homeserver refused the join for good; [errcode] is its Matrix error code as it sent it, when it gave one. */
    data class JoinRefused(val errcode: String?) : ElementCallFailure

    /** The microphone permission was refused, so the call never joined (042 R5). Started again by the user after a grant. */
    data object MicrophoneRefused : ElementCallFailure

    /**
     * Anything else that stopped the call from starting. Developer text, shown as it is. [isJoinFailure] when it stopped the
     * join itself, up to and including the media connection, rather than something after it (feature-hq 043 R18).
     */
    data class Other(val message: String, val isJoinFailure: Boolean) : ElementCallFailure
}
