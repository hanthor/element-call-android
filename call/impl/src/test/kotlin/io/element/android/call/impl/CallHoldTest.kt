/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallOptions
import io.element.android.call.api.ElementCallRoomContext
import io.element.android.call.api.analytics.NoOpElementCallAnalytics
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.A_USER_ID
import io.element.android.call.test.FakeElementCallLifecycleListener
import io.element.android.call.test.FakeElementCallPreferencesStore
import io.element.android.call.test.FakeElementCallRoomContextProvider
import io.element.android.call.test.FakeMatrixRtcClient
import io.element.android.call.test.FakeMatrixRtcMediaSession
import io.element.android.call.test.audio.FakeAudioFocus
import io.element.android.call.test.audio.FakeCallAudioDeviceController
import io.element.android.call.tests.testutils.WarmUpRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** The call on hold in the controller: what stops, what stays the user's, and what comes back. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallHoldTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `a hold silences the session and turns the camera off, and resuming brings it back`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = true)

        controller.setOnHold(true)
        runCurrent()
        assertThat(controller.state.value?.isOnHold).isTrue()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isOnHold).isFalse()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
        assertThat(session.onHoldCalls).containsExactly(true, false).inOrder()
    }

    @Test
    fun `a hold leaves the user's mute as it is, and a mute during it sticks`() = runTest {
        val (controller, _) = aConnectedCall()

        controller.setOnHold(true)
        runCurrent()
        assertThat(controller.state.value?.isMicrophoneMuted).isFalse()

        controller.setMicrophoneMuted(true)
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isMicrophoneMuted).isTrue()
    }

    @Test
    fun `a camera that was off stays off`() = runTest {
        val (controller, session) = aConnectedCall()
        val before = session.cameraEnabledCalls.size

        controller.setOnHold(true)
        controller.setOnHold(false)
        runCurrent()

        assertThat(session.cameraEnabledCalls.drop(before)).isEmpty()
    }

    @Test
    fun `the camera button during a hold decides what the call resumes with`() = runTest {
        val (controller, session) = aConnectedCall()
        controller.setOnHold(true)
        runCurrent()

        controller.setCameraEnabled(true)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
        assertThat(session.cameraEnabledCalls.last()).isTrue()
    }

    @Test
    fun `the camera waits for both the hold and Low bandwidth mode to end`() = runTest {
        val (controller, _) = aConnectedCall(withCamera = true)
        controller.setOnHold(true)
        controller.setLowBandwidthMode(true)
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setOnHold(true)
        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
    }

    @Test
    fun `a call held while it connects is held before its microphone is published`() = runTest {
        val rtcClient = FakeMatrixRtcClient()
        val controller = createController(rtcClient = rtcClient, isAudioCall = false)
        controller.setCameraPermissionGranted(true)
        controller.setOnHold(true)
        runCurrent()
        controller.setMicrophonePermissionGranted(true)
        runCurrent()

        val session = rtcClient.lastCall?.lastMediaSession!!
        assertThat(session.onHoldCalls).containsExactly(true)
        assertThat(session.cameraEnabledCalls).doesNotContain(true)

        controller.setOnHold(false)
        runCurrent()
        assertThat(session.cameraEnabledCalls.last()).isTrue()
    }

    @Test
    fun `the next call does not start on hold`() = runTest {
        val (controller, _) = aConnectedCall()
        controller.setOnHold(true)
        runCurrent()
        controller.hangUp()
        runCurrent()

        controller.startCall(aCallData(isAudioCall = true))
        runCurrent()

        assertThat(controller.state.value?.isOnHold).isFalse()
    }

    private fun TestScope.aConnectedCall(
        rtcClient: FakeMatrixRtcClient = FakeMatrixRtcClient(),
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        isScreenSharingEnabled: Boolean = false,
        isDeveloperModeEnabled: Boolean = true,
        withCamera: Boolean = false,
        grantsCamera: Boolean = true,
    ): Pair<DefaultElementCallController, FakeMatrixRtcMediaSession> {
        val controller = createController(
            rtcClient = rtcClient,
            platform = platform,
            isScreenSharingEnabled = isScreenSharingEnabled,
            isDeveloperModeEnabled = isDeveloperModeEnabled,
        )
        controller.setMicrophonePermissionGranted(true)
        runCurrent()
        if (grantsCamera) {
            controller.setCameraPermissionGranted(true)
            runCurrent()
            if (!withCamera) controller.setCameraEnabled(false)
            runCurrent()
        }
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        return controller to rtcClient.lastCall?.lastMediaSession!!
    }

    private fun aCallData(isAudioCall: Boolean) = ElementCallData(
        roomId = A_ROOM_ID,
        intent = if (isAudioCall) MatrixRtcCallIntent.AUDIO else MatrixRtcCallIntent.VIDEO,
        isStartingCall = true,
        isDm = false,
        skipsLobby = true,
    )

    private fun TestScope.createController(
        rtcClient: FakeMatrixRtcClient = FakeMatrixRtcClient(),
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        isAudioCall: Boolean = true,
        isScreenSharingEnabled: Boolean = false,
        isDeveloperModeEnabled: Boolean = true,
    ): DefaultElementCallController {
        val controller = DefaultElementCallController(
            scope = backgroundScope,
            platform = platform,
            rtcClient = rtcClient,
            audioDeviceController = FakeCallAudioDeviceController(),
            audioFocus = FakeAudioFocus(requestAudioFocusResult = {}, releaseAudioFocusResult = {}),
            lifecycleListener = FakeElementCallLifecycleListener(),
            roomContextProvider = FakeElementCallRoomContextProvider(
                roomContext = ElementCallRoomContext(displayName = "A room", isDm = false, members = emptyMap()),
            ),
            options = ElementCallOptions(isScreenSharingEnabled = isScreenSharingEnabled, isDeveloperModeEnabled = isDeveloperModeEnabled),
            preferencesStore = FakeElementCallPreferencesStore(),
            analytics = NoOpElementCallAnalytics,
            ownUserId = A_USER_ID,
        )
        controller.startCall(aCallData(isAudioCall))
        runCurrent()
        return controller
    }
}
