package com.kaius.cocomic

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class RoomServerCheckTest {
    @Test fun `recognizes the current CocoMic health endpoint`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            assertEquals(RoomServerCheck.READY, runBlocking { checkRoomServer(server.url("/")) })
            assertEquals("/health", server.takeRequest().path)
        }
    }

    @Test fun `reports missing and unrelated health endpoints`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404).setBody("Not found"))
            server.enqueue(MockResponse().setBody("<html>Another service</html>"))
            repeat(2) {
                assertEquals(RoomServerCheck.UNEXPECTED_RESPONSE, runBlocking { checkRoomServer(server.url("/")) })
            }
        }
    }

    @Test fun `does not follow a health redirect`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/other"))
            server.enqueue(MockResponse().setBody("ok"))
            assertEquals(RoomServerCheck.UNEXPECTED_RESPONSE, runBlocking { checkRoomServer(server.url("/")) })
            assertEquals(1, server.requestCount)
        }
    }
}
