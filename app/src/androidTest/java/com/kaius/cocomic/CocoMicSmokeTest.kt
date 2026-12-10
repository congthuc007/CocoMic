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
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Tắt mic").performScrollTo().assertIsDisplayed()
        assertEquals(Session.RUNNING, MicService.current.value.session)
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
        val micCount = InstrumentationRegistry.getArguments().getString("cocomicMicCount")?.toIntOrNull()?.coerceIn(1, 4) ?: 2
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

        repeat(micCount) { admitted ->
            ui.waitUntil(20_000) {
                val mics = MicService.current.value.room?.mics.orEmpty()
                mics.any { it.connection == MicConnection.PENDING } &&
                    mics.count { it.connection != MicConnection.PENDING } == admitted
            }
            ui.onAllNodesWithText("Chấp nhận")[0].performScrollTo().performClick()
        }
        ui.waitUntil(25_000) { wirelessAudioReady(micCount) && MicService.current.value.diagnostics.inputPeak > 0.003f }
        assertEquals(includeHost, MicService.current.value.diagnostics.hasLocalInput)
        verifySignalingRecovery(link, micCount)
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { wirelessAudioReady(micCount) && MicService.current.value.room?.joinUrl == link }
        var audibleAt = SystemClock.elapsedRealtime()
        repeat(hold * 5) {
            SystemClock.sleep(200)
            val info = MicService.current.value.diagnostics
            assertTrue("All web mics and the selected output should stay active", wirelessAudioReady(micCount))
            assertEquals(includeHost, info.hasLocalInput)
            val now = SystemClock.elapsedRealtime()
            if (info.inputPeak > 0.003f) audibleAt = now
            assertTrue("There should be a measurable PCM signal at least every five seconds", now - audibleAt < 5_000)
        }
        stop("Đóng phòng")
    }

    @Test fun rejectsUntrustedServer() {
        val endpoint = InstrumentationRegistry.getArguments().getString("cocomicUntrusted")
        assumeTrue("Use the Node harness for the certificate test", !endpoint.isNullOrBlank())
        ui.onNodeWithText("Máy chủ HTTPS").performScrollTo().performTextReplacement(requireNotNull(endpoint))
        ui.onNodeWithText("Kiểm tra máy chủ").performScrollTo().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText(RoomServerCheck.TLS.message).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(Session.IDLE, MicService.current.value.session)
    }

    @Test fun createsRoomOverTrustedHttps() {
        val endpoint = InstrumentationRegistry.getArguments().getString("cocomicTrusted")
        assumeTrue("Set a trusted HTTPS origin on the test emulator", !endpoint.isNullOrBlank())
        val address = requireNotNull(endpoint)
        assertEquals("https", Uri.parse(address).scheme)
        ui.onNodeWithText("Máy chủ HTTPS").performScrollTo().performTextReplacement(address)
        ui.onNodeWithText("Kiểm tra máy chủ").performScrollTo().performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText(RoomServerCheck.READY.message).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Tạo phòng").performScrollTo().performClick()
        ui.waitUntil(15_000) { MicService.current.value.room?.joinUrl?.startsWith("${address.trimEnd('/')}/#room=") == true }
        stop("Đóng phòng")
    }

    private fun verifySignalingRecovery(joinUrl: String, micCount: Int) {
        val peers = MicService.current.value.room?.mics?.map { it.id }?.toSet()
        InstrumentationRegistry.getInstrumentation().sendStatus(21, Bundle().apply { putString("cocomicDropSignaling", "1") })
        ui.waitUntil(8_000) { MicService.current.value.room?.reconnecting == true }
        assertTrue("The current audio routes should survive a signaling outage", wirelessAudioReady(micCount))
        ui.waitUntil(15_000) {
            val current = MicService.current.value
            current.room?.reconnecting == false && current.diagnostics.inputPeak > 0.003f && wirelessAudioReady(micCount)
        }
        val resumed = MicService.current.value.room
        assertEquals(joinUrl, resumed?.joinUrl)
        assertEquals(peers, resumed?.mics?.map { it.id }?.toSet())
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

    private fun wirelessAudioReady(micCount: Int): Boolean {
        val state = MicService.current.value
        return state.diagnostics.routeReady && state.room?.mics?.count { it.active && it.connection == MicConnection.CONNECTED } == micCount
    }

    private fun stop(label: String) {
        ui.onNodeWithText(label).performScrollTo().performClick()
        ui.waitUntil(8_000) { MicService.current.value.session == Session.IDLE }
        ui.onNodeWithText("Bật mic").assertIsDisplayed()
    }
}
