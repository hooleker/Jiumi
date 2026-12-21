// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Process
import com.ybblab.jiumi.MonitorController
import org.json.JSONArray
import org.json.JSONObject

/**
 * A kind of access looked at across every app: a group of runtime permissions, a special access the
 * system keeps as an app op, the battery-optimization exemption, or an enabled accessibility service
 * or notification listener. Only what Android reports is counted; nothing is inferred.
 */
enum class CapabilityKind { PERMISSIONS, OP, NETWORK, BATTERY, BOOT, ACCESSIBILITY, LISTENER }

/** Where the Access tab lists a capability. */
enum class CapabilitySection { COMMON, BACKGROUND, SPECIAL, SYSTEM }

/**
 * [key] names its texts (cap_<key>, cap_<key>_desc). [defaultAllow]: an op every app has unless it
 * is turned off, listed for the apps that can be opened, as those are the ones a person uses.
 */
data class CapabilityDef(
    val id: String, val kind: CapabilityKind, val key: String, val section: CapabilitySection,
    val group: String? = null, val op: String? = null, val defaultAllow: Boolean = false
) {
    /** Whether Jiumi can turn it off (and back on); the others are only listed. */
    val editable: Boolean get() = kind in setOf(CapabilityKind.PERMISSIONS, CapabilityKind.OP, CapabilityKind.NETWORK, CapabilityKind.BATTERY)
}

/**
 * One app that asks for a capability: holding it now, turned off from here (and still off), or, for
 * a permission group, asking for it without being granted it.
 */
data class CapabilityHolder(
    val key: AppKey,
    val holding: Boolean,
    /** Turned off from here and still off: the switch may turn it back on. */
    val owned: Boolean,
    /** Part of the phone rather than added by the user. */
    val preinstalled: Boolean,
    /** Only Android may change this one: fixed by the system or a policy, the phone's own exemptions, and the like. */
    val fixed: Boolean = false,
    /** The permissions of the group (or the one permission looked at) that the app holds now. */
    val granted: List<String> = emptyList(),
    /** The ones turned off from here and still off. */
    val ownedNames: List<String> = emptyList(),
    /** The granted ones a switch may turn off: those the system does not hold on to. */
    val changeable: List<String> = granted,
    val clipboardStatus: ClipboardStatus? = null
) {
    /** A fixed grant may remain after the last editable grant has been taken back. */
    val switchOn get() = holding && (granted.isEmpty() || changeable.isNotEmpty())
}

/**
 * What the special access lists say, as the monitor read them; each is null when it could not be read,
 * so an unreadable list is never shown as empty.
 */
data class ReportedAccess(
    /** Apps with each op set to allow. */
    val ops: Map<String, Set<String>>,
    /** Apps with each op set off (ignore or deny); the others follow the permission behind it. */
    val opsOff: Map<String, Set<String>> = emptyMap(),
    val batteryUser: Set<String>?,
    val batterySystem: Set<String>,
    val accessibility: Set<String>?,
    val listeners: Set<String>?,
    /** Runtime permissions fixed by the system or a policy, per package. */
    val fixedGrants: Map<String, Set<String>> = emptyMap(),
    /** Runtime permissions granted with a role (default SMS app, dialer and so on), per package. */
    val roleGrants: Map<String, Set<String>> = emptyMap(),
    /** Whether the device's system firewall (connectivity chain3) is available; null when unknown. */
    val networkSupported: Boolean? = null
) {
    companion object {
        fun parse(json: JSONObject): ReportedAccess {
            fun set(a: JSONArray?) = a?.let { List(it.length(), it::getString).toSet() }
            fun map(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { set(o.optJSONArray(it)).orEmpty() }.orEmpty()
            val networkSupported = if (json.has("networkSupported")) json.optBoolean("networkSupported") else null
            return ReportedAccess(map(json.optJSONObject("ops")), map(json.optJSONObject("opsOff")),
                set(json.optJSONArray("batteryUser")), set(json.optJSONArray("batterySystem")).orEmpty(),
                set(json.optJSONArray("accessibility")), set(json.optJSONArray("listeners")),
                map(json.optJSONObject("fixed")), map(json.optJSONObject("role")), networkSupported)
        }
    }
}

/** One app's permissions as the monitor read them, for an app the phone hides from Jiumi itself. */
data class ReportedPackage(val pkg: String, val uid: Int, val flags: Int, val requested: List<String>, val granted: Set<String>) {
    companion object {
        /** Reads the monitor's packagePermissions answer; an entry that is not whole is left out. */
        fun parse(json: JSONObject): List<ReportedPackage> = json.keys().asSequence().mapNotNull { pkg ->
            val o = json.optJSONObject(pkg) ?: return@mapNotNull null
            val uid = o.optInt("uid", -1).takeIf { it >= 0 } ?: return@mapNotNull null
            val requested = o.optJSONArray("requested") ?: return@mapNotNull null
            val granted = o.optJSONArray("granted") ?: JSONArray()
            ReportedPackage(pkg, uid, o.optInt("flags"), List(requested.length(), requested::getString),
                List(granted.length(), granted::getString).toSet())
        }.toList()
    }
}

/**
 * Everything the access pages show, read at once and then kept: the installed packages with their
 * permissions, the special access lists ([reported], null while the monitor is not running), and what
 * was changed from here. A change made from these pages updates the one app in place.
 */
data class AccessSnapshot(
    val packages: Map<String, PackageInfo>,
    val groups: Map<String, String>,
    val reported: ReportedAccess?,
    val changes: MonitorController.Changes,
    /** Apps with an icon to open them. */
    val launchable: Set<String> = emptySet(),
    /** Expert mode lets grants made with a role be taken back. */
    val expert: Boolean = false
) {
    private val ownedByPkg = changes.apps.associateBy { it.key.pkg }

    fun owned(pkg: String): MonitorController.ChangedApp? = ownedByPkg[pkg]

    /** The permissions of [group] some app asks for, in the order the rules list them. */
    fun requested(group: String): List<String> =
        packages.values.asSequence().flatMap { it.requestedPermissions.orEmpty().asSequence() }
            .filter { groups[it] == group }.distinct().toList()

    fun holders(def: CapabilityDef, permission: String? = null): List<CapabilityHolder>? =
        Capabilities.holders(def, this, permission)

    /** Apply only explicit readbacks. Never infer ownership from a permission merely being off. */
    fun withPermissions(key: AppKey, result: JSONObject): AccessSnapshot {
        val pkg = key.pkg ?: return this
        val info = packages[pkg] ?: return this
        val app = info.applicationInfo?.takeIf { it.uid == key.uid } ?: return this
        val rows = result.optJSONArray("rows") ?: return this
        val owned = result.optJSONArray("owned") ?: return this
        val states = buildMap<String, Boolean> {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val allowed = row.opt("allowed") as? Boolean ?: continue
                put(row.getString("name"), allowed)
            }
        }
        val requested = info.requestedPermissions.orEmpty().toList()
        val grants = Capabilities.granted(info) { true }.toMutableSet()
        states.forEach { (name, allowed) -> if (allowed) grants.add(name) else grants.remove(name) }
        val current = Capabilities.packageInfo(ReportedPackage(pkg, key.uid, app.flags, requested, grants))
        return copy(packages = packages + (pkg to current)).withChange(key) {
            it.copy(permissions = List(owned.length(), owned::getString).filter { name -> states[name] == false })
        }
    }

    /** A single package mode, verified by the monitor after an app-op change. */
    fun withOp(key: AppKey, op: String, row: JSONObject): AccessSnapshot {
        val pkg = key.pkg ?: return this
        if (packages[pkg]?.applicationInfo?.uid != key.uid || row.optString("op") != op) return this
        val allowed = row.opt("allowed") as? Boolean ?: return this
        val explicit = row.optString("mode") == "allow"
        val updated = reported?.let { r ->
            r.copy(ops = r.ops + (op to r.ops[op].orEmpty().let { if (allowed && explicit) it + pkg else it - pkg }),
                opsOff = r.opsOff + (op to r.opsOff[op].orEmpty().let { if (allowed) it - pkg else it + pkg }))
        }
        return copy(reported = updated).withChange(key) { c ->
            c.copy(ops = if (allowed || row.optString("lock").isNotEmpty()) c.ops - op else (c.ops + op).distinct())
        }
    }

    /** [change] applied to the app's entry among the changes, keeping its place; an entry left empty is dropped. */
    fun withChange(key: AppKey, change: (MonitorController.ChangedApp) -> MonitorController.ChangedApp): AccessSnapshot {
        val pkg = key.pkg ?: return this
        val apps = changes.apps.toMutableList()
        val index = apps.indexOfFirst { it.key.pkg == pkg }
        val updated = change(if (index >= 0) apps[index] else MonitorController.ChangedApp(key))
        when {
            index >= 0 && updated.empty -> apps.removeAt(index)
            index >= 0 -> apps[index] = updated
            !updated.empty -> apps += updated
        }
        return copy(changes = changes.copy(apps = apps))
    }
}

internal const val CLIPBOARD_READ_OP = "READ_CLIPBOARD"

/** These are AppOps states, not proof that clipboard data can actually be read. */
enum class ClipboardStatus {
    UNCONFIRMED, SYSTEM_DEFAULT, CONDITIONAL, APP_OP_ALLOWED, RESTRICTED;

    companion object {
        fun readback(mode: String, allowed: Boolean): ClipboardStatus = when {
            !allowed -> RESTRICTED
            mode == "default" -> SYSTEM_DEFAULT
            mode == "foreground" -> CONDITIONAL
            mode == "allow" -> APP_OP_ALLOWED
            else -> UNCONFIRMED
        }
    }
}

object Capabilities {
    val permissionGroups = listOf("location", "camera", "microphone", "contacts", "media", "phone", "messages", "calendar",
        "nearby", "notifications", "health")

    private fun op(op: String, key: String, section: CapabilitySection, defaultAllow: Boolean = false) =
        CapabilityDef("op:$op", CapabilityKind.OP, key, section, op = op, defaultAllow = defaultAllow)

    val all: List<CapabilityDef> =
        permissionGroups.map { CapabilityDef("group:$it", CapabilityKind.PERMISSIONS, it, CapabilitySection.COMMON, group = it) } +
        listOf(
            op(CLIPBOARD_READ_OP, "clipboard", CapabilitySection.COMMON, defaultAllow = true),
            CapabilityDef("network", CapabilityKind.NETWORK, "network", CapabilitySection.BACKGROUND),
            op("RUN_ANY_IN_BACKGROUND", "background", CapabilitySection.BACKGROUND, defaultAllow = true),
            CapabilityDef("battery", CapabilityKind.BATTERY, "battery", CapabilitySection.BACKGROUND),
            op("SCHEDULE_EXACT_ALARM", "exact_alarm", CapabilitySection.BACKGROUND),
            CapabilityDef("boot", CapabilityKind.BOOT, "boot", CapabilitySection.BACKGROUND),
            op("SYSTEM_ALERT_WINDOW", "overlay", CapabilitySection.SPECIAL),
            op("REQUEST_INSTALL_PACKAGES", "install_apps", CapabilitySection.SPECIAL),
            op("MANAGE_EXTERNAL_STORAGE", "all_files", CapabilitySection.SPECIAL),
            op("GET_USAGE_STATS", "usage_stats", CapabilitySection.SPECIAL),
            op("WRITE_SETTINGS", "write_settings", CapabilitySection.SPECIAL),
            op("USE_FULL_SCREEN_INTENT", "full_screen", CapabilitySection.SPECIAL),
            CapabilityDef("accessibility", CapabilityKind.ACCESSIBILITY, "accessibility", CapabilitySection.SYSTEM),
            CapabilityDef("listeners", CapabilityKind.LISTENER, "listeners", CapabilitySection.SYSTEM)
        )

    /** The ops the monitor is asked about. */
    val ops: List<String> = all.mapNotNull { it.op }

    /**
     * The permission behind each op. An op left at its default follows it, as Android itself decides:
     * an app holds the access when the op is set to allow, or when it holds the permission and the op
     * was not set off.
     */
    val opPermissions = mapOf(
        "SYSTEM_ALERT_WINDOW" to "android.permission.SYSTEM_ALERT_WINDOW",
        "REQUEST_INSTALL_PACKAGES" to "android.permission.REQUEST_INSTALL_PACKAGES",
        "MANAGE_EXTERNAL_STORAGE" to "android.permission.MANAGE_EXTERNAL_STORAGE",
        "GET_USAGE_STATS" to "android.permission.PACKAGE_USAGE_STATS",
        "WRITE_SETTINGS" to "android.permission.WRITE_SETTINGS",
        "SCHEDULE_EXACT_ALARM" to "android.permission.SCHEDULE_EXACT_ALARM",
        "USE_FULL_SCREEN_INTENT" to "android.permission.USE_FULL_SCREEN_INTENT"
    )

    /** Exact alarms also come with this permission, which no switch takes away. */
    const val USE_EXACT_ALARM = "android.permission.USE_EXACT_ALARM"
    const val INTERNET = "android.permission.INTERNET"
    const val BOOT = "android.permission.RECEIVE_BOOT_COMPLETED"

    /** Whether [info] holds the permission behind [op] by default, and so the op unless it was set off. */
    fun holdsByDefault(info: PackageInfo?, op: String): Boolean {
        val permission = opPermissions[op] ?: return false
        return info != null && granted(info) { it == permission }.isNotEmpty()
    }

    fun of(id: String): CapabilityDef? = all.firstOrNull { it.id == id }

    /** Permission name to group, from rules/permission_groups.json. */
    fun groupsOf(context: Context): Map<String, String> = runCatching {
        val rules = JSONObject(context.assets.open("rules/permission_groups.json").bufferedReader().use { it.readText() })
        buildMap { for (g in rules.keys()) rules.getJSONArray(g).let { a -> repeat(a.length()) { put(a.getString(it), g) } } }
    }.getOrDefault(emptyMap())

    /** The installed apps with their requested permissions, as this app may see them; itself and the platform left out. */
    fun installed(context: Context): List<PackageInfo> = runCatching {
        context.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
    }.getOrDefault(emptyList()).filter { counted(context, it) }

    /**
     * The installed apps of the monitor's package list that [seen] (what this app may see) leaves out:
     * some phones hide most apps from it unless it holds their own app-list permission. Itself and
     * the platform are left out, as in [installed].
     */
    fun hidden(seen: Set<String>, shell: List<ShellPackage>, self: String): List<String> =
        shell.filter { it.installed && it.pkg !in seen && it.pkg != self && it.uid % 100_000 >= FIRST_APP_ID }
            .map { it.pkg }.distinct()

    /**
     * Combines freshly read [visible] and hidden ([reported] + [direct]) packages while keeping
     * previously loaded hidden packages from [previous] when the monitor is briefly unavailable or a
     * batch read times out. The second element is true only when every hidden package was read fresh.
     */
    internal fun mergeAccessPackages(
        visible: List<PackageInfo>,
        shell: List<ShellPackage>,
        reported: List<PackageInfo>,
        direct: List<PackageInfo>,
        previous: Map<String, PackageInfo>,
        self: String,
        isCounted: (PackageInfo) -> Boolean
    ): Pair<List<PackageInfo>, Boolean> {
        val visibleNames = visible.mapTo(HashSet()) { it.packageName }
        val hidden = hidden(visibleNames, shell, self)
        if (hidden.isEmpty()) {
            val retained = if (shell.isEmpty()) {
                previous.values.filter { it.packageName !in visibleNames && isCounted(it) }
            } else emptyList()
            return (visible + retained) to (shell.isNotEmpty() || retained.isEmpty())
        }
        val shellUidByPkg = shell.associate { it.pkg to it.uid }
        val freshHidden = (reported + direct).filter(isCounted).associateBy { it.packageName }
        val retained = ArrayList<PackageInfo>()
        var missing = false
        for (pkg in hidden) {
            if (pkg in freshHidden) continue
            missing = true
            val prev = previous[pkg]
            val expectedUid = shellUidByPkg[pkg] ?: -1
            if (prev != null && isCounted(prev) && (expectedUid < 0 || prev.applicationInfo?.uid == expectedUid)) {
                retained += prev
            }
        }
        return (visible + freshHidden.values + retained) to !missing
    }

    /** The permissions the access pages read: every permission of a group, and those behind the other kinds. */
    fun wantedPermissions(groups: Map<String, String>): Set<String> =
        groups.keys + opPermissions.values + listOf(USE_EXACT_ALARM, INTERNET, BOOT)

    /** [reported] as the PackageInfo the access pages read; only the fields they use are set. */
    fun packageInfo(reported: ReportedPackage): PackageInfo = PackageInfo().apply {
        packageName = reported.pkg
        requestedPermissions = reported.requested.toTypedArray()
        requestedPermissionsFlags = IntArray(reported.requested.size) { i ->
            if (reported.requested[i] in reported.granted) PackageInfo.REQUESTED_PERMISSION_GRANTED else 0
        }
        applicationInfo = ApplicationInfo().also {
            it.packageName = reported.pkg
            it.uid = reported.uid
            it.flags = reported.flags
        }
    }

    private const val FIRST_APP_ID = 10_000

    fun counted(context: Context, info: PackageInfo): Boolean {
        val uid = info.applicationInfo?.uid ?: -1
        return info.packageName != context.packageName && uid % 100_000 >= Process.FIRST_APPLICATION_UID
    }

    /** The permissions among [names] that [info] asks for and holds now. */
    fun granted(info: PackageInfo, names: (String) -> Boolean): List<String> {
        val requested = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: return emptyList()
        return requested.indices.filter { i ->
            names(requested[i]) && (flags.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        }.map { requested[it] }
    }

    fun preinstalled(info: PackageInfo?): Boolean = (info?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0

    /**
     * Who asks for [def] in [snapshot]: for a permission group every app that requests one of its
     * permissions (only [permission], when given), else the apps the monitor lists, plus those turned
     * off from here. Null when the list could not be read. In package order; the pages order them.
     */
    fun holders(def: CapabilityDef, snapshot: AccessSnapshot, permission: String? = null): List<CapabilityHolder>? {
        val packages = snapshot.packages
        fun key(pkg: String) = AppKey(packages[pkg]?.applicationInfo?.uid ?: -1, pkg)
        val reported = snapshot.reported
        return when (def.kind) {
            CapabilityKind.PERMISSIONS -> {
                val group = def.group ?: return null
                val inScope: (String) -> Boolean =
                    if (permission != null) { name -> name == permission } else { name -> snapshot.groups[name] == group }
                packages.values.mapNotNull { info ->
                    val pkg = info.packageName
                    if (info.requestedPermissions.orEmpty().none(inScope)) return@mapNotNull null
                    val granted = granted(info, inScope)
                    val owned = snapshot.owned(pkg)?.permissions.orEmpty().filter(inScope)
                    // What the system holds on to stays; a switch only turns off the rest.
                    val locked = reported?.fixedGrants?.get(pkg).orEmpty() +
                        (if (snapshot.expert) emptySet() else reported?.roleGrants?.get(pkg).orEmpty())
                    val changeable = granted.filterNot { it in locked }
                    CapabilityHolder(key(pkg), granted.isNotEmpty(), owned.isNotEmpty() && changeable.isEmpty(), preinstalled(info),
                        fixed = granted.isNotEmpty() && changeable.isEmpty() && owned.isEmpty(), granted = granted, ownedNames = owned,
                        changeable = changeable)
                }
            }
            CapabilityKind.OP -> {
                val op = def.op ?: return null
                val allowed = reported?.ops?.get(op) ?: return null
                val off = reported.opsOff[op].orEmpty()
                val owned = snapshot.changes.apps.filter { op in it.ops }.mapNotNull { it.key.pkg }.toSet()
                packages.mapNotNull { (pkg, info) ->
                    val always = op == "SCHEDULE_EXACT_ALARM" && granted(info) { it == USE_EXACT_ALARM }.isNotEmpty()
                    val clip = if (op != CLIPBOARD_READ_OP) null else when (pkg) {
                        in off -> ClipboardStatus.RESTRICTED
                        in allowed -> ClipboardStatus.APP_OP_ALLOWED
                        else -> ClipboardStatus.UNCONFIRMED
                    }
                    val holding = if (clip != null) clip == ClipboardStatus.APP_OP_ALLOWED
                        else if (def.defaultAllow) pkg !in off
                        else pkg in allowed || always || pkg !in off && holdsByDefault(info, op)
                    val listed = if (def.defaultAllow) pkg in snapshot.launchable || pkg in owned || pkg in off else holding || pkg in owned
                    if (!listed) null
                    else CapabilityHolder(key(pkg), holding, pkg in owned && !holding, preinstalled(info),
                        fixed = always, clipboardStatus = clip)
                }
            }
            CapabilityKind.NETWORK -> {
                val unsupported = reported?.networkSupported == false
                packages.values.mapNotNull { info ->
                    val pkg = info.packageName
                    if (info.requestedPermissions.orEmpty().none { it == INTERNET }) return@mapNotNull null
                    val off = snapshot.owned(pkg)?.network == true
                    CapabilityHolder(key(pkg), !off, off, preinstalled(info), fixed = unsupported)
                }
            }
            CapabilityKind.BOOT -> packages.values.mapNotNull { info ->
                if (granted(info) { it == BOOT }.isEmpty()) null
                else CapabilityHolder(key(info.packageName), holding = true, owned = false, preinstalled(info))
            }
            CapabilityKind.BATTERY -> {
                val user = reported?.batteryUser ?: return null
                val system = reported.batterySystem
                val owned = snapshot.changes.apps.filter { it.battery }.mapNotNull { it.key.pkg }.toSet()
                packages.keys.filter { it in user || it in system || it in owned }.map {
                    CapabilityHolder(key(it), it in user || it in system, it in owned && it !in user, preinstalled(packages[it]),
                        fixed = it in system)
                }
            }
            CapabilityKind.ACCESSIBILITY, CapabilityKind.LISTENER -> {
                val listed = (if (def.kind == CapabilityKind.ACCESSIBILITY) reported?.accessibility else reported?.listeners)
                    ?: return null
                // Listed whether or not this app can see the package, so none goes uncounted.
                listed.sorted().map { CapabilityHolder(key(it), holding = true, owned = false, preinstalled(packages[it]), fixed = true) }
            }
        }
    }
}
