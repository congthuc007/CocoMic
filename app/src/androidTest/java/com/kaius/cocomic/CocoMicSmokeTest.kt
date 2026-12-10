package com.kaius.cocomic

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PatternMatcher
import android.os.SystemClock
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
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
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
        val includeHost = InstrumentationRegistry.getArguments().getString("cocomicIncludeHost") == "true"
        val hold = InstrumentationRegistry.getArguments().getString("cocomicHoldSeconds")?.toIntOrNull()?.coerceIn(0, 300) ?: 0
        ui.onNodeWithText("Máy chủ HTTPS").performScrollTo().performTextReplacement(requireNotNull(endpoint))
        ui.onNodeWithText("Kiểm tra máy chủ").performScrollTo().performClick()
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("Máy chủ CocoMic đã phản hồi.").fetchSemanticsNodes().isNotEmpty()
        }
        verifyMeasurementLink(endpoint)
        if (includeHost) ui.onNodeWithText("Dùng thêm mic máy chính").performScrollTo().performClick()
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
        ui.waitUntil(25_000) { wirelessAudioReady() && MicService.current.value.diagnostics.inputPeak > 0.003f }
        assertEquals(includeHost, MicService.current.value.diagnostics.hasLocalInput)
        var audibleAt = SystemClock.elapsedRealtime()
        repeat(hold * 5) {
            SystemClock.sleep(200)
            val info = MicService.current.value.diagnostics
            assertTrue("Both web mics and the selected output should stay active", wirelessAudioReady())
            assertEquals(includeHost, info.hasLocalInput)
            val now = SystemClock.elapsedRealtime()
            if (info.inputPeak > 0.003f) audibleAt = now
            assertTrue("There should be a measurable PCM signal at least every five seconds", now - audibleAt < 5_000)
        }
        stop("Đóng phòng")
    }

    private fun verifyMeasurementLink(endpoint: String) {
        val url = Uri.parse(endpoint)
        val instrument = InstrumentationRegistry.getInstrumentation()
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme(requireNotNull(url.scheme))
            addDataAuthority(requireNotNull(url.host), url.port.toString())
            addDataPath("/latency", PatternMatcher.PATTERN_LITERAL)
        }
        val monitor = instrument.addMonitor(filter, null, true)
        try {
            ui.onNodeWithText("Mở trang đo âm học").performScrollTo().performClick()
            assertEquals(1, monitor.hits)
        } finally { instrument.removeMonitor(monitor) }
    }

    private fun wirelessAudioReady(): Boolean {
        val state = MicService.current.value
        return state.diagnostics.routeReady && state.room?.mics?.count { it.active && it.connection == MicConnection.CONNECTED } == 2
    }

    private fun stop(label: String) {
        ui.onNodeWithText(label).performScrollTo().performClick()
        ui.waitUntil(8_000) { MicService.current.value.session == Session.IDLE }
        ui.onNodeWithText("Bật mic").assertIsDisplayed()
    }
}
