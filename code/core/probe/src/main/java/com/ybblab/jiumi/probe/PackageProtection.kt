// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

/** Never infer vendor protection from a generic DELETE_FAILED_INTERNAL_ERROR. */
internal object PackageProtection {
    private val line = Regex("""(\d+)\.(\d{3})\s+(\d+)\s+\d+\s+W\s+(.+)""")

    fun evidence(log: String, pid: Int, pkg: String, disable: Boolean, start: Long, end: Long): String? {
        val expected = if (disable) "OplusForbidHideOrDisableManager: Cannot disable protect app $pkg"
            else "OplusForbidUninstallAppManager: Cannot uninstall customize protect app $pkg"
        return expected.takeIf {
            log.lineSequence().any {
                val match = line.matchEntire(it.trim()) ?: return@any false
                val (seconds, millis, source, message) = match.destructured
                source == pid.toString() && message == expected &&
                    (seconds.toLongOrNull() ?: return@any false) * 1000 + millis.toLong() in start..end
            }
        }
    }

    fun query(pkg: String, disable: Boolean, start: Long): String? = runCatching {
        val end = System.currentTimeMillis()
        val pid = Shell.run(listOf("pidof", "system_server"), timeoutMs = 1000).output.trim().toInt()
        val log = Shell.run(listOf("logcat", "-d", "-b", "system", "--pid=$pid", "-v", "epoch",
            "-t", "256", "OplusForbidHideOrDisableManager:W", "OplusForbidUninstallAppManager:W", "*:S"),
            timeoutMs = 1500)
        if (log.exitCode == 0) evidence(log.output, pid, pkg, disable, start, end) else null
    }.getOrNull()
}
