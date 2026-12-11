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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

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
        ui.onNodeWithText("Máy chủ riêng").performScrollTo().performClick()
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

    @Test fun lanFromBrowser() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cocomicTestLan") == "true")
        ui.onNodeWithText("Tạo phòng").performScrollTo().performClick()
        val firstCertificate: ByteArray
        val firstLink: String
        try {
            ui.waitUntil(25_000) {
                val room = MicService.current.value.room
                room?.joinUrl != null || room?.message != null
            }
            val state = MicService.current.value
            val link = requireNotNull(state.room?.joinUrl) { state.room?.message ?: "LAN room missing" }
            val trust = requireNotNull(state.lanTrust)
            firstCertificate = trust.certificate
            firstLink = link
            ui.onNodeWithContentDescription("Mã QR vào phòng CocoMic").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("QR cài iPhone").performScrollTo().performClick()
            ui.onNodeWithContentDescription("Mã QR tải hồ sơ HTTPS trên iPhone").assertIsDisplayed()
            val setup = requireNotNull(MicService.current.value.iphoneSetupUrl)
            val page = fetchLanHttp(setup)
            assertTrue(page.startsWith("HTTP/1.1 200"))
            assertTrue(page.contains("Tải hồ sơ HTTPS") && page.contains("href=\"$link\""))
            assertTrue(page.contains("Cache-Control: no-store", ignoreCase = true))
            val profileUrl = "$setup/CocoMic-LAN.mobileconfig"
            val profile = fetchLanHttp(profileUrl)
            assertTrue(profile.startsWith("HTTP/1.1 200"))
            assertTrue(profile.contains("Content-Type: application/x-apple-aspen-config", ignoreCase = true))
            assertTrue(profile.endsWith(trust.appleProfile.toString(Charsets.UTF_8)))
            assertTrue(profile.contains(Base64.getEncoder().encodeToString(trust.certificate)))
            assertTrue(fetchLanHttp(setup.substringBeforeLast('/') + "/unknown/CocoMic-LAN.mobileconfig")
                .startsWith("HTTP/1.1 404"))
            val ca = CertificateFactory.getInstance("X.509").generateCertificate(trust.certificate.inputStream())
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setCertificateEntry("test-room", ca)
            }
            val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(store)
            }.trustManagers.filterIsInstance<X509TrustManager>().single()
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
            val health = Request.Builder().url(link.substringBefore('#') + "health").build()
            val withoutCa = runCatching { OkHttpClient().newCall(health).execute().close() }.exceptionOrNull()
            assertTrue("A fresh client must reject the room CA", withoutCa is javax.net.ssl.SSLHandshakeException)
            val client = OkHttpClient.Builder().sslSocketFactory(tls.socketFactory, manager).build()
            val spki = client.newCall(health).execute().use { response ->
                assertEquals("ok", response.body?.string())
                val key = requireNotNull(response.handshake).peerCertificates.first().publicKey.encoded
                Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(21, Bundle().apply {
                putString("cocomicLanLink", link)
                putString("cocomicLanSpki", spki)
                putString("cocomicIphoneSetup", setup)
            })
            ui.waitUntil(25_000) { MicService.current.value.room?.mics?.any { it.connection == MicConnection.PENDING } == true }
            ui.onNodeWithText("Đóng QR").performClick()
            ui.waitUntil(5_000) { MicService.current.value.iphoneSetupUrl == null }
            assertTrue(fetchLanHttp(profileUrl).startsWith("HTTP/1.1 404"))
            ui.onNodeWithText("Chấp nhận").performScrollTo().performClick()
            ui.waitUntil(25_000) { wirelessAudioReady(1) && MicService.current.value.diagnostics.inputPeak > 0.003f }
            ui.activityRule.scenario.recreate()
            ui.waitUntil(6_000) { wirelessAudioReady(1) && MicService.current.value.room?.joinUrl == link }
        } finally {
            stop("Đóng phòng")
        }
        ui.onNodeWithText("Tạo phòng").performScrollTo().performClick()
        try {
            ui.waitUntil(15_000) { MicService.current.value.room?.joinUrl != null }
            val state = MicService.current.value
            assertTrue("A new room must use a fresh link", state.room?.joinUrl != firstLink)
            assertArrayEquals(firstCertificate, requireNotNull(state.lanTrust).certificate)
        } finally {
            stop("Đóng phòng")
        }
    }

    private fun fetchLanHttp(url: String): String {
        val endpoint = URI(url)
        assertEquals("http", endpoint.scheme)
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(endpoint.host, endpoint.port), 3_000)
            socket.soTimeout = 3_000
            val request = "GET ${endpoint.rawPath} HTTP/1.1\r\nHost: ${endpoint.rawAuthority}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }
    }

    @Test fun rejectsUntrustedServer() {
        val endpoint = InstrumentationRegistry.getArguments().getString("cocomicUntrusted")
        assumeTrue("Use the Node harness for the certificate test", !endpoint.isNullOrBlank())
        ui.onNodeWithText("Máy chủ riêng").performScrollTo().performClick()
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
        ui.onNodeWithText("Máy chủ riêng").performScrollTo().performClick()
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
