package com.kaius.cocomic

import android.os.SystemClock
import io.netty.channel.Channel
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

private val random = SecureRandom()
internal fun lanToken(): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(ByteArray(12).also(random::nextBytes))

// All calls run on the listener's single event loop.
internal class LanSignaling {
    internal class Connection(val channel: Channel, val canHost: Boolean) {
        var joined = false
        var peer: String? = null
        var windowEnds = 0L
        var budget = 0

        fun send(type: String, vararg fields: Pair<String, Any>) {
            if (!channel.isActive) return
            if (!channel.isWritable) { channel.close(); return }
            val json = JSONObject().put("type", type)
            for ((key, value) in fields) json.put(key, value)
            channel.writeAndFlush(TextWebSocketFrame(json.toString()))
        }

        fun close() {
            if (channel.isActive) channel.writeAndFlush(CloseWebSocketFrame(1000, "room ended"))
                .addListener { channel.close() }
        }
    }

    private class Mic(val id: String, val name: String, var connection: Connection?) {
        val resume = lanToken()
        var admitted = false
        var active = false
        var reconnectUntil = 0L

        fun description() = JSONObject().put("peer", id).put("name", name)
            .put("admitted", admitted).put("active", active)
    }

    private class Room(var host: Connection?, val expires: Long) {
        val id = lanToken()
        val resume = lanToken()
        val mics = linkedMapOf<String, Mic>()
        var reconnectUntil = 0L
    }

    private var room: Room? = null

    fun open(channel: Channel, canHost: Boolean) = Connection(channel, canHost)

    fun receive(connection: Connection, text: String) {
        val now = SystemClock.elapsedRealtime()
        if (now >= connection.windowEnds) {
            connection.windowEnds = now + 10_000
            connection.budget = 120
        }
        if (--connection.budget < 0) return connection.close()
        val message = try { JSONObject(text) } catch (_: JSONException) {
            return connection.send("error", "code" to "bad_message")
        }
        val type = message.opt("type") as? String
            ?: return connection.send("error", "code" to "bad_message")
        expire()
        if (!connection.joined) return join(connection, type, message, now)

        val active = room ?: return
        val peerId = connection.peer
        val isHost = peerId == null
        if (isHost && active.host !== connection) return
        if (isHost && type == "room.close") return finish(active)
        val mic = active.mics[peerId ?: message.optString("peer")]
            ?: return connection.send("error", "code" to "peer_missing")
        if (!isHost && mic.connection !== connection) return
        when {
            isHost && type == "mic.admit" -> if (!mic.admitted) {
                mic.admitted = true
                mic.connection?.send("mic.admitted")
            }
            isHost && type == "mic.kick" -> {
                mic.connection?.send("mic.removed")
                mic.connection?.close()
                remove(active, mic)
            }
            !isHost && type == "mic.leave" -> {
                remove(active, mic)
                connection.close()
            }
            !mic.admitted -> connection.send("error", "code" to "awaiting_admission")
            else -> relay(connection, active, mic, type, message, isHost)
        }
    }

    private fun join(connection: Connection, type: String, msg: JSONObject, now: Long) {
        fun fail(code: String) = connection.send("error", "code" to code)
        if (type == "create") {
            if (!connection.canHost || room != null) return fail("capacity")
            val current = Room(connection, now + 4 * 60 * 60_000L)
            room = current
            connection.joined = true
            return connection.send("room.created", "room" to current.id, "resume" to current.resume)
        }
        val current = room?.takeIf { msg.opt("room") == it.id } ?: return fail("room_missing")
        when (type) {
            "room.resume" -> {
                if (!connection.canHost || msg.opt("resume") != current.resume) return fail("room_missing")
                val previous = current.host
                current.host = connection
                connection.joined = true
                previous?.close()
                connection.send("room.resumed", "room" to current.id,
                    "mics" to JSONArray(current.mics.values.map { it.description() }))
            }
            "mic.resume" -> {
                val mic = current.mics[msg.optString("peer")]?.takeIf { msg.opt("resume") == it.resume }
                    ?: return fail("room_missing")
                val previous = mic.connection
                mic.connection = connection
                connection.joined = true
                connection.peer = mic.id
                previous?.close()
                connection.send("mic.resumed", "admitted" to mic.admitted)
            }
            "join" -> {
                val host = current.host ?: return fail("host_offline")
                val name = msg.opt("name") as? String ?: return fail("bad_message")
                if (current.mics.size >= 4) return fail("room_full")
                val mic = Mic(lanToken(), name.trim().take(24).ifBlank { "Mic" }, connection)
                current.mics[mic.id] = mic
                connection.joined = true
                connection.peer = mic.id
                connection.send("room.waiting", "peer" to mic.id, "resume" to mic.resume)
                host.send("mic.pending", "peer" to mic.id, "name" to mic.name)
            }
            else -> fail("bad_message")
        }
    }

    private fun relay(connection: Connection, room: Room, mic: Mic, type: String, msg: JSONObject, isHost: Boolean) {
        fun invalid() = connection.send("error", "code" to "bad_message")
        val to = if (isHost) mic.connection else room.host
        when (type) {
            if (isHost) "rtc.answer" else "rtc.offer" -> {
                val sdp = (msg.opt("sdp") as? String)?.takeIf { it.length <= 24 * 1024 } ?: return invalid()
                if (to == null && !isHost) return connection.send("error", "code" to "peer_offline")
                to?.send(type, "peer" to mic.id, "sdp" to sdp)
            }
            "rtc.ice" -> {
                val candidate = (msg.opt("candidate") as? String)?.takeIf { it.length <= 2048 } ?: return invalid()
                val index = (msg.opt("index") as? Int)?.takeIf { it in 0..16 } ?: return invalid()
                val mid = msg.opt("mid") ?: JSONObject.NULL
                if (mid != JSONObject.NULL && (mid !is String || mid.length > 64)) return invalid()
                to?.send(type, "peer" to mic.id, "candidate" to candidate, "mid" to mid, "index" to index)
            }
            "mic.status" -> {
                if (isHost) return invalid()
                mic.active = msg.opt("active") as? Boolean ?: return invalid()
                to?.send(type, "peer" to mic.id, "active" to mic.active)
            }
            else -> invalid()
        }
    }

    fun disconnect(connection: Connection) {
        val current = room ?: return
        val until = SystemClock.elapsedRealtime() + 25_000
        if (current.host === connection) {
            current.host = null
            current.reconnectUntil = until
        } else {
            val mic = current.mics[connection.peer] ?: return
            if (mic.connection === connection) {
                mic.connection = null
                mic.reconnectUntil = until
            }
        }
    }

    fun expire() {
        val current = room ?: return
        val now = SystemClock.elapsedRealtime()
        if (now >= current.expires || (current.host == null && now >= current.reconnectUntil)) {
            finish(current)
        } else {
            current.mics.values.filter { it.connection == null && now >= it.reconnectUntil }
                .forEach { remove(current, it) }
        }
    }

    private fun remove(room: Room, mic: Mic) {
        room.mics.remove(mic.id)
        room.host?.send("mic.left", "peer" to mic.id)
    }

    private fun finish(current: Room) {
        room = null
        for (connection in listOfNotNull(current.host) + current.mics.values.mapNotNull { it.connection }) {
            connection.send("room.closed")
            connection.close()
        }
    }
}
