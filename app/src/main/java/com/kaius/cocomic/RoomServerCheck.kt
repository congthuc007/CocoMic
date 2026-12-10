package com.kaius.cocomic

import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal enum class RoomServerCheck(val message: String) {
    READY("Máy chủ CocoMic đã phản hồi."),
    INVALID_ADDRESS("Nhập địa chỉ HTTPS của máy chủ, ví dụ https://mic.example.com."),
    UNEXPECTED_RESPONSE("Địa chỉ này chưa trả về phản hồi kiểm tra của CocoMic."),
    TLS("Android không xác thực được HTTPS. Kiểm tra chứng chỉ và địa chỉ máy chủ."),
    NAME("Không tìm được địa chỉ máy chủ. Kiểm tra tên miền và DNS."),
    TIMEOUT("Máy chủ phản hồi quá chậm. Kiểm tra kết nối rồi thử lại."),
    UNREACHABLE("Không kết nối được máy chủ. Kiểm tra Wi‑Fi, địa chỉ và cổng."),
}

private val checkClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .callTimeout(5, TimeUnit.SECONDS)
    .build()

internal suspend fun checkRoomServer(origin: HttpUrl): RoomServerCheck = suspendCancellableCoroutine { continuation ->
    val url = origin.newBuilder().encodedPath("/health").build()
    val call = checkClient.newCall(Request.Builder().url(url).build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            continuation.resume(checkFailure(error))
        }

        override fun onResponse(call: Call, response: Response) {
            val status = try {
                response.use {
                    if (it.isSuccessful && it.peekBody(32).string().trim() == "ok") RoomServerCheck.READY
                    else RoomServerCheck.UNEXPECTED_RESPONSE
                }
            } catch (error: IOException) {
                checkFailure(error)
            }
            continuation.resume(status)
        }
    })
}

private fun checkFailure(error: IOException): RoomServerCheck = when (error) {
    is SSLException -> RoomServerCheck.TLS
    is UnknownHostException -> RoomServerCheck.NAME
    is InterruptedIOException -> RoomServerCheck.TIMEOUT
    else -> RoomServerCheck.UNREACHABLE
}
