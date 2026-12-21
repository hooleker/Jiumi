// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.adb

object AirAdbPortPolicy {
    private const val LEGACY_ADB_TCPIP_PORT = 5555

    // lastPort is a quick candidate while the same wireless debugging TLS service is still alive. After Wi-Fi drops or
    // changes, Android may have closed that service, so it is only tried first; on failure the current port from Settings/mDNS is used.
    fun connectPorts(lastPort: Int?, settingsPort: Int?): List<Int> = buildList {
        addIfValid(lastPort)
        addIfValid(settingsPort)
    }.distinct()

    private fun MutableList<Int>.addIfValid(port: Int?) {
        if (port != null && port in 1..65535 && port != LEGACY_ADB_TCPIP_PORT) add(port)
    }
}

internal fun readAdbPortProperty(name: String): Int? = runCatching {
    ProcessBuilder("/system/bin/getprop", name).start().inputStream.bufferedReader().use {
        it.readText().trim().toIntOrNull()?.takeIf { port -> port in 1..65535 }
    }
}.getOrNull()

/** A stale advertisement must not consume the chance to use a later endpoint. */
internal suspend fun <T> tryDiscoveredEndpoints(
    firstBatch: List<T>,
    nextBatch: suspend () -> List<T>?,
    mayContinue: () -> Boolean,
    attempt: suspend (T) -> Boolean,
): Boolean {
    val tried = HashSet<T>()
    var batch = firstBatch
    while (true) {
        for (endpoint in batch) {
            if (tried.add(endpoint) && attempt(endpoint)) return true
        }
        if (!mayContinue()) return false
        batch = nextBatch() ?: return false
    }
}
