// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.adb

internal object LoopbackAdbPort {
    private val ipv4 = Regex("""tcp:127\.0\.0\.1:(\d+)""")
    private const val PROC_LISTEN_STATE = "0A"
    private val PROC_LOOPBACK_V4 = setOf("0100007F", "7F000001")
    private val PROC_LOOPBACK_V6 = setOf(
        "00000000000000000000000001000000",
        "00000000000000000000000000000001",
        "0000000000000000FFFF00000100007F"
    )

    private fun configuredPort(config: String): Int? =
        config.trim().split(',').mapNotNull { ipv4.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }
            .distinct().singleOrNull()?.takeIf { it in 1..65535 }

    /** Trust an explicitly configured loopback socket only when it is actually listening there. */
    fun verified(config: String, sockets: String): Int? {
        val port = configuredPort(config) ?: return null
        val endpoints = sockets.lineSequence().map { it.trim().split(Regex("\\s+")) }
            .filter { it.firstOrNull() == "LISTEN" }
            .mapNotNull { it.getOrNull(3) }
            .filter { it.endsWith(":$port") }
            .toList()
        val local = "127.0.0.1:$port"
        return port.takeIf { local in endpoints && endpoints.all { it == local || it == "[::1]:$port" } }
    }

    /**
     * Same verification using `/proc/net/tcp` and `/proc/net/tcp6`, which exist on all stock
     * Android user builds where `/system/bin/ss` is absent.
     */
    fun verifiedFromProcNet(config: String, tcp4: String, tcp6: String = ""): Int? {
        val port = configuredPort(config) ?: return null
        val hexPort = "%04X".format(port)
        var foundLoopbackV4 = false
        fun scan(table: String, loopbackAddrs: Set<String>, isV4: Boolean): Boolean {
            for (line in table.lineSequence().drop(1)) {
                val cols = line.trim().split(Regex("\\s+"))
                if (cols.size < 4 || !cols[3].equals(PROC_LISTEN_STATE, ignoreCase = true)) continue
                val local = cols[1]
                val colon = local.indexOf(':')
                if (colon <= 0) continue
                if (!local.substring(colon + 1).equals(hexPort, ignoreCase = true)) continue
                val ipHex = local.substring(0, colon).uppercase()
                if (ipHex !in loopbackAddrs) return false
                if (isV4) foundLoopbackV4 = true
            }
            return true
        }
        if (!scan(tcp4, PROC_LOOPBACK_V4, isV4 = true)) return null
        if (tcp6.isNotBlank() && !scan(tcp6, PROC_LOOPBACK_V6, isV4 = false)) return null
        return port.takeIf { foundLoopbackV4 }
    }
}
