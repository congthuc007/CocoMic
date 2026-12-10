package com.kaius.cocomic

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class CocoMicSmokeTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) {
        GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    } else GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @get:Rule(order = 1)
    val ui = createAndroidComposeRule<MainActivity>()

    @Test fun localSpeakerSession() {
        ui.onNodeWithText("Tác giả · Nguyễn Công Thức").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Bật mic").performScrollTo().performClick()
        ui.waitUntil(15_000) {
            MicService.current.value.session == Session.RUNNING && MicService.current.value.diagnostics.routeReady
        }
        ui.onNodeWithText("Tắt tiếng").performClick()
        ui.waitUntil(5_000) { MicService.current.value.muted }
        ui.onNodeWithText("Bỏ tắt tiếng").performClick()
        ui.waitUntil(5_000) { !MicService.current.value.muted }
        stop("Tắt mic")
    }

    @Test fun wirelessFromBrowser() {
        val endpoint = InstrumentationRegistry.getArguments().getString("cocomicLoopback")
        assumeTrue("Use the Node browser harness for the wireless smoke test", !endpoint.isNullOrBlank())
        ui.onNodeWithText("Máy chủ HTTPS").performScrollTo().performTextReplacement(requireNotNull(endpoint))
        ui.onNodeWithText("Tạo phòng").performScrollTo().performClick()
        ui.waitUntil(15_000) { MicService.current.value.room?.joinUrl != null }
        val link = requireNotNull(MicService.current.value.room?.joinUrl)
        InstrumentationRegistry.getInstrumentation().sendStatus(20, Bundle().apply { putString("cocomicRoomUrl", link) })

        repeat(2) { admitted ->
            ui.waitUntil(20_000) {
                val mics = MicService.current.value.room?.mics.orEmpty()
                mics.any { it.connection == MicConnection.PENDING } &&
                    mics.count { it.connection != MicConnection.PENDING } == admitted
            }
            ui.onAllNodesWithText("Chấp nhận")[0].performScrollTo().performClick()
        }
        ui.waitUntil(25_000) {
            val state = MicService.current.value
            state.diagnostics.routeReady && state.diagnostics.inputPeak > 0.003f &&
                state.room?.mics?.count { it.active && it.connection == MicConnection.CONNECTED } == 2
        }
        stop("Đóng phòng")
    }

    private fun stop(label: String) {
        ui.onNodeWithText(label).performScrollTo().performClick()
        ui.waitUntil(8_000) { MicService.current.value.session == Session.IDLE }
        ui.onNodeWithText("Bật mic").assertIsDisplayed()
    }
}
