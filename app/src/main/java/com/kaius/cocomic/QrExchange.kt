package com.kaius.cocomic

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal object QrExchange {
    const val PAGE = "https://congthuc007.github.io/CocoMic/"
    const val ANSWER_PREFIX = "CMA1."
    const val MAX_CODE = 1800
    private const val MAX_SDP = 16_384
    private val answerCode = Regex("CMA1\\.([A-Za-z0-9_-]{16})\\.([A-Za-z0-9_-]+)")

    fun offer(id: String, sdp: String): String? {
        val bytes = sdp.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_SDP || !sdp.contains("\na=candidate:")) return null
        val compressed = ByteArrayOutputStream()
        GZIPOutputStream(compressed).use { it.write(bytes) }
        val data = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed.toByteArray())
        return "$PAGE#o=1.$id.$data".takeIf { it.length <= MAX_CODE }
    }

    fun answer(raw: String, id: String): String? {
        if (raw.length > MAX_CODE) return null
        val match = answerCode.matchEntire(raw.trim()) ?: return null
        if (match.groupValues[1] != id) return null
        return runCatching {
            val compressed = Base64.getUrlDecoder().decode(match.groupValues[2])
            GZIPInputStream(compressed.inputStream()).use { gzip ->
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(2048)
                while (true) {
                    val count = gzip.read(chunk)
                    if (count < 0) break
                    if (output.size() + count > MAX_SDP) return null
                    output.write(chunk, 0, count)
                }
                output.toString("UTF-8").takeIf { it.startsWith("v=0\r\n") && it.contains("\nm=audio ") }
            }
        }.getOrNull()
    }
}
