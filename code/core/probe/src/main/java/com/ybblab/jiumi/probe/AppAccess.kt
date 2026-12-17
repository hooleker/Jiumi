// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Uses Android's own permission, app-op and UID firewall rules. All writes share one lock.
 *
 * With expert mode the app may also change what affects more than the one app or overrides someone
 * else's rule: a shared UID, other users and profiles, a firewall rule set elsewhere, others' rules in
 * the firewall chain, permissions a role granted. Each such case is named in "warn". Jiumi itself,
 * platform UIDs and persistent apps stay locked even then.
 */
internal class AppAccess(context: Context, directory: File, private val self: String) {
    private val pm = context.packageManager
    private fun daemonPool(size: Int, name: String) = java.util.concurrent.Executors.newFixedThreadPool(size) { r ->
        Thread(r, name).apply { isDaemon = true }
    }
    private val opReads = daemonPool(6, "access-ops")
    private val overviewReads = daemonPool(6, "access-overview")
    private val restrictionReads = daemonPool(2, "access-restrictions")
    private val ledger = AtomicFile(File(directory, "app-access.json"))
    private data class CachedGrants(val identity: String, val expert: Boolean, val rows: List<Grant>, val readAt: Long)
    private var lastGrants: CachedGrants? = null

    private data class Target(
        val pkg: String, val uid: Int, val user: Int, val lock: String?, val identity: String, val peers: List<String>,
        val expert: Boolean, val warn: Set<String>, val installedAt: Long
    )
    /** An app op's mode for the package and for its whole UID, null where none is set. */
    data class OpState(val pkg: String?, val uid: String?) {
        val packageMode get() = pkg ?: "default"
        val denied get() = pkg in deniedModes || uid in deniedModes
        /** What decides it: a denial wherever set, else the package's own mode, else the UID's, else the default. */
        val mode get() = listOf(uid, pkg).firstOrNull { it in deniedModes }
            ?: pkg?.takeIf { it != "default" } ?: uid ?: "default"

        fun editLock(savedMode: String): String? = when {
            uid in deniedModes -> "uid"
            denied && (pkg != "ignore" || savedMode.isEmpty() || savedMode in deniedModes) -> "external"
            else -> null
        }
    }
    private data class Firewall(val enabled: Boolean, val denied: Boolean, val boot: String)

    fun run(pkg: String, uid: Int, user: Int, action: String, permission: String, expert: Boolean): JSONObject {
        // A slow, read-only op query must not prevent a permission switch from taking effect.
        return if (action == "ops" || action == "restrictions") access(pkg, uid, user, action, permission, expert)
            else synchronized(this) { access(pkg, uid, user, action, permission, expert) }
    }

    @Synchronized
    private fun readLedger(): JSONObject =
        if (ledger.baseFile.exists()) JSONObject(ledger.readFully().decodeToString()) else JSONObject()

    private fun access(pkg: String, uid: Int, user: Int, action: String, permission: String, expert: Boolean): JSONObject = runCatching {
        if (action == "restrictions" || action == "restrict" || action == "undoRestriction") {
            return restrictions(pkg, uid, user, action, permission)
        }
        require(action in actions)
        val confirmOp = action == "confirmOpAllow" || action == "confirmOpDeny"
        val ops = action.startsWith("op") || confirmOp
        val network = action.startsWith("network")
        if (network && permission.isNotEmpty()) {
            val installedAt = permission.toLong().also { require(it > 0 && action == "networkDeny") }
            if (user != 0) return JSONObject().put("lock", "unknown")
            val installed = try {
                pm.getPackageInfo(pkg, 0)
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                return JSONObject().put("stale", true)
            }
            if (installed.firstInstallTime != installedAt || installed.applicationInfo?.uid != uid) {
                return JSONObject().put("stale", true)
            }
        } else if (action == "confirmOpDeny") {
            require(confirmOpDenyPayload.matches(permission))
        } else {
            require(permission.isEmpty() || (if (ops) opList else permissionList).matches(permission))
        }
        val target = target(pkg, uid, user, expert) ?: return JSONObject().put("lock", "unknown")
        if (network && permission.isNotEmpty() && target.installedAt.toString() != permission) {
            return JSONObject().put("stale", true)
        }
        val saved = readLedger()
        val warn = target.warn.toMutableSet()
        val result = when {
            network -> network(target, saved, action, warn, reapply = permission.isNotEmpty())
            ops -> ops(target, saved, action, permission.split(','))
            action in backgroundActions -> background(target, saved, action)
            else -> permissions(target, saved, action, permission)
        }
        result.put("peers", JSONArray(target.peers)).put("warn", JSONArray(warn.sorted()))
    }.getOrElse { JSONObject().put("lock", "unknown") }

    /** A summary is advisory. Every selected operation gets a fresh check under the write lock. */
    private fun restrictions(pkg: String, uid: Int, user: Int, action: String, payload: String): JSONObject {
        val unknown = JSONObject().put("lock", "unknown")
        val t = target(pkg, uid, user, expert = false) ?: return unknown
        val read = action == "restrictions"
        val request = if (read) null else JSONObject(payload)
        val item = request?.let { Restriction.valueOf(it.getString("item")) }
        val batch = request?.getString("batch").orEmpty()
        val undo = action == "undoRestriction"
        if (!read && (t.lock != null || t.installedAt <= 0 || t.peers.isNotEmpty() ||
                request?.optLong("installedAt") != t.installedAt || batch.isBlank())) return unknown
        val saved = readLedger()
        val receipt = RestrictionReceipt(saved, t.identity)
        val wanted = if (item == null) Restriction.entries.toSet() else setOf(item)
        val readings = mutableMapOf<Restriction, RestrictionReading>()
        val summary = JSONObject().put("installedAt", t.installedAt).put("batch", receipt.id)
        val opTasks = wanted.filter { it.op != null }.associateWith { r ->
            opReads.submit<OpState?> { opState(t, checkNotNull(r.op)) }
        }
        val runtimeNotifications = android.os.Build.VERSION.SDK_INT >= 33
        // The read-only branches share no mutable state. Keep the slow package dump off the
        // critical path of the firewall and process checks.
        val networkRead = if (read) restrictionReads.submit<JSONObject> {
            network(t, JSONObject(saved.toString()), "network", mutableSetOf())
        } else null
        val grantRead = if (read && runtimeNotifications) restrictionReads.submit<List<Grant>?> {
            grants(t, HashMap())
        } else null
        if (Restriction.STANDBY in wanted) {
            val bg = if (read) background(t, saved, "background").also { summary.put("background", it) }
                else null
            val bucket = if (read) bg?.opt("bucket") as? Int else bucket(t)
            readings[Restriction.STANDBY] = standbyReading(bucket,
                saved.optJSONObject("background:${t.identity}")?.has("bucket") == true)
        }
        if (Restriction.NETWORK in wanted) {
            val net = networkRead?.get() ?: network(t, saved, "network", mutableSetOf())
            readings[Restriction.NETWORK] = when {
                net.optBoolean("failed") || net.optString("lock") == "unknown" -> RestrictionReading(RestrictionState.UNKNOWN)
                net.optString("lock") == "unsupported" -> RestrictionReading(RestrictionState.UNSUPPORTED)
                net.opt("allowed") == false -> RestrictionReading(RestrictionState.RESTRICTED,
                    net.optBoolean("owned") && net.optString("lock").isEmpty())
                net.optString("lock").isNotEmpty() || net.optBoolean("owned") -> RestrictionReading(RestrictionState.LOCKED)
                net.opt("allowed") == true -> RestrictionReading(RestrictionState.AVAILABLE)
                else -> RestrictionReading(RestrictionState.UNKNOWN)
            }
        }
        if (opTasks.isNotEmpty()) {
            val info = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull()
                ?.takeIf { it.firstInstallTime == t.installedAt && it.applicationInfo?.uid == uid }
            val requested = info?.requestedPermissions.orEmpty().toSet()
            for ((r, task) in opTasks) {
                val op = task.get()
                val permission = r.permission
                val original = saved.optJSONObject("ops:${t.identity}")?.optString(r.op).orEmpty()
                readings[r] = if (r == Restriction.NOTIFICATION && runtimeNotifications) {
                    val grants = if (grantRead != null) grantRead.get() else grants(t, HashMap())
                    val grant = grants?.find { it.name == permission }
                    when {
                        grant?.allowed == false -> RestrictionReading(RestrictionState.RESTRICTED, grant.editable &&
                            saved.optJSONObject("permissions:${t.identity}")?.optBoolean(permission) == true)
                        op?.denied == true -> RestrictionReading(RestrictionState.RESTRICTED)
                        grant == null && info != null && permission !in requested -> RestrictionReading(RestrictionState.UNSUPPORTED)
                        grant?.allowed == null -> RestrictionReading(RestrictionState.UNKNOWN)
                        !grant.editable -> RestrictionReading(RestrictionState.LOCKED)
                        else -> RestrictionReading(RestrictionState.AVAILABLE)
                    }
                } else operationReading(r, op, permission == null || permission in requested ||
                    r == Restriction.NOTIFICATION, original)
            }
        }
        if (read) {
            val restorable = JSONArray()
            val editable = t.lock == null && t.installedAt > 0 && t.peers.isEmpty()
            for (r in Restriction.entries) {
                val reading = readings.getValue(r)
                val state = if (!editable && reading.state == RestrictionState.AVAILABLE) RestrictionState.LOCKED else reading.state
                summary.put(r.name, state.name)
                if (editable && reading.owned && receipt.contains(r)) restorable.put(r.name)
            }
            return summary.put("restorable", restorable)
        }
        requireNotNull(item)
        if (!readings.getValue(item).canChange(undo, item, receipt, batch) ||
            target(pkg, uid, user, false) != t) return unknown
        val originalBucket = saved.optJSONObject("background:${t.identity}")?.optInt("bucket")
        val result = when {
            item == Restriction.NETWORK -> network(t, saved, if (undo) "networkAllow" else "networkDeny", mutableSetOf())
            item == Restriction.STANDBY -> background(t, saved, if (undo) "bucketRestore" else "bucketRestrict")
            item == Restriction.NOTIFICATION && runtimeNotifications ->
                permissions(t, saved, if (undo) "restoreAll" else "deny", checkNotNull(item.permission))
            else -> ops(t, saved, if (undo) "opAllow" else "opDeny", listOf(checkNotNull(item.op)))
        }
        val ok = result.optString("lock").isEmpty() && !result.optBoolean("failed") &&
            (result.optJSONArray("failed")?.length() ?: 0) == 0 && when {
                item == Restriction.NETWORK -> result.opt("allowed") == undo && result.optBoolean("owned") != undo
                item == Restriction.STANDBY -> if (undo) originalBucket != null && result.opt("bucket") == originalBucket
                    else result.optBoolean("bucketOwned")
                result.has("rows") -> result.optInt("changed") == 1
                else -> result.optJSONArray("ops")?.optJSONObject(0)?.opt("allowed") == undo
            }
        if (ok) {
            if (undo) receipt.forget(item) else receipt.record(item, batch)
            write(saved)
        }
        return result.put("verified", ok)
    }

    @Synchronized
    fun ownedNetworkRules(user: Int): JSONArray {
        if (user != 0 || !ledger.baseFile.exists()) return JSONArray()
        val saved = JSONObject(ledger.readFully().decodeToString())
        return JSONArray().apply {
            for (key in saved.keys()) {
                if (!key.startsWith("network:")) continue
                val parts = key.removePrefix("network:").split(':', limit = 3)
                if (parts.size != 3) continue
                val uid = parts[0].toIntOrNull() ?: continue
                val installedAt = parts[1].toLongOrNull() ?: continue
                val pkg = parts[2]
                val recordedBoot = saved.optInt(key, -1)
                if (recordedBoot < 0 || installedAt <= 0 || target(pkg, uid, user, false)?.identity != key.removePrefix("network:")) continue
                val current = firewall(pkg) ?: continue
                if (recordedBoot > current.boot.toInt() || recordedBoot.toString() == current.boot && (!current.denied || !current.enabled)) continue
                put(JSONObject().put("pkg", pkg).put("uid", uid).put("installedAt", installedAt)
                    .put("blocked", true).put("verifiedBoot", recordedBoot))
            }
        }
    }

    /**
     * Runs a platform command. A slow or failed one is logged by its first words only (no package
     * names), so a problem report says which of the system's commands failed or kept a page waiting.
     */
    private fun runCommand(vararg args: String): Shell.Result? {
        val started = android.os.SystemClock.elapsedRealtime()
        val result = runCatching { Shell.run(args.toList()) }
        val elapsed = android.os.SystemClock.elapsedRealtime() - started
        val failure = result.exceptionOrNull()
        val shell = result.getOrNull()
        if (failure != null || shell?.exitCode != 0 || elapsed >= SLOW_COMMAND_MS) {
            ProbeMain.log("access command ${commandHead(args.toList())}: ${elapsed} ms" +
                (failure?.let { ", ${it.javaClass.simpleName}: ${it.message}" } ?: ", exit ${shell?.exitCode}"))
        }
        return shell
    }

    private fun command(vararg args: String): String? =
        runCommand(*args)?.takeIf { it.exitCode == 0 && !it.truncated }?.output?.trimEnd()

    private fun target(pkg: String, uid: Int, user: Int, expert: Boolean): Target? {
        if (uid < 0 || uid / USER_RANGE != user) return null
        // The monitor has shell visibility. Do not start a command process for every identity check.
        val packages = runCatching { pm.getPackagesForUid(uid) }.getOrNull() ?: return null
        if (pkg !in packages) return null
        val info = if (user == 0) runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() else null
        val shared = packages.size != 1
        val lock = when {
            pkg == self || uid % USER_RANGE < 10_000 || (info?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_PERSISTENT != 0 -> "protected"
            shared && !expert -> "shared"
            info == null || info.applicationInfo?.uid != uid -> "unknown"
            else -> null
        }
        val peers = packages.filter { it != pkg }.distinct().sorted()
        val installedAt = info?.firstInstallTime ?: 0
        return Target(pkg, uid, user, lock, "$uid:$installedAt:$pkg", peers, expert,
            if (shared && lock == null) setOf("shared") else emptySet(), installedAt)
    }

    /** Read the requested flags and the system/policy locks for this same installation. */
    private fun grants(t: Target, dangerous: MutableMap<String, Boolean>): List<Grant>? {
        val dump = command("dumpsys", "package", t.pkg) ?: return null
        val permissions = PackageDump.permissions(dump, t.pkg, t.uid % USER_RANGE, t.user) ?: return null
        val info = if (t.user == 0) runCatching { pm.getPackageInfo(t.pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() else null
        if (info != null && (info.applicationInfo?.uid != t.uid || info.firstInstallTime != t.installedAt)) return null
        val runtimeApp = (info?.applicationInfo?.targetSdkVersion ?: 0) >= 23
        val flags = info?.requestedPermissionsFlags
        val indices = info?.requestedPermissions.orEmpty().withIndex().associate { it.value to it.index }
        return permissions.requested.map { name ->
            val granted = indices[name]?.let { flags?.getOrNull(it) }?.let { it and REQUESTED_PERMISSION_GRANTED != 0 }
            val isDangerous = t.lock == null && name in indices && dangerous.getOrPut(name) {
                runCatching { pm.getPermissionInfo(name, 0).protection == PermissionInfo.PROTECTION_DANGEROUS }.getOrDefault(false)
            }
            permissionGrant(name, permissions, granted, runtimeApp, isDangerous, t.lock != null, t.expert)
        }.also { rows ->
            lastGrants = CachedGrants(t.identity, t.expert, rows, android.os.SystemClock.elapsedRealtime())
        }
    }

    /**
     * Fast in-process PackageManager readback of live grant bits (~1 ms) reusing the static lock
     * flags (SYSTEM_FIXED / POLICY_FIXED / GRANTED_BY_ROLE) read from `dumpsys package` seconds ago.
     */
    private fun refreshGrantsFast(t: Target, prior: List<Grant>): List<Grant>? {
        if (t.user != 0) return null
        val info = runCatching { pm.getPackageInfo(t.pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() ?: return null
        if (info.applicationInfo?.uid != t.uid || info.firstInstallTime != t.installedAt) return null
        val flags = info.requestedPermissionsFlags ?: return null
        val indices = info.requestedPermissions.orEmpty().withIndex().associate { it.value to it.index }
        return prior.map { row ->
            val idx = indices[row.name] ?: return null
            val allowed = (flags.getOrNull(idx) ?: return null) and REQUESTED_PERMISSION_GRANTED != 0
            row.copy(allowed = allowed)
        }.also { rows ->
            lastGrants = CachedGrants(t.identity, t.expert, rows, android.os.SystemClock.elapsedRealtime())
        }
    }

    private fun recentGrants(t: Target): List<Grant>? {
        val cached = lastGrants ?: return null
        if (cached.identity != t.identity || cached.expert != t.expert) return null
        if (android.os.SystemClock.elapsedRealtime() - cached.readAt > GRANTS_CACHE_MS) return null
        return refreshGrantsFast(t, cached.rows)
    }

    private fun permissions(t: Target, saved: JSONObject, action: String, name: String): JSONObject {
        val dangerous = HashMap<String, Boolean>()
        val key = "permissions:${t.identity}"
        val owned = saved.optJSONObject(key) ?: JSONObject().also { saved.put(key, it) }
        if (action == "confirmAllow" || action == "confirmDeny") {
            val allow = action == "confirmAllow"
            val completed = name.split(',').filter(String::isNotEmpty).toSet()
            if (!allow && completed.isNotEmpty()) write(saved)
            val rows = recentGrants(t) ?: grants(t, dangerous) ?: return JSONObject().put("lock", "unknown")
            for (row in rows) {
                if (row.allowed == true) {
                    owned.remove(row.name)
                    if (row.name == Restriction.NOTIFICATION.permission) RestrictionReceipt(saved, t.identity).forget(Restriction.NOTIFICATION)
                }
                if (!allow && row.editable && row.allowed == false && row.name in completed) {
                    owned.put(row.name, true)
                    if (row.name == Restriction.NOTIFICATION.permission) RestrictionReceipt(saved, t.identity).forget(Restriction.NOTIFICATION)
                }
            }
            if (owned.length() == 0) saved.remove(key)
            if (completed.isNotEmpty()) write(saved)
            val failed = completed.filter { perm -> rows.find { it.name == perm }?.allowed != allow }
            val changed = completed.count { it !in failed }
            return JSONObject().put("lock", t.lock)
                .put("rows", JSONArray(rows.map {
                    JSONObject().put("name", it.name).put("allowed", it.allowed).put("editable", it.editable).put("role", it.role)
                }))
                .put("restore", rows.any { it.editable && it.allowed == false && owned.optBoolean(it.name) })
                .put("owned", JSONArray(rows.filter { it.allowed == false && owned.optBoolean(it.name) }.map { it.name }))
                .put("changed", changed).put("failed", JSONArray(failed))
        }
        var rows = (if (action == "permissions") null else recentGrants(t))
            ?: grants(t, dangerous) ?: return JSONObject().put("lock", "unknown")
        val changes = PermissionChanges(rows, action, name, owned.keys().asSequence().filter { owned.optBoolean(it) }.toSet())
        val writes = changes.writes
        var denied = false
        if (writes.isNotEmpty()) {
            // Check storage before revoking. Never record unattempted permissions as ours to restore.
            if (!changes.allow) write(saved)
            val completed = HashSet<String>()
            val verb = if (changes.allow) "grant" else "revoke"
            for (permission in writes) {
                if (target(t.pkg, t.uid, t.user, t.expert) != t) return JSONObject().put("lock", "unknown")
                val res = runCommand("cmd", "package", verb, "--user", "${t.user}", t.pkg, permission)
                if (res != null && res.exitCode == 0 && !res.truncated) {
                    completed += permission
                } else if (PackageChangeFailure.fromCommandOutput(res?.output.orEmpty()) == PackageChangeFailure.PERMISSION_DENIED) {
                    denied = true
                }
            }
            // A later write can change earlier ones in the same group. Read back the whole batch once.
            rows = refreshGrantsFast(t, rows) ?: grants(t, dangerous) ?: return JSONObject().put("lock", "unknown")
            for (row in rows) {
                if (row.allowed == true) {
                    owned.remove(row.name)
                    if (row.name == Restriction.NOTIFICATION.permission) RestrictionReceipt(saved, t.identity).forget(Restriction.NOTIFICATION)
                }
                if (!changes.allow && row.allowed == false && row.name in completed) {
                    owned.put(row.name, true)
                    if (row.name == Restriction.NOTIFICATION.permission) RestrictionReceipt(saved, t.identity).forget(Restriction.NOTIFICATION)
                }
            }
            if (owned.length() == 0) saved.remove(key)
            write(saved)
        }
        val failed = changes.failed(rows)
        val changed = writes.count { it !in failed }
        return JSONObject().put("lock", t.lock)
            .put("rows", JSONArray(rows.map {
                JSONObject().put("name", it.name).put("allowed", it.allowed).put("editable", it.editable).put("role", it.role)
            }))
            .put("restore", rows.any { it.editable && it.allowed == false && owned.optBoolean(it.name) })
            // The permissions this app turned off and that are still off: the ones it may turn back on.
            .put("owned", JSONArray(rows.filter { it.allowed == false && owned.optBoolean(it.name) }.map { it.name }))
            .put("changed", changed).put("failed", JSONArray(failed))
            .apply { if (denied && failed.isNotEmpty()) put("denied", true) }
    }

    private fun connectivity(vararg args: String) = command("cmd", "connectivity", *args)

    private fun firewall(pkg: String): Firewall? {
        val enabled = when (connectivity("get-chain3-enabled")?.trim()) {
            "chain:enabled" -> true
            "chain:disabled" -> false
            else -> return null
        }
        val denied = when (connectivity("get-package-networking-enabled", pkg)?.trim()) {
            "$pkg:deny" -> true
            "$pkg:allow" -> false
            else -> return null
        }
        val boot = command("settings", "get", "global", "boot_count")?.trim()?.toIntOrNull()?.toString() ?: return null
        return Firewall(enabled, denied, boot)
    }

    private fun chainRules(): Set<Int>? {
        val dump = command("dumpsys", "connectivity", "trafficcontroller") ?: return null
        if ("current ownerMatch configuration:" !in dump) return null
        val lines = dump.lines().map(String::trim)
        val start = lines.indexOf("sUidOwnerMap:")
        val end = lines.indexOf("sUidPermissionMap:")
        if (start < 0 || end <= start) return null
        val rows = lines.subList(start + 1, end).filter(String::isNotEmpty)
        return rows.mapNotNull { line ->
            val match = firewallRow.matchEntire(line) ?: return null
            val tokens = match.groupValues[2].split(' ')
            if (tokens.none { "_MATCH" in it }) return null
            match.groupValues[1].toInt().takeIf { "OEM_DENY_3_MATCH" in tokens }
        }.toSet()
    }

    /** Why the firewall rule may not be changed, or null; [warn] collects what expert mode let through. */
    private fun networkLock(t: Target, warn: MutableSet<String>): String? {
        if (t.lock != null) return t.lock
        val users = command("cmd", "package", "list", "users") ?: return "unknown"
        val lines = users.lines().filter(String::isNotBlank)
        if (lines.firstOrNull()?.trim() != "Users:") return "unknown"
        val ids = lines.drop(1).map { userList.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return "unknown" }
        return when {
            ids == listOf(0) && t.user == 0 -> null
            t.expert -> null.also { warn += "users" }
            else -> "users"
        }
    }

    private fun network(t: Target, saved: JSONObject, action: String, warn: MutableSet<String>,
                        reapply: Boolean = false): JSONObject {
        val before = firewall(t.pkg) ?: return JSONObject().put("lock", t.lock ?: "unsupported")
        val owned = "network:${t.identity}"
        val ownsRule = saved.optString(owned) == before.boot
        val others = !before.enabled && chainRules()?.all { it == t.uid && ownsRule } != true
        val lock = networkLock(t, warn) ?: when {
            before.denied && !ownsRule -> if (t.expert) null.also { warn += "external" } else "external"
            others -> if (t.expert) null.also { warn += "chain" } else "chain"
            else -> null
        }
        var error = false
        if (action != "network" && lock == null) {
            if (target(t.pkg, t.uid, t.user, t.expert)?.copy(warn = t.warn) != t || networkLock(t, warn) != null ||
                firewall(t.pkg) != before) {
                return JSONObject().put("lock", "unknown")
            }
            val allow = action == "networkAllow"
            if (!allow) {
                // Only automatic reapplication may inherit a batch receipt across boots.
                if (!before.denied && !reapply) RestrictionReceipt(saved, t.identity).forget(Restriction.NETWORK)
                saved.put(owned, before.boot)
                if (!before.enabled) saved.put("chain", before.boot)
                write(saved)
            }
            connectivity("set-package-networking-enabled", "$allow", t.pkg)
            if (!allow && !before.enabled && firewall(t.pkg)?.denied == true) {
                if (t.expert || chainRules() == setOf(t.uid)) connectivity("set-chain3-enabled", "true")
                if (firewall(t.pkg)?.enabled == false) connectivity("set-package-networking-enabled", "true", t.pkg)
            }
            val after = firewall(t.pkg) ?: return JSONObject().put("lock", "unknown")
            error = if (allow) after.denied else !after.denied || !after.enabled
            if (!after.denied) {
                saved.remove(owned)
                RestrictionReceipt(saved, t.identity).forget(Restriction.NETWORK)
                if (saved.optString("chain") == before.boot && chainRules()?.isEmpty() == true) {
                    if (after.enabled) connectivity("set-chain3-enabled", "false")
                    if (firewall(t.pkg)?.enabled == false) saved.remove("chain")
                }
                write(saved)
            }
        }
        val current = firewall(t.pkg) ?: return JSONObject().put("lock", "unknown")
        return JSONObject().put("lock", lock).put("allowed", !(current.enabled && current.denied))
            .put("boot", current.boot.toInt()).put("installedAt", t.installedAt)
            .put("owned", current.denied && saved.optString(owned) == current.boot)
            .put("failed", error || action != "network" && lock != null)
    }

    /** [op]'s modes for [t], read one op at a time so package and UID modes are told apart. */
    private fun opState(t: Target, op: String): OpState? =
        command("cmd", "appops", "get", "--user", "${t.user}", t.pkg, op)?.let { opState(it, op) }

    /** Sets and restores only the selected package's mode. A UID denial or unowned package denial is read-only. */
    private fun ops(t: Target, saved: JSONObject, action: String, names: List<String>): JSONObject {
        val lock = t.lock?.takeIf { it != "shared" }
        val key = "ops:${t.identity}"
        val owned = saved.optJSONObject(key) ?: JSONObject().also { saved.put(key, it) }
        val failed = JSONArray()
        var denied = false
        var previousMode: String? = null
        var desiredModeOut: String? = null
        val states = if (action == "ops") {
            // Each answer distinguishes UID and package modes. Limit simultaneous command processes.
            val reads = names.distinct().associateWith { op -> opReads.submit<OpState?> { opState(t, op) } }
            reads.mapValuesTo(LinkedHashMap()) { it.value.get() }
        } else if (action == "confirmOpAllow" || action == "confirmOpDeny") {
            val states = mutableMapOf<String, OpState?>()
            val allow = action == "confirmOpAllow"
            val raw = names.single()
            val op = if (allow) raw else raw.substringBefore(':')
            val priorMode = if (allow) "" else raw.substringAfter(':')
            val after = opState(t, op)
            states[op] = after
            if (lock != null || after == null || target(t.pkg, t.uid, t.user, t.expert) != t) {
                failed.put(op)
            } else if (!allow) {
                if (after.pkg == "ignore" && after.denied) {
                    Restriction.entries.find { it.op == op }?.let { RestrictionReceipt(saved, t.identity).forget(it) }
                    owned.put(op, priorMode)
                    write(saved)
                } else {
                    failed.put(op)
                }
            } else {
                if (!after.denied && after.pkg != "ignore") {
                    owned.remove(op)
                    if (owned.length() == 0) saved.remove(key)
                    Restriction.entries.find { it.op == op }?.let { RestrictionReceipt(saved, t.identity).forget(it) }
                    write(saved)
                } else {
                    failed.put(op)
                }
            }
            states
        } else {
            val states = mutableMapOf<String, OpState?>()
            val op = names.single()
            val before = opState(t, op)
            states[op] = before
            val savedMode = owned.optString(op)
            if (lock != null || before == null || before.editLock(savedMode) != null ||
                target(t.pkg, t.uid, t.user, t.expert) != t
            ) {
                failed.put(op)
            } else {
                val allow = action == "opAllow"
                if (before.denied == allow) {
                    val desiredMode = if (allow) savedMode else "ignore"
                    previousMode = before.packageMode
                    desiredModeOut = desiredMode
                    if (!allow) {
                        Restriction.entries.find { it.op == op }?.let { RestrictionReceipt(saved, t.identity).forget(it) }
                        owned.put(op, before.packageMode)
                        write(saved)
                    }
                    val res = runCommand("cmd", "appops", "set", "--user", "${t.user}", t.pkg, op, desiredMode)
                    if ((res == null || res.exitCode != 0 || res.truncated) &&
                        PackageChangeFailure.fromCommandOutput(res?.output.orEmpty()) == PackageChangeFailure.PERMISSION_DENIED) {
                        denied = true
                    }
                    val after = opState(t, op)
                    states[op] = after
                    if (after == null || after.packageMode != desiredMode || after.denied == allow) failed.put(op)
                    if (after != null && after.pkg != "ignore") {
                        owned.remove(op)
                        if (owned.length() == 0) saved.remove(key)
                        Restriction.entries.find { it.op == op }?.let { RestrictionReceipt(saved, t.identity).forget(it) }
                        write(saved)
                    }
                }
            }
            states
        }
        val rows = JSONArray()
        for ((op, state) in states) {
            if (state == null) continue
            rows.put(JSONObject().put("op", op).put("mode", state.mode).put("allowed", !state.denied)
                .put("lock", state.editLock(owned.optString(op))))
        }
        if (rows.length() == 0 && names.isNotEmpty()) {
            return JSONObject().put("lock", lock ?: "unknown").put("failed", failed)
                .apply { if (denied && failed.length() > 0) put("denied", true) }
        }
        return JSONObject().put("lock", lock).put("ops", rows).put("failed", failed)
            .apply {
                if (denied && failed.length() > 0) put("denied", true)
                if (failed.length() > 0 && previousMode != null && desiredModeOut != null) {
                    put("previousMode", previousMode).put("desiredMode", desiredModeOut)
                }
            }
    }

    /** The app's standby bucket as the system reports it (10 active ... 45 restricted), or null. */
    private fun bucket(t: Target): Int? =
        command("am", "get-standby-bucket", "--user", "${t.user}", t.pkg)?.trim()?.toIntOrNull()

    private fun battery(pkg: String): String? = command("dumpsys", "deviceidle", "whitelist")?.let { batteryState(it, pkg) }

    private fun running(t: Target): Boolean? = runCatching {
        val result = Shell.run(listOf("dumpsys", "activity", "processes", t.pkg), timeoutMs = 5_000)
        if (result.exitCode == 0) PackageDump.processRunning(result.output, t.user) else null
    }.getOrNull()

    /**
     * Reads or changes how the app may run in the background, through Android's own controls:
     * force-stop, the standby bucket (restricted), and the user's battery-optimization exemption.
     * What it changes is kept under "background:<identity>", so it can be put back as it was.
     */
    private fun background(t: Target, saved: JSONObject, action: String): JSONObject {
        val key = "background:${t.identity}"
        val owned = saved.optJSONObject(key) ?: JSONObject()
        val lock = t.lock
        var failed = false
        if (action != "background") {
            if (lock != null || target(t.pkg, t.uid, t.user, t.expert) != t) {
                failed = true
            } else when (action) {
                "forceStop" -> {
                    command("am", "force-stop", "--user", "${t.user}", t.pkg)
                    failed = running(t) != false
                }
                "bucketRestrict" -> {
                    val before = bucket(t)
                    if (before == null || before < BUCKET_ACTIVE || android.os.Build.VERSION.SDK_INT < 30) failed = true
                    else if (before < BUCKET_RESTRICTED) {
                        RestrictionReceipt(saved, t.identity).forget(Restriction.STANDBY)
                        owned.put("bucket", before)
                        saved.put(key, owned)
                        write(saved)
                        command("am", "set-standby-bucket", "--user", "${t.user}", t.pkg, "restricted")
                        if (bucket(t) != BUCKET_RESTRICTED) {
                            failed = true
                            owned.remove("bucket")
                        }
                    }
                }
                "bucketRestore" -> {
                    val original = owned.optInt("bucket", -1)
                    if (original < BUCKET_ACTIVE || original >= BUCKET_RESTRICTED) failed = true
                    else if (bucket(t) == BUCKET_RESTRICTED) {
                        command("am", "set-standby-bucket", "--user", "${t.user}", t.pkg, bucketName(original))
                        failed = bucket(t)?.let { it >= BUCKET_RESTRICTED } != false
                    }
                    if (!failed) {
                        owned.remove("bucket")
                        RestrictionReceipt(saved, t.identity).forget(Restriction.STANDBY)
                    }
                }
                "batteryRemove" -> when (battery(t.pkg)) {
                    BATTERY_USER -> {
                        owned.put("battery", true)
                        saved.put(key, owned)
                        write(saved)
                        command("cmd", "deviceidle", "whitelist", "-${t.pkg}")
                        if (battery(t.pkg) != BATTERY_NONE) {
                            failed = true
                            owned.remove("battery")
                        }
                    }
                    BATTERY_NONE -> Unit
                    else -> failed = true
                }
                "batteryRestore" -> {
                    if (owned.optBoolean("battery") && battery(t.pkg) == BATTERY_NONE) {
                        command("cmd", "deviceidle", "whitelist", "+${t.pkg}")
                        failed = battery(t.pkg) != BATTERY_USER
                    }
                    if (!failed) owned.remove("battery")
                }
            }
            if (owned.length() == 0) saved.remove(key) else saved.put(key, owned)
            write(saved)
        }
        val bucket = bucket(t)
        val battery = battery(t.pkg)
        return JSONObject().put("lock", lock)
            .put("running", running(t))
            .put("bucket", bucket)
            .put("bucketOwned", owned.has("bucket") && bucket == BUCKET_RESTRICTED)
            .put("restrictSupported", android.os.Build.VERSION.SDK_INT >= 30)
            .put("battery", battery)
            .put("batteryOwned", owned.optBoolean("battery") && battery == BATTERY_NONE)
            .put("failed", failed)
    }

    /**
     * Every change this app made through the monitor that is still in effect, each read back now:
     * permissions and app ops it turned off, a restricted standby bucket, a removed battery exemption.
     * Network rules are listed by [ownedNetworkRules]. An app installed again since is left out.
     */
    fun ownedChanges(user: Int): JSONArray {
        // Rechecking many apps can take seconds. Only the ledger read must exclude writers.
        val saved = readLedger()
        val byIdentity = LinkedHashMap<String, JSONObject>()
        for (key in saved.keys()) {
            val kind = key.substringBefore(':')
            if (kind !in setOf("permissions", "ops", "background")) continue
            saved.optJSONObject(key)?.takeIf { it.length() > 0 }?.let { byIdentity.getOrPut(key.substringAfter(':')) { JSONObject() }.put(kind, it) }
        }
        val out = JSONArray()
        // Read deviceidle whitelist at most once across all owned apps instead of once per app.
        val whitelistDump by lazy { command("dumpsys", "deviceidle", "whitelist") }
        for ((identity, kinds) in byIdentity) {
            val parts = identity.split(':', limit = 3)
            if (parts.size != 3) continue
            val uid = parts[0].toIntOrNull() ?: continue
            val pkg = parts[2]
            val t = target(pkg, uid, user, false)?.takeIf { it.identity == identity } ?: continue
            val row = JSONObject().put("pkg", pkg).put("uid", uid).put("installedAt", t.installedAt)
            kinds.optJSONObject("permissions")?.let { owned ->
                val info = if (user == 0) runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() else null
                val off = if (info?.applicationInfo?.uid == uid && info.firstInstallTime == t.installedAt) {
                    info.requestedPermissions.orEmpty().filterIndexed { index, name ->
                        owned.optBoolean(name) && info.requestedPermissionsFlags?.getOrNull(index)
                            ?.let { it and REQUESTED_PERMISSION_GRANTED == 0 } == true
                    }
                } else emptyList()
                if (off.isNotEmpty()) row.put("permissions", JSONArray(off))
            }
            kinds.optJSONObject("ops")?.let { owned ->
                val off = owned.keys().asSequence().toList().filter { op -> opState(t, op)?.let { it.denied && it.pkg == "ignore" } == true }
                if (off.isNotEmpty()) row.put("ops", JSONArray(off))
            }
            kinds.optJSONObject("background")?.let { owned ->
                if (owned.has("bucket") && bucket(t) == BUCKET_RESTRICTED) row.put("bucket", true)
                if (owned.optBoolean("battery") && whitelistDump?.let { batteryState(it, pkg) } == BATTERY_NONE) row.put("battery", true)
            }
            if (row.length() > 3) out.put(row)
        }
        return out
    }

    /**
     * Which apps hold each special access, as Android reports it for [user]: app ops set to allow,
     * the battery-optimization exemptions, enabled accessibility services and notification listeners.
     * An answer that could not be read is left out rather than reported empty.
     */
    fun capabilities(user: Int, ops: List<String>): JSONObject {
        val out = JSONObject()
        val byOp = JSONObject()
        val offByOp = JSONObject()
        // Run the heavy package dump and global system queries in parallel with per-op queries.
        val lockedTask = overviewReads.submit<Pair<Map<String, Set<String>>, Map<String, Set<String>>>?> {
            command("dumpsys", "package", "packages")?.let { PackageDump.lockedGrants(it, user) }
        }
        val whitelistTask = overviewReads.submit<String?> { command("dumpsys", "deviceidle", "whitelist") }
        val accessibilityTask = overviewReads.submit<String?> {
            command("settings", "--user", "$user", "get", "secure", "enabled_accessibility_services")
        }
        val listenersTask = overviewReads.submit<String?> {
            command("settings", "--user", "$user", "get", "secure", "enabled_notification_listeners")
        }
        val networkTask = overviewReads.submit<Boolean> {
            connectivity("get-chain3-enabled")?.trim() in setOf("chain:enabled", "chain:disabled")
        }
        val reads = ops.distinct().filter(opName::matches).associateWith { op -> overviewReads.submit<Pair<List<String>, List<String>>?> {
            fun query(mode: String) = command("cmd", "appops", "query-op", "--user", "$user", op, mode)
                ?.takeUnless { it.trimStart().startsWith("Error") }?.let(::packageLines)
            val allowed = query("allow") ?: return@submit null
            // Set off explicitly: the rest of the apps holding the permission behind the op have it by default.
            val ignored = query("ignore") ?: return@submit null
            val denied = query("deny") ?: return@submit null
            allowed to (ignored + denied).distinct()
        } }
        for ((op, read) in reads) {
            val (allowed, off) = read.get() ?: continue
            byOp.put(op, JSONArray(allowed))
            offByOp.put(op, JSONArray(off))
        }
        out.put("ops", byOp).put("opsOff", offByOp)
        // Grants only the system may take back, so the pages can say so instead of offering a switch.
        lockedTask.get()?.let { (fixed, role) ->
            fun json(m: Map<String, Set<String>>) = JSONObject().apply { m.forEach { (k, v) -> put(k, JSONArray(v.sorted())) } }
            out.put("fixed", json(fixed)).put("role", json(role))
        }
        whitelistTask.get()?.let { dump ->
            val rows = dump.lines().map { it.trim().split(',') }.filter { it.size >= 2 && PACKAGE.matches(it[1]) }
            out.put("batteryUser", JSONArray(rows.filter { it[0] == "user" }.map { it[1] }.distinct()))
            out.put("batterySystem", JSONArray(rows.filter { it[0].startsWith("system") }.map { it[1] }.distinct()))
        }
        accessibilityTask.get()?.let {
            out.put("accessibility", JSONArray(componentPackages(it)))
        }
        listenersTask.get()?.let {
            out.put("listeners", JSONArray(componentPackages(it)))
        }
        // Per-app firewall uses connectivity chain3 (Android 13/14+ Connectivity mainline); absent on older builds.
        out.put("networkSupported", networkTask.get())
        return out
    }

    /**
     * Requested and granted permissions of [packages] for [user], read as the shell, which every app
     * is visible to: some phones hide most apps from Jiumi itself unless it holds their own app-list
     * permission. Only [wanted] permissions are listed; a package that cannot be read is left out.
     */
    fun packagePermissions(user: Int, packages: List<String>, wanted: Set<String>): JSONObject {
        val out = JSONObject()
        if (user != 0) return out
        for (pkg in packages) {
            val info = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() ?: continue
            val app = info.applicationInfo ?: continue
            val (requested, granted) = requestedPermissions(info.requestedPermissions, info.requestedPermissionsFlags, wanted)
            out.put(pkg, JSONObject().put("uid", app.uid).put("flags", app.flags)
                .put("requested", JSONArray(requested)).put("granted", JSONArray(granted)))
        }
        return out
    }

    private fun write(saved: JSONObject) {
        val output = ledger.startWrite()
        try {
            output.write(saved.toString().encodeToByteArray())
            ledger.finishWrite(output)
        } catch (error: Exception) {
            ledger.failWrite(output)
            throw error
        }
    }

    internal companion object {
        /**
         * Reads `appops get <pkg> <op>`: "Uid mode: OP: mode" is the UID's, "OP: mode" the package's;
         * "No operations." means neither is set. Null when the answer is neither.
         */
        fun opState(output: String, op: String): OpState? {
            val lines = output.lines().map(String::trim)
            var pkg: String? = null
            var uid: String? = null
            for (line in lines) {
                val match = opRow.matchEntire(line) ?: continue
                if (match.groupValues[2] != op) continue
                if (match.groupValues[1].isNotEmpty()) uid = match.groupValues[3] else pkg = match.groupValues[3]
            }
            if (pkg == null && uid == null && "No operations." !in lines) return null
            return OpState(pkg, uid)
        }

        /**
         * Where `dumpsys deviceidle whitelist` puts [pkg]: "system" (the phone's own list, which only it
         * may change), "user" (exempted in the battery settings) or "none". Rows read "kind,package,uid".
         */
        fun batteryState(dump: String, pkg: String): String {
            val kinds = dump.lineSequence().map { it.trim().split(',') }.filter { it.size >= 2 && it[1] == pkg }.map { it[0] }.toList()
            return when {
                kinds.any { it.startsWith("system") } -> BATTERY_SYSTEM
                "user" in kinds -> BATTERY_USER
                else -> BATTERY_NONE
            }
        }

        /**
         * The [wanted] permissions among [requested], and those of them the flags mark granted, as
         * PackageInfo reports them (requestedPermissionsFlags runs alongside requestedPermissions).
         */
        fun requestedPermissions(requested: Array<String>?, flags: IntArray?, wanted: Set<String>): Pair<List<String>, List<String>> {
            val names = requested.orEmpty()
            val asked = names.filter { it in wanted }.distinct()
            val granted = names.indices.filter { i ->
                names[i] in wanted && ((flags?.getOrNull(i) ?: 0) and REQUESTED_PERMISSION_GRANTED) != 0
            }.map { names[it] }.distinct()
            return asked to granted
        }

        /** A command's first words, without package names or other arguments, for the log. */
        fun commandHead(args: List<String>): String =
            args.takeWhile { !it.startsWith("-") && !PACKAGE.matches(it) }.take(3).joinToString(" ")

        /** The package names an `appops query-op` answer lists, one per line. */
        fun packageLines(output: String): List<String> =
            output.lineSequence().map(String::trim).filter(PACKAGE::matches).distinct().toList()

        /** The packages of a "pkg/class:pkg/class" component list, as secure settings keep them; "null" is none. */
        fun componentPackages(value: String): List<String> =
            value.trim().split(':').map { it.substringBefore('/').trim() }.filter(PACKAGE::matches).distinct()

        /** The name `am set-standby-bucket` takes for a bucket recorded before restricting the app. */
        fun bucketName(bucket: Int): String = when {
            bucket <= 10 -> "active"
            bucket <= 20 -> "working_set"
            bucket <= 30 -> "frequent"
            bucket <= 40 -> "rare"
            else -> "active"
        }

        const val BUCKET_ACTIVE = 10
        const val BUCKET_RESTRICTED = 45
        const val BATTERY_SYSTEM = "system"
        const val BATTERY_USER = "user"
        const val BATTERY_NONE = "none"
        private const val USER_RANGE = 100_000
        /** PackageInfo.REQUESTED_PERMISSION_GRANTED, kept here so the parsing above runs without the framework. */
        private const val REQUESTED_PERMISSION_GRANTED = 2
        private const val GRANTS_CACHE_MS = 15_000L
        private const val SLOW_COMMAND_MS = 3_000L
        private val backgroundActions = setOf("background", "forceStop", "bucketRestrict", "bucketRestore", "batteryRemove",
            "batteryRestore")
        private val actions = setOf("permissions", "allow", "deny", "denyAll", "restoreAll", "confirmAllow", "confirmDeny",
            "network", "networkAllow", "networkDeny", "ops", "opAllow", "opDeny", "confirmOpAllow", "confirmOpDeny") + backgroundActions
        private val PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")
        private val opName = Regex("""[A-Z0-9_]+""")
        private val opRow = Regex("""(Uid mode: )?([A-Z0-9_]+): ([a-z]+)\b.*""")
        private val opList = Regex("""[A-Z0-9_]+(?:,[A-Z0-9_]+)*""")
        private val confirmOpDenyPayload = Regex("""[A-Z0-9_]+:(?:default|allow|foreground|ignore|deny|errored)""")
        private val deniedModes = setOf("ignore", "deny", "errored")
        private val userList = Regex("""UserInfo\{(\d+):[^}]*\}(?:\s+running)?""")
        private val permissionList = Regex("""[A-Za-z0-9_.]+(?:,[A-Za-z0-9_.]+)*""")
        private val firewallRow = Regex("""(\d+)\s+(.+)""")
    }
}
