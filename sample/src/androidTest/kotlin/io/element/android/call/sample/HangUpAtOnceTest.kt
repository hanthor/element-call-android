/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.sample

import android.Manifest
import android.app.ActivityManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.impl.ElementCallStack
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.FakeMatrixBackend
import io.element.android.call.test.FakeMatrixRtcClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The call's real foreground service, which only the system can start and stop. */
@RunWith(AndroidJUnit4::class)
class HangUpAtOnceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before
    fun grantPermissions() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
    }

    /** The system ends an app that stops a foreground service before it has shown its notification. */
    @Test
    fun hangingUpBeforeTheServiceIsUpDoesNotEndTheApp() {
        val scope = MainScope()
        val stack = aStack(scope)
        ActivityScenario.launch(SampleActivity::class.java).use {
            repeat(ROUNDS) { stack.callAndHangUpAtOnce() }
        }
        stack.close()
        scope.cancel()
    }

    /** As a logout right after a call: the service then finds no stack to show a call of. */
    @Test
    fun closingTheStackBeforeTheServiceIsUpDoesNotEndTheApp() {
        val scope = MainScope()
        ActivityScenario.launch(SampleActivity::class.java).use {
            repeat(ROUNDS) {
                val stack = aStack(scope)
                scope.launch {
                    stack.controller.state.dropWhile { it == null }.first { it == null }
                    stack.close()
                }
                stack.callAndHangUpAtOnce()
            }
        }
        scope.cancel()
    }

    private fun aStack(scope: CoroutineScope) = ElementCallStack.Builder(context, FakeMatrixBackend())
        .rtcClient(FakeMatrixRtcClient(joinGate = CompletableDeferred()))
        .build(scope)

    private fun ElementCallStack.callAndHangUpAtOnce() {
        instrumentation.runOnMainSync {
            controller.startCall(ElementCallData(roomId = A_ROOM_ID, intent = MatrixRtcCallIntent.AUDIO, isStartingCall = true, isDm = true))
            controller.setMicrophonePermissionGranted(true)
            controller.hangUp()
        }
        instrumentation.waitForIdleSync()
        // The system's verdict comes a moment after the stop.
        SystemClock.sleep(SETTLE_MS)
        check(controller.state.value == null) { "The call is still there" }
        waitUntil("the service stops") { !isServiceRunning() }
    }

    @Suppress("DEPRECATION") // Still answers for an app's own services, and nothing else does.
    private fun isServiceRunning(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className.endsWith(".ElementCallForegroundService") }

    private companion object {
        const val ROUNDS = 8
        const val SETTLE_MS = 500L
    }
}
