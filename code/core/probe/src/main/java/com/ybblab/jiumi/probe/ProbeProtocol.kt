// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

/** Contract shared by the app and the shell-identity monitor started from the same APK. */
object ProbeProtocol {
    const val VERSION = 32
    const val STOP_PARTIAL_TRACE = "partial_trace"
    const val SHELL_UID = 2000
    const val MAIN_CLASS = "com.ybblab.jiumi.probe.ProbeMain"
    const val PROCESS_NAME = "jiumi_probe"
    const val ACTION_READY = "com.ybblab.jiumi.action.PROBE_READY"
    /** Only holders of DUMP (the shell) may deliver the monitor binder. */
    const val SENDER_PERMISSION = "android.permission.DUMP"
    const val EXTRA_BINDER = "probe_binder"
    const val EXTRA_UID = "probe_uid"
    const val EXTRA_PROTOCOL = "probe_protocol"
    const val EXTRA_SOURCE = "probe_source"
    const val EXTRA_UPDATED_AT = "probe_updated_at"
    const val EXTRA_TOKEN = "probe_token"
    /** Packages per packagePermissions call, so one answer stays well within a binder transaction. */
    const val MAX_PERMISSION_PACKAGES = 100

    fun dataDirectory(packageName: String): String = "/data/local/tmp/$packageName"
}

/** Machine-readable reasons returned by package management commands. */
enum class PackageChangeFailure {
    PERMISSION_DENIED, NOT_APPLIED, UNVERIFIED, POLICY_BLOCKED, VENDOR_BLOCKED, RESET_ONLY;

    companion object {
        private val permissionDenial = Regex(
            """^(?:Error:\s*)?(?:(?:java\.lang\.)?Security\s*Exception|Permission Denial|Permission denied)(?::|\.|$)""",
            RegexOption.IGNORE_CASE
        )
        private const val ROOT_ONLY_REMOVAL = "Failure [only root can delete system app for a particular user]"

        fun fromCommandOutput(output: String): PackageChangeFailure? {
            if (output.lineSequence().any { it.trim() in policyFailures }) return POLICY_BLOCKED
            return PERMISSION_DENIED.takeIf {
                output.lineSequence().any { line ->
                    val message = line.trim()
                    message.equals(ROOT_ONLY_REMOVAL, ignoreCase = true) || permissionDenial.containsMatchIn(message)
                }
            }
        }

        private val policyFailures = setOf("Failure [DELETE_FAILED_DEVICE_POLICY_MANAGER]",
            "Failure [DELETE_FAILED_USER_RESTRICTED]", "Failure [DELETE_FAILED_OWNER_BLOCKED]")

        /** A successful command alone cannot establish that the app is gone for this user. */
        fun uninstall(succeeded: Boolean, output: String, installed: Boolean?): PackageChangeFailure? = when {
            installed == false && succeeded && output.lineSequence().any { it.trim() == "Success" } &&
                fromCommandOutput(output) == null -> null
            installed != true || output == "pm timed out" -> UNVERIFIED
            else -> fromCommandOutput(output) ?: NOT_APPLIED
        }
    }
}
