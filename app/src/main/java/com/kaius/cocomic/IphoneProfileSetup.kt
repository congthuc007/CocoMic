package com.kaius.cocomic

import android.os.SystemClock
import io.netty.bootstrap.ServerBootstrap
import io.netty.buffer.Unpooled
import io.netty.channel.Channel
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.group.DefaultChannelGroup
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import okhttp3.HttpUrl
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

internal const val IPHONE_SETUP_MILLIS = 10 * 60_000L

/** The cleartext port serves only the temporary certificate setup. Rooms stay on HTTPS. */
internal class IphoneProfileSetup(
    address: Inet4Address,
    group: NioEventLoopGroup,
    certificates: LanCertificates,
) : AutoCloseable {
    private val available = AtomicReference<Ticket?>(null)
    private val clients = DefaultChannelGroup(group.next(), true)
    private val profile = certificates.appleProfile()
    private val listener: Channel = ServerBootstrap().group(group).channel(NioServerSocketChannel::class.java)
        .childHandler(object : ChannelInitializer<SocketChannel>() {
            override fun initChannel(channel: SocketChannel) {
                if (clients.size >= 8) {
                    channel.close()
                    return
                }
                clients.add(channel)
                val authority = "${address.hostAddress}:${channel.localAddress().port}"
                channel.pipeline()
                    .addLast(IdleStateHandler(8, 0, 0))
                    .addLast(HttpServerCodec(2048, 4096, 8192))
                    .addLast(HttpObjectAggregator(1024))
                    .addLast(SetupHandler(authority))
            }
        }).bind(InetSocketAddress(address, 0)).syncUninterruptibly().channel()

    fun open(room: HttpUrl): String {
        val path = "/iphone/${lanToken()}"
        available.set(Ticket(path, room, SystemClock.elapsedRealtime() + IPHONE_SETUP_MILLIS))
        val local = listener.localAddress() as InetSocketAddress
        return HttpUrl.Builder().scheme("http").host(room.host).port(local.port).encodedPath(path).build().toString()
    }

    fun revoke() { available.set(null) }

    override fun close() {
        revoke()
        listener.close()
        clients.close()
    }

    private data class Ticket(val path: String, val room: HttpUrl, val deadline: Long)

    private inner class SetupHandler(private val authority: String) : SimpleChannelInboundHandler<FullHttpRequest>() {
        override fun channelRead0(ctx: ChannelHandlerContext, request: FullHttpRequest) {
            val origin = request.headers().get(HttpHeaderNames.ORIGIN)
            if (!request.decoderResult().isSuccess || request.headers().get(HttpHeaderNames.HOST) != authority ||
                (origin != null && origin != "http://$authority")) {
                return respond(ctx, HttpResponseStatus.FORBIDDEN)
            }
            if (request.method() != HttpMethod.GET) return respond(ctx, HttpResponseStatus.METHOD_NOT_ALLOWED)
            val ticket = available.get()?.takeIf { SystemClock.elapsedRealtime() < it.deadline }
                ?: return respond(ctx, HttpResponseStatus.NOT_FOUND)
            val path = "${ticket.path}/CocoMic-LAN.mobileconfig"
            when (request.uri()) {
                path -> respond(ctx, HttpResponseStatus.OK, "application/x-apple-aspen-config", profile)
                ticket.path -> respond(ctx, HttpResponseStatus.OK, "text/html; charset=utf-8",
                    setupPage(path, ticket.room).toByteArray(Charsets.UTF_8))
                else -> respond(ctx, HttpResponseStatus.NOT_FOUND)
            }
        }

        private fun respond(ctx: ChannelHandlerContext, status: HttpResponseStatus,
            type: String = "text/plain; charset=utf-8", body: ByteArray = byteArrayOf()) {
            val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(body))
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, type)
                .setInt(HttpHeaderNames.CONTENT_LENGTH, body.size)
                .set(HttpHeaderNames.CONNECTION, "close")
                .set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                .set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; " +
                    "base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
                .set("Permissions-Policy", "microphone=(), camera=()")
                .set("Referrer-Policy", "no-referrer")
                .set("X-Content-Type-Options", "nosniff")
            ctx.writeAndFlush(response).addListener { ctx.close() }
        }

        override fun userEventTriggered(ctx: ChannelHandlerContext, evt: Any) {
            if (evt is IdleStateEvent) ctx.close() else ctx.fireUserEventTriggered(evt)
        }

        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) { ctx.close() }
    }
}

// Both URLs are generated by CocoMic from validated IP addresses, port numbers and random room IDs.
private fun setupPage(profile: String, room: HttpUrl): String = """
    <!doctype html>
    <html lang="vi">
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Cài mic CocoMic trên iPhone</title>
    <style>
        body{font:1.1rem/1.5 system-ui,sans-serif;background:#1c081b;color:#fff4fa;margin:0}
        main{max-width:36rem;margin:auto;padding:2rem 1.25rem}
        h1{line-height:1.15}
        a{display:block;background:#bcff00;color:#1c081b;border-radius:16px;padding:.8rem 1rem;
            text-align:center;text-decoration:none;font-weight:700}
        li+li{margin-top:.6rem}
    </style>
    <main>
        <h1>Cài mic CocoMic trên iPhone</h1>
        <p>Dùng Safari trên Wi-Fi tin cậy. Chỉ chấp nhận hồ sơ từ máy Android chính đang mở trước mặt bạn.</p>
        <a href="$profile">Tải hồ sơ HTTPS</a>
        <ol>
            <li>Trong <b>Cài đặt</b>, chọn <b>Đã tải về hồ sơ</b> và nhấn <b>Cài đặt</b>.</li>
            <li>Vào <b>Cài đặt → Cài đặt chung → Giới thiệu → Cài đặt tin cậy chứng nhận</b>.
                Bật tin cậy cho đúng chứng chỉ CocoMic của máy chính.</li>
            <li>Quay lại tab Safari này, mở phòng rồi nhấn <b>Tham gia phòng</b>.
                Sau khi máy chính chấp nhận, nhấn <b>Bật mic</b>.</li>
        </ol>
        <a href="$room">Mở phòng mic</a>
    </main>
    </html>
""".trimIndent()
