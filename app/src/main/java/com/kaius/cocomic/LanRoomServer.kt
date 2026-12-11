package com.kaius.cocomic

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory
import io.netty.handler.ssl.SslContextBuilder
import io.netty.handler.ssl.SslProvider
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.util.Collections
import java.util.concurrent.TimeUnit

internal fun lanAddress(context: Context): Inet4Address? {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    // The host can use Wi-Fi even when Android's default internet route is cellular.
    @Suppress("DEPRECATION")
    val networks = manager.allNetworks
    for (network in networks) {
        val capabilities = manager.getNetworkCapabilities(network) ?: continue
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
        manager.getLinkProperties(network)?.linkAddresses.orEmpty().asSequence()
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { it.isSiteLocalAddress }?.let { return it }
    }
    // Android does not expose the downstream hotspot as a ConnectivityManager network.
    return Collections.list(NetworkInterface.getNetworkInterfaces()).asSequence()
        .filter { it.isUp && HOTSPOT_INTERFACE.matches(it.name) }
        .flatMap { Collections.list(it.inetAddresses).asSequence() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
}

private val HOTSPOT_INTERFACE = Regex("(wlan|ap|swlan|softap)\\d+")

internal class LanRoomServer private constructor(
    val origin: HttpUrl,
    val certificates: LanCertificates,
    val hostToken: String,
    val client: OkHttpClient,
    private val listener: Channel,
    private val clients: DefaultChannelGroup,
    private val group: NioEventLoopGroup,
    private val iphoneProfiles: IphoneProfileSetup?,
) : AutoCloseable {
    fun openIphoneSetup(room: HttpUrl): String? = iphoneProfiles?.open(room)

    fun revokeIphoneSetup() { iphoneProfiles?.revoke() }

    override fun close() {
        iphoneProfiles?.close()
        listener.close()
        clients.close()
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS)
    }

    companion object {
        const val HOST_HEADER = "X-CocoMic-Host"

        fun start(context: Context, address: Inet4Address): LanRoomServer {
            require(address.isSiteLocalAddress || (BuildConfig.DEBUG && address.isLoopbackAddress))
            val certificates = LanCertificates.issue(address)
            val (clientTls, trust) = certificates.clientTrust()
            val client = OkHttpClient.Builder().sslSocketFactory(clientTls.socketFactory, trust)
                .proxy(Proxy.NO_PROXY).followRedirects(false)
                .pingInterval(20, TimeUnit.SECONDS).build()
            val tls = SslContextBuilder.forServer(certificates.serverKey, certificates.server, certificates.ca)
                .sslProvider(SslProvider.JDK).build()
            val hostToken = lanToken()
            val group = NioEventLoopGroup(1)
            val clients = DefaultChannelGroup(group.next(), true)
            val signaling = LanSignaling()
            try {
                val listener = ServerBootstrap().group(group).channel(NioServerSocketChannel::class.java)
                    .childHandler(object : ChannelInitializer<SocketChannel>() {
                        override fun initChannel(channel: SocketChannel) {
                            if (clients.size >= 24) {
                                channel.close()
                                return
                            }
                            clients.add(channel)
                            val authority = "${address.hostAddress}:${channel.localAddress().port}"
                            channel.pipeline()
                                .addLast(tls.newHandler(channel.alloc()).apply { handshakeTimeoutMillis = 8_000 })
                                .addLast(IdleStateHandler(45, 0, 0))
                                .addLast(HttpServerCodec(2048, 4096, 8192))
                                .addLast(HttpObjectAggregator(8192))
                                .addLast(LanRequestHandler(context, authority, hostToken, signaling))
                        }
                    }).bind(InetSocketAddress(address, 0)).syncUninterruptibly().channel()
                val port = (listener.localAddress() as InetSocketAddress).port
                val iphoneProfiles = runCatching { IphoneProfileSetup(address, group, certificates) }.getOrNull()
                group.next().scheduleAtFixedRate(signaling::expire, 1, 1, TimeUnit.SECONDS)
                return LanRoomServer("https://${address.hostAddress}:$port/".toHttpUrl(),
                    certificates, hostToken, client, listener, clients, group, iphoneProfiles)
            } catch (failure: Exception) {
                clients.close()
                group.shutdownGracefully(0, 2, TimeUnit.SECONDS)
                throw failure
            }
        }
    }
}

private class LanRequestHandler(
    private val context: Context,
    private val authority: String,
    private val hostToken: String,
    private val signaling: LanSignaling,
) : SimpleChannelInboundHandler<Any>() {
    private var handshake: WebSocketServerHandshaker? = null
    private var connection: LanSignaling.Connection? = null

    override fun channelRead0(ctx: ChannelHandlerContext, message: Any) {
        when (message) {
            is FullHttpRequest -> handleHttp(ctx, message)
            is TextWebSocketFrame -> connection?.let { signaling.receive(it, message.text()) }
            is CloseWebSocketFrame -> handshake?.close(ctx.channel(), message.retain()) ?: ctx.close()
            is PingWebSocketFrame -> ctx.writeAndFlush(PongWebSocketFrame(message.content().retain()))
            is PongWebSocketFrame -> Unit
            is BinaryWebSocketFrame -> ctx.close()
        }
    }

    private fun handleHttp(ctx: ChannelHandlerContext, request: FullHttpRequest) {
        val origin = "https://$authority"
        val source = request.headers().get(HttpHeaderNames.ORIGIN)
        if (!request.decoderResult().isSuccess || request.headers().get(HttpHeaderNames.HOST) != authority ||
            (source != null && source != origin)) {
            return respond(ctx, HttpResponseStatus.FORBIDDEN)
        }
        if (request.method() != HttpMethod.GET) return respond(ctx, HttpResponseStatus.METHOD_NOT_ALLOWED)
        if (request.uri() == "/ws" && request.headers().containsValue(HttpHeaderNames.UPGRADE, "websocket", true)) {
            val host = request.headers().get(LanRoomServer.HOST_HEADER) == hostToken
            if (!host && source != origin) return respond(ctx, HttpResponseStatus.FORBIDDEN)
            val factory = WebSocketServerHandshakerFactory("wss://$authority/ws", null, false, 32 * 1024)
            val upgrade = factory.newHandshaker(request)
                ?: return respond(ctx, HttpResponseStatus.BAD_REQUEST)
            ctx.pipeline().addBefore(ctx.name(), "websocket-fragments", WebSocketFrameAggregator(32 * 1024))
            handshake = upgrade
            upgrade.handshake(ctx.channel(), request).addListener { result ->
                if (!result.isSuccess) ctx.close()
            }
            val peer = signaling.open(ctx.channel(), host)
            connection = peer
            ctx.executor().schedule({ if (!peer.joined) ctx.close() }, 12, TimeUnit.SECONDS)
            ctx.executor().scheduleAtFixedRate({
                if (ctx.channel().isActive) ctx.writeAndFlush(PingWebSocketFrame())
            }, 20, 20, TimeUnit.SECONDS).let { task -> ctx.channel().closeFuture().addListener { task.cancel(false) } }
            return
        }
        if (request.uri() == "/health") return respond(ctx, HttpResponseStatus.OK, "ok".toByteArray())
        val (file, type) = ASSETS[request.uri().substringBefore('?')]
            ?: return respond(ctx, HttpResponseStatus.NOT_FOUND)
        val data = context.assets.open(file).use { it.readBytes() }
        respond(ctx, HttpResponseStatus.OK, data, type)
    }

    private fun respond(ctx: ChannelHandlerContext, status: HttpResponseStatus, content: ByteArray = byteArrayOf(),
        type: String = "text/plain; charset=utf-8") {
        val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(content))
        response.headers()
            .set(HttpHeaderNames.CONTENT_TYPE, type)
            .setInt(HttpHeaderNames.CONTENT_LENGTH, content.size)
            .set(HttpHeaderNames.CONNECTION, "close")
            .set(HttpHeaderNames.CACHE_CONTROL, "no-store")
            .set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; " +
                "connect-src 'self' wss://$authority; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
            .set("Permissions-Policy", "microphone=(self), camera=()")
            .set("Referrer-Policy", "no-referrer")
            .set("X-Content-Type-Options", "nosniff")
        ctx.writeAndFlush(response).addListener { ctx.close() }
    }

    override fun userEventTriggered(ctx: ChannelHandlerContext, evt: Any) {
        if (evt is IdleStateEvent) ctx.close() else ctx.fireUserEventTriggered(evt)
    }

    override fun channelInactive(ctx: ChannelHandlerContext) {
        connection?.let(signaling::disconnect)
        super.channelInactive(ctx)
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) { ctx.close() }

    companion object {
        private const val JS = "text/javascript; charset=utf-8"
        private const val CSS = "text/css; charset=utf-8"
        private const val HTML = "text/html; charset=utf-8"
        private val ASSETS = mapOf(
            "/" to ("index.html" to HTML),
            "/mic.js" to ("mic.js" to JS),
            "/mic.css" to ("mic.css" to CSS),
            "/latency" to ("latency.html" to HTML),
            "/latency.css" to ("latency.css" to CSS),
            "/latency.mjs" to ("latency.mjs" to JS),
            "/latency-report.mjs" to ("latency-report.mjs" to JS),
            "/latency-analysis.mjs" to ("latency-analysis.mjs" to JS),
        )
    }
}
