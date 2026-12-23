/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.sample

import android.Manifest
import android.app.ActivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.Stage
import io.element.android.call.api.ElementCallController
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.impl.ElementCallStack
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.FakeMatrixBackend
import io.element.android.call.test.FakeMatrixRtcClient
import io.element.android.call.ui.ElementCallActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Proof branch only: how soon after the start a hang up has to come, one call per process (`-e delay <ms>`). */
@RunWith(AndroidJUnit4::class)
class HangUpWindowProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val harness get() = (context.applicationContext as SampleApplication).harness

    @Before
    fun grantPermissions() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
    }

    /** As Element X places a call: the start, the grant it already holds, then the call screen (the sample's overlay opens it). */
    @Test
    fun hangUpAfterDelay() {
        val delay = InstrumentationRegistry.getArguments().getString("delay", "0").toLong()
        ActivityScenario.launch(SampleActivity::class.java).use {
            var startedAt = 0L
            instrumentation.runOnMainSync {
                harness.controller.startLab(JoiningCall(context, harness.scope))
                harness.controller.setMicrophonePermissionGranted(true)
                startedAt = SystemClock.elapsedRealtime()
                if (delay >= 0) Handler(Looper.getMainLooper()).postDelayed({ harness.controller.hangUp() }, delay)
            }
            var serviceUp = -1L
            var screenUp = -1L
            while (SystemClock.elapsedRealtime() - startedAt < WATCH_MS) {
                val now = SystemClock.elapsedRealtime() - startedAt
                if (serviceUp < 0 && isServiceForeground()) serviceUp = now
                if (delay < 0 && screenUp < 0 && activityIn<ElementCallActivity>(Stage.RESUMED) != null) screenUp = now
                SystemClock.sleep(2)
            }
            Log.i("HangUpProbe", "RESULT delay=$delay serviceUp=$serviceUp screenUp=$screenUp")
            instrumentation.runOnMainSync { harness.controller.hangUp() }
            SystemClock.sleep(500)
        }
    }

    @Suppress("DEPRECATION")
    private fun isServiceForeground(): Boolean =
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className.endsWith(".ElementCallForegroundService") && it.foreground }

    /** A call to a room that never answers the join. */
    private class JoiningCall(context: android.content.Context, scope: CoroutineScope) : SampleLiveCall {
        private val stack = ElementCallStack.Builder(context, FakeMatrixBackend())
            .rtcClient(FakeMatrixRtcClient(joinGate = CompletableDeferred()))
            .build(scope)
        override val controller: ElementCallController get() = stack.controller
        override fun start() = controller.startCall(
            ElementCallData(roomId = A_ROOM_ID, intent = MatrixRtcCallIntent.AUDIO, isStartingCall = true, isDm = true)
        )
        override fun close() = stack.close()
    }

    private companion object {
        const val WATCH_MS = 3_000L
    }
}
