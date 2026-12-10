package com.kaius.cocomic

internal enum class MuteReason { NONE, MANUAL, ROUTE_CHANGED }

internal class MicOutputGate {
    private var routeReady = false

    @Volatile
    var muteReason = MuteReason.NONE
        private set

    @Synchronized
    fun updateRoute(ready: Boolean, deviceChanged: Boolean): Boolean {
        val interrupted = routeReady && (!ready || deviceChanged)
        if (interrupted) muteReason = MuteReason.ROUTE_CHANGED
        routeReady = ready
        return interrupted
    }

    @Synchronized
    fun disconnect() {
        routeReady = false
        muteReason = MuteReason.ROUTE_CHANGED
    }

    @Synchronized
    fun setMuted(muted: Boolean) {
        if (muted && muteReason == MuteReason.NONE) muteReason = MuteReason.MANUAL
        if (!muted && routeReady) muteReason = MuteReason.NONE
    }

    @Synchronized
    fun canOutput(): Boolean = routeReady && muteReason == MuteReason.NONE
}
