package com.vscodroid.chroot

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Answers one question: is something listening on 127.0.0.1:[port]? */
object PortProbe {
    fun isOpen(port: Int, timeoutMs: Int = 300): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
            true
        }
    } catch (_: IOException) {
        false
    }
}
