// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

internal data class Grant(val name: String, val allowed: Boolean?, val editable: Boolean, val role: Boolean = false)

/** Some newly installed apps have no runtime entry until Android first sets a permission flag. */
internal fun permissionGrant(
    name: String, dump: PackageDump.Permissions, granted: Boolean?, runtimeApp: Boolean,
    dangerous: Boolean, locked: Boolean, expert: Boolean
): Grant {
    val runtime = dump.runtime[name]
    val state = runtime ?: dump.installed[name]
    val flags = state?.flags.orEmpty()
    val role = "GRANTED_BY_ROLE" in flags
    val allowed = state?.allowed ?: granted
    val runtimePermission = runtime != null || (state == null && granted == false && name in dump.requested)
    val editable = !locked && runtimeApp && dangerous && runtimePermission &&
        "SYSTEM_FIXED" !in flags && "POLICY_FIXED" !in flags && (!role || expert)
    return Grant(name, allowed, editable, role)
}

/** Order foreground permissions before background ones on grant, and the reverse on revoke. */
fun orderPermissions(names: Iterable<String>, allow: Boolean): List<String> = names.sortedBy { name ->
    val order = when (name) {
        "android.permission.ACCESS_COARSE_LOCATION" -> -1
        "android.permission.ACCESS_BACKGROUND_LOCATION", "android.permission.BODY_SENSORS_BACKGROUND" -> 1
        else -> 0
    }
    if (allow) order else -order
}

/** Match the displayed selection against the current grants for this installation. */
internal class PermissionChanges(rows: List<Grant>, action: String, names: String, owned: Set<String>) {
    val allow = action == "allow" || action == "restoreAll"
    private val requested = names.split(',').filter(String::isNotEmpty).toSet()
    private val selected = rows.filter {
        it.name in requested && it.editable && it.allowed != null && when (action) {
            "restoreAll" -> it.name in owned
            "allow", "deny", "denyAll" -> true
            else -> false
        }
    }

    // Grant foreground access before background access, and revoke in the opposite order.
    val writes = orderPermissions(selected.filter { it.allowed != allow }.map { it.name }, allow)

    fun failed(after: List<Grant>): List<String> {
        val targets = selected.map { it.name }
        val correct = after.filter { it.allowed == allow }.mapTo(HashSet()) { it.name }
        return (requested - targets.toSet()).toList() + (targets - correct)
    }
}
