// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.data.Capabilities
import com.ybblab.jiumi.data.ClipboardStatus
import com.ybblab.jiumi.data.CLIPBOARD_READ_OP
import com.ybblab.jiumi.ui.icons.JiumiIcons
import com.ybblab.jiumi.ui.theme.Ink
import com.ybblab.jiumi.ui.theme.StatusWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class PermissionRow(
    val name: String, val label: String, val group: String, val icon: ImageVector, val editable: Boolean
)

/** An app op from rules/app_ops.json; [permission] is what the app must request for it to be listed. */
private data class OpRule(val op: String, val permission: String?, val label: Int, val icon: String)

/** What one access page manages: the app's permissions and app ops, or its network access. */
enum class AccessKind(val read: String) { PERMISSIONS("permissions"), NETWORK("network") }

/** Report and activity ticks do not change which controls the app can use. */
@Composable
internal fun accessStatus(controller: MonitorController): Pair<Boolean, Boolean> {
    val monitor = controller.state.collectAsStateWithLifecycle()
    val status by remember(monitor) {
        derivedStateOf(structuralEqualityPolicy()) { monitor.value.run { running to expertMode } }
    }
    return status
}

@Composable
fun AppAccessScreen(controller: MonitorController, labels: AppLabels, key: AppKey, kind: AccessKind, onBack: () -> Unit) {
    if (kind == AccessKind.PERMISSIONS) {
        AppPermissions(controller, labels, key, onBack)
        return
    }
    val scope = rememberCoroutineScope()
    val (running, _) = accessStatus(controller)
    val management = controller.networkManagement
    val networkPolicy by management.state.collectAsStateWithLifecycle()
    val managed = networkPolicy.apps[key.pkg]?.takeIf { it.key == key }
    var policySaveFailed by remember(key, kind) { mutableStateOf(false) }
    val readAction = kind.read
    var state by remember(key, kind) { mutableStateOf<JSONObject?>(null) }
    var pending by remember(key, kind) { mutableStateOf(true) }
    var lastAction by remember(key, kind) { mutableStateOf(readAction) }
    fun refresh(action: String) {
        if (pending) return
        pending = true
        policySaveFailed = false
        lastAction = action
        scope.launch {
            state = controller.appAccess(key, action).also {
                policySaveFailed = it?.optBoolean("policySaveFailed") == true
            }
            pending = false
        }
    }
    fun reload() = refresh(readAction)
    LaunchedEffect(key, kind, running, managed?.verifiedBoot) {
        state = controller.appAccess(key, readAction)
        pending = false
    }
    val lock = state?.optString("lock").orEmpty()
    val installedAt = state?.optLong("installedAt")?.takeIf { it > 0 }
    val trackedInstallation = managed?.takeIf { installedAt == null || it.installedAt == installedAt }
    val boot = management.boot
    val restoreStatus = if (trackedInstallation != null && boot != trackedInstallation.verifiedBoot) {
        when {
            boot == null -> R.string.network_management_status_unknown
            trackedInstallation.pkg in networkPolicy.restoreFailures -> R.string.network_management_restore_failed
            networkPolicy.shouldRestore(trackedInstallation, boot) -> R.string.network_management_restore_pending
            else -> R.string.network_management_not_restored
        }
    } else null
    val switchFailed = state?.optBoolean("failed") == true
    val peers = state?.optJSONArray("peers")?.let { a -> List(a.length(), a::getString) }.orEmpty()
        .joinToString(stringResource(R.string.list_separator))
    val warn = state?.optJSONArray("warn")?.let { a -> List(a.length(), a::getString) }.orEmpty()

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()).padding(bottom = 32.dp)
    ) {
        AccessHeader(labels, key, R.string.access_network, onBack)
        val readable = state?.has("allowed") == true
        if (lock.isEmpty() && readable) GroupTitle(stringResource(R.string.access_scope))
        if (readable || lock.isNotEmpty() && lock !in setOf("unknown", "monitor", "timeout")) {
            val allowedBySystem = state?.optBoolean("allowed") == true
            // The switch can clear a saved restriction that's still waiting to be restored.
            val allowSelected = allowedBySystem && trackedInstallation == null
            Card {
                ListRow(
                    stringResource(R.string.access_network_allow),
                    subtitle = if (lock.isEmpty()) {
                        stringResource(restoreStatus ?: if (allowedBySystem) R.string.access_not_blocked else R.string.access_blocked)
                    } else null,
                    subtitleColor = if (restoreStatus == R.string.network_management_restore_failed) StatusWarning else Ink.secondary,
                    leading = { IconTile(JiumiIcons.Network) },
                    onClick = if (!pending && lock.isEmpty()) ({
                        refresh(if (allowSelected) "networkDeny" else "networkAllow")
                    }) else null
                ) {
                    if (lock.isEmpty()) JiumiSwitch(allowSelected, enabled = !pending) {
                        refresh(if (it) "networkAllow" else "networkDeny")
                    } else TrailingValue(stringResource(R.string.access_read_only))
                }
            }
            if (lock.isEmpty()) GroupFooter(stringResource(R.string.access_network_note))
        }
        when {
            pending -> GroupFooter(stringResource(if (lastAction == readAction) R.string.access_reading else R.string.access_applying))
            lock == "timeout" -> Feedback(stringResource(R.string.access_timeout), ::reload)
            !readable && (lock.isEmpty() || lock == "unknown") -> Feedback(stringResource(R.string.access_unknown), ::reload)
            lock.isNotEmpty() -> GroupFooter(stringResource(when (lock) {
                "shared" -> R.string.access_lock_shared
                "protected" -> R.string.access_lock_protected
                "users" -> R.string.access_lock_users
                "external" -> R.string.access_lock_external
                "chain" -> R.string.access_lock_chain
                "unsupported" -> R.string.access_lock_unsupported
                "monitor" -> R.string.access_lock_monitor_network
                else -> R.string.access_unknown
            }))
            switchFailed -> Feedback(stringResource(R.string.access_rule_failed)) { refresh(lastAction) }
        }
        if (!pending && lock == "shared" && peers.isNotEmpty()) GroupFooter(peers)
        // What expert mode let through: said plainly, since the change reaches past this app.
        if (!pending && lock.isEmpty()) warn.forEach { w ->
            when (w) {
                "shared" -> GroupFooter(stringResource(R.string.access_warn_shared, peers), warning = true)
                "users" -> GroupFooter(stringResource(R.string.access_warn_users), warning = true)
                "external" -> GroupFooter(stringResource(R.string.access_warn_external), warning = true)
                "chain" -> GroupFooter(stringResource(R.string.access_warn_chain), warning = true)
            }
        }
        if (policySaveFailed) GroupFooter(stringResource(R.string.network_management_save_error), warning = true)
        if (restoreStatus != null && (!readable || lock.isNotEmpty())) {
            GroupFooter(stringResource(restoreStatus), warning = restoreStatus == R.string.network_management_restore_failed)
        }
    }
}

@Composable
private fun AccessHeader(labels: AppLabels, key: AppKey, title: Int, onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(JiumiIcons.ArrowBack, stringResource(R.string.action_back), tint = Ink.primary)
    }
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text(stringResource(title),
            style = MaterialTheme.typography.headlineSmall, color = Ink.primary)
        Text(labels.label(key), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Ink.primary)
        key.pkg?.let { pkg ->
            CopyablePackageText(pkg, color = Ink.secondary, maxLines = Int.MAX_VALUE)
        }
    }
    Spacer(Modifier.height(20.dp))
}

@Composable
internal fun Feedback(message: String, retry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = StatusWarning)
        ActionText(stringResource(R.string.update_retry), onClick = retry)
    }
}

internal data class RuntimeGrant(val allowed: Boolean?, val editable: Boolean, val owned: Boolean, val role: Boolean)

private fun JSONObject.strings(name: String) =
    optJSONArray(name)?.let { array -> List(array.length(), array::getString) }.orEmpty()

/**
 * The controller returns a full permission readback, but just the one op for an op change.
 * Keep verified answers separate from queued switch positions, including during a failed read.
 * All entries are made from the screen's main-thread scope.
 */
internal class PermissionEditor(private val request: suspend (String, String) -> JSONObject?) {
    private val writes = Mutex()
    private var generation = 0
    var state by mutableStateOf<JSONObject?>(null)
        private set
    var grants by mutableStateOf(emptyMap<String, RuntimeGrant>())
        private set
    var lock by mutableStateOf("loading")
        private set
    var pending by mutableStateOf(emptyMap<String, Boolean>())
        private set
    var batch by mutableStateOf(false)
        private set
    var failed by mutableStateOf(emptySet<String>())
        private set
    var denied by mutableStateOf(false)
        private set
    var partial by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    var ops by mutableStateOf(emptyMap<String, JSONObject>())
        private set
    var opsLock by mutableStateOf("loading")
        private set
    var opPending by mutableStateOf(emptyMap<String, Boolean>())
        private set
    var opFailed by mutableStateOf(emptySet<String>())
        private set
    var opDenied by mutableStateOf(false)
        private set

    private fun accept(answer: JSONObject?) {
        val rows = answer?.optJSONArray("rows")
        lock = answer?.optString("lock").orEmpty().ifEmpty { if (rows == null) "unknown" else "" }
        if (rows == null || lock == "monitor" && state != null) return
        val owned = answer.strings("owned").toSet()
        state = answer
        grants = buildMap {
            repeat(rows.length()) { i ->
                val item = rows.getJSONObject(i)
                val name = item.getString("name")
                val allowed = item.opt("allowed") as? Boolean
                put(name, RuntimeGrant(allowed, allowed != null && item.optBoolean("editable"),
                    allowed == false && name in owned, item.optBoolean("role")))
            }
        }
    }

    suspend fun load(opsFor: (Set<String>) -> List<String>) {
        // Do not replay a queued change after the monitor disconnects or a new read starts.
        generation++
        lock = "loading"
        opsLock = "loading"
        writes.withLock { accept(request("permissions", "")) }
        failed = emptySet()
        denied = false
        opFailed = emptySet()
        opDenied = false
        partial = null
        if (lock.isNotEmpty() && lock != "shared" && lock != "protected") {
            opsLock = lock
            return
        }
        val names = opsFor(grants.keys)
        if (names.isEmpty()) {
            ops = emptyMap()
            opsLock = ""
            return
        }
        val result = request("ops", names.joinToString(","))
        val rows = result?.optJSONArray("ops")
        opsLock = result?.optString("lock").orEmpty().ifEmpty { if (rows == null) "unknown" else "" }
        if (rows != null) ops = List(rows.length(), rows::getJSONObject).associateBy { it.getString("op") }
    }

    fun shown(name: String): Boolean? = pending[name] ?: grants[name]?.allowed

    val restorable: Int get() = if (state?.optBoolean("restore") == true)
        grants.values.count { it.editable && it.owned } else 0

    // If only some grants could be revoked, the primary switch still offers to turn off the rest.
    // Give the user a way to restore the successful revocations without having to revoke any more.
    val offerRestore: Boolean get() = partial != null && lock.isEmpty() && restorable > 0 &&
        grants.values.any { it.editable && it.allowed == true }

    /** A batch affects granted runtime permissions or Jiumi's still-revoked grants, never app ops. */
    suspend fun change(allow: Boolean, name: String? = null) {
        if (lock.isNotEmpty() || batch || name in pending) return
        if (name == null && (pending.isNotEmpty() || allow && restorable == 0)) return
        val targets = grants.filter { (permission, grant) ->
            grant.editable && grant.allowed != allow &&
                if (name != null) permission == name else !allow || grant.owned
        }.keys
        if (targets.isEmpty()) return
        val action = when {
            name == null -> if (allow) "restoreAll" else "denyAll"
            else -> if (allow) "allow" else "deny"
        }
        val started = generation
        batch = name == null
        pending = pending + targets.associateWith { allow }
        failed = failed - targets
        denied = false
        partial = null
        try {
            writes.withLock {
                if (started != generation || lock.isNotEmpty()) return
                val answer = request(action, targets.joinToString(","))
                if (started != generation) return
                accept(answer)
                if (lock.isNotEmpty() || answer == null) return
                val missed = answer.strings("failed").toSet() + targets.filter { grants[it]?.allowed != allow }
                failed = failed + missed
                if (missed.isNotEmpty() && answer.optBoolean("denied")) denied = true
                if (name == null && missed.isNotEmpty()) partial = answer.optInt("changed") to missed.size
            }
        } finally {
            pending = pending - targets
            if (name == null) batch = false
        }
    }

    suspend fun changeOp(op: String, allow: Boolean) {
        if (opsLock.isNotEmpty() || op in opPending || ops[op]?.optString("lock") != "") return
        val started = generation
        opPending = opPending + (op to allow)
        opFailed = opFailed - op
        opDenied = false
        try {
            writes.withLock {
                if (started != generation || opsLock.isNotEmpty()) return
                val result = request(if (allow) "opAllow" else "opDeny", op)
                if (started != generation) return
                val row = result?.optJSONArray("ops")?.optJSONObject(0)?.takeIf { it.optString("op") == op }
                opsLock = result?.optString("lock").orEmpty().ifEmpty { if (row == null) "unknown" else "" }
                if (row == null) return
                ops = ops + (op to row)
                if (op in result.strings("failed") || row.opt("allowed") != allow) {
                    opFailed = opFailed + op
                    if (result.optBoolean("denied")) opDenied = true
                }
            }
        } finally {
            opPending = opPending - op
        }
    }
}

/** Labels and order depend only on declarations and editability. Switch values never invalidate them. */
private fun permissionGroups(context: Context, declarations: Map<String, Boolean>): Map<Pair<Boolean, String>, List<PermissionRow>> {
    val pm = context.packageManager
    val categories = Capabilities.groupsOf(context)
    return declarations.map { (name, editable) ->
        val label = runCatching { pm.getPermissionInfo(name, 0).loadLabel(pm).toString() }.getOrDefault(name)
        val category = categories[name]
        @Suppress("DiscouragedApi")
        val labelId = if (editable && category != null)
            context.resources.getIdentifier("access_group_$category", "string", context.packageName) else 0
        val group = context.getString(when {
            !editable -> R.string.access_group_locked
            labelId != 0 -> labelId
            else -> R.string.access_group_other
        })
        val icon = when (category) {
            "location" -> JiumiIcons.MapPin
            "camera" -> JiumiIcons.Camera
            "contacts" -> JiumiIcons.Person
            "media" -> JiumiIcons.Image
            "notifications" -> JiumiIcons.Notifications
            "phone" -> JiumiIcons.Phone
            "messages" -> JiumiIcons.MessageCheck
            "calendar" -> JiumiIcons.Calendar
            "nearby" -> JiumiIcons.Link
            "health", "microphone" -> JiumiIcons.Activity
            else -> JiumiIcons.Lock
        }
        PermissionRow(name, label, group, icon, editable)
    }.sortedWith(compareBy({ !it.editable }, { it.group }, { it.label })).groupBy { it.editable to it.group }
}

private fun readOpRules(context: Context): List<OpRule> {
    val list = JSONObject(context.assets.open("rules/app_ops.json").bufferedReader().use { it.readText() }).getJSONArray("ops")
    return List(list.length()) { i ->
        val o = list.getJSONObject(i)
        @Suppress("DiscouragedApi")
        val label = context.resources.getIdentifier("appop_" + o.getString("label"), "string", context.packageName)
        OpRule(o.getString("op"), o.optString("permission").ifEmpty { null }, label, o.getString("icon"))
    }
}

/** Reuse the permission editor so both pages respect UID and externally owned denials. */
@Composable
internal fun BackgroundOps(controller: MonitorController, key: AppKey) {
    val scope = rememberCoroutineScope()
    val status = accessStatus(controller)
    val editor = remember(controller, key) {
        PermissionEditor { action, name -> controller.appAccess(key, action, name) }
    }
    val rules = remember {
        listOf(OpRule("RUN_ANY_IN_BACKGROUND", null, R.string.appop_run_in_background, "layers"),
            OpRule("WAKE_LOCK", "android.permission.WAKE_LOCK", R.string.appop_wake_lock, "activity"))
    }
    var revision by remember(key) { mutableStateOf(0) }
    LaunchedEffect(editor, status, revision) {
        editor.load { requested -> rules.filter { it.permission == null || it.permission in requested }.map { it.op } }
    }
    OpsGroup(editor, rules, { revision++ }) { op, allow -> scope.launch { editor.changeOp(op, allow) } }
}

@Composable
private fun AppPermissions(controller: MonitorController, labels: AppLabels, key: AppKey, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status = accessStatus(controller)
    val editor = remember(controller, key) {
        PermissionEditor { action, name -> controller.appAccess(key, action, name) }
    }
    var rules by remember(context) { mutableStateOf(emptyList<OpRule>()) }
    var revision by remember(key) { mutableStateOf(0) }
    val retry: () -> Unit = { revision++ }
    LaunchedEffect(editor, context, status, revision) {
        if (rules.isEmpty()) rules = withContext(Dispatchers.IO) { readOpRules(context) }
        editor.load { requested -> rules.filter { it.permission == null || it.permission in requested }.map { it.op } }
    }
    val declarations = remember(editor.grants) { editor.grants.mapValues { it.value.editable } }
    val groups by produceState(emptyMap<Pair<Boolean, String>, List<PermissionRow>>(), declarations, context) {
        value = withContext(Dispatchers.IO) { permissionGroups(context, declarations) }
    }
    val editable = remember(declarations) { declarations.filterValues { it }.keys }
    val change: (String?, Boolean) -> Unit = { name, allow -> scope.launch { editor.change(allow, name) } }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)
    ) {
        item(key = "header") {
            AccessHeader(labels, key, R.string.access_permissions, onBack)
            val peers = editor.state?.strings("peers").orEmpty().joinToString(stringResource(R.string.list_separator))
            when (editor.lock) {
                "loading" -> GroupFooter(stringResource(R.string.access_reading))
                "monitor" -> GroupFooter(stringResource(R.string.access_lock_monitor_permissions))
                "protected" -> GroupFooter(stringResource(R.string.access_lock_protected))
                "shared" -> {
                    GroupFooter(stringResource(R.string.access_lock_shared))
                    if (peers.isNotEmpty()) GroupFooter(peers)
                }
                "" -> if ("shared" in editor.state?.strings("warn").orEmpty()) {
                    GroupFooter(stringResource(R.string.access_warn_shared, peers), warning = true)
                } else GroupTitle(stringResource(R.string.access_scope))
                else -> Feedback(stringResource(if (editor.lock == "timeout") R.string.access_timeout else R.string.access_unknown), retry)
            }
            if (editor.state != null && declarations.isEmpty()) GroupFooter(stringResource(R.string.access_no_permissions))
        }
        if (editable.isNotEmpty()) item(key = "master") {
            val enabled = editable.count { editor.shown(it) == true }
            val canRestore = editor.restorable > 0
            val available = editor.lock.isEmpty() && (enabled > 0 || canRestore || editor.pending.isNotEmpty())
            val active = available && editor.pending.isEmpty()
            Card {
                ListRow(
                    stringResource(R.string.access_master),
                    stringResource(when {
                        editor.batch -> R.string.access_applying
                        enabled == 0 && !canRestore && editor.pending.isEmpty() -> R.string.access_nothing_to_restore
                        enabled == 0 -> R.string.access_all_off
                        enabled == editable.size -> R.string.access_all_on
                        else -> R.string.access_partial
                    }),
                    leading = { IconTile(JiumiIcons.Lock) },
                    onClick = if (active) ({ change(null, enabled == 0) }) else null
                ) {
                    JiumiSwitch(enabled > 0, enabled = available) { if (active) change(null, it) }
                }
            }
            GroupFooter(stringResource(R.string.access_master_note))
            editor.partial?.let { (changed, failed) ->
                GroupFooter(stringResource(R.string.access_partial_result, changed, failed), warning = true)
            }
            if (editor.denied) {
                GroupFooter(stringResource(R.string.access_permission_denied_hint), warning = true)
            }
            if (editor.offerRestore) ActionText(stringResource(R.string.access_restore_remaining, editor.restorable), active) {
                change(null, true)
            }
        }
        // Place the independently read op list below the runtime switches. Lazy item keys keep the
        // current permission anchored when that list arrives, even in a long read-only section.
        for (modifiable in listOf(true, false)) {
            if (!modifiable && (declarations.isEmpty() || groups.isNotEmpty())) item(key = "ops") {
                OpsGroup(editor, rules, retry) { op, allow -> scope.launch { editor.changeOp(op, allow) } }
            }
            groups.forEach { (group, rows) ->
                if (group.first != modifiable) return@forEach
                item(key = "title:$group") { GroupTitle(group.second, Modifier.padding(top = 16.dp)) }
                itemsIndexed(rows, key = { _, row -> "permission:${row.name}" }) { index, row ->
                    val grant = editor.grants[row.name] ?: return@itemsIndexed
                    val allowed = editor.shown(row.name)
                    val failed = row.name in editor.failed
                    val active = grant.editable && editor.lock.isEmpty() && !editor.batch && row.name !in editor.pending
                    CardSlice(index == 0, index == rows.lastIndex) {
                        if (index > 0) InsetDivider()
                        ListRow(
                            row.label,
                            subtitle = when {
                                failed && allowed == null -> stringResource(R.string.access_unknown)
                                failed -> stringResource(if (allowed == true) R.string.access_deny_failed else R.string.access_allow_failed)
                                grant.role -> stringResource(R.string.access_granted_by_role)
                                else -> null
                            },
                            subtitleColor = if (failed) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                            leading = { IconTile(row.icon) },
                            onClick = if (active) ({ change(row.name, allowed != true) }) else null
                        ) {
                            if (grant.editable && allowed != null) {
                                // Pending work is guarded by the editor. Keep the switch in place and
                                // in its normal colors while the thumb moves to the requested position.
                                JiumiSwitch(allowed, enabled = editor.lock.isEmpty()) { if (active) change(row.name, it) }
                            } else TrailingValue(stringResource(if (allowed == null) R.string.access_read_only else
                                if (allowed) R.string.access_fixed_allowed else R.string.access_fixed_denied))
                        }
                    }
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun OpsGroup(editor: PermissionEditor, rules: List<OpRule>, retry: () -> Unit, onChange: (String, Boolean) -> Unit) {
    val issue = editor.opsLock
    val unavailable = issue.isNotEmpty() && issue != "loading" && issue != editor.lock
    if (editor.ops.isEmpty() && !unavailable) return
    GroupTitle(stringResource(R.string.access_group_ops), Modifier.padding(top = 16.dp))
    if (unavailable) Feedback(stringResource(if (issue == "timeout") R.string.access_timeout else R.string.access_unknown), retry)
    if (editor.ops.isEmpty()) return
    Card {
        rules.filter { it.op in editor.ops }.forEachIndexed { i, rule ->
            val op = rule.op
            val row = editor.ops.getValue(op)
            val allowed = editor.opPending[op] ?: row.optBoolean("allowed")
            val clipboard = if (op == CLIPBOARD_READ_OP) {
                (row.opt("allowed") as? Boolean)?.let { ClipboardStatus.readback(row.optString("mode"), it) }
                    ?: ClipboardStatus.UNCONFIRMED
            } else null
            val restriction = when (row.optString("lock")) {
                "uid" -> R.string.appop_lock_uid
                "external" -> R.string.appop_lock_external
                else -> null
            }
            val editable = issue != "protected" && row.optString("lock").isEmpty()
            val active = editable && issue.isEmpty() && op !in editor.opPending
            if (i > 0) InsetDivider()
            val failed = op in editor.opFailed
            ListRow(
                if (rule.label != 0) stringResource(rule.label) else op,
                subtitle = stringResource(when {
                    restriction != null -> restriction
                    failed -> if (allowed) R.string.access_deny_failed else R.string.access_allow_failed
                    op in editor.opPending -> R.string.access_applying
                    clipboard != null -> clipboardStatusLabel(clipboard)
                    !allowed -> R.string.appop_mode_denied
                    row.optString("mode") == "allow" -> R.string.appop_mode_allow
                    row.optString("mode") == "foreground" -> R.string.appop_mode_foreground
                    else -> R.string.appop_mode_default
                }),
                subtitleColor = if (restriction != null || failed) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                leading = { IconTile(groupIcon(rule.icon)) },
                onClick = if (active && clipboard == null) ({ onChange(op, !allowed) }) else null
            ) {
                if (clipboard != null) {
                    if (editable) androidx.compose.material3.TextButton(enabled = active, onClick = { onChange(op, !allowed) }) {
                        Text(stringResource(if (allowed) R.string.action_turn_off else R.string.action_restore))
                    }
                } else if (editable) JiumiSwitch(allowed, enabled = issue.isEmpty()) { if (active) onChange(op, it) }
                else TrailingValue(stringResource(if (allowed) R.string.access_fixed_allowed else R.string.access_fixed_denied))
            }
        }
    }
    if (editor.opDenied) {
        GroupFooter(stringResource(R.string.access_permission_denied_hint), warning = true)
    }
    GroupFooter(stringResource(R.string.access_ops_note))
}

internal fun clipboardStatusLabel(status: ClipboardStatus): Int = when (status) {
    ClipboardStatus.UNCONFIRMED -> R.string.appop_clipboard_unconfirmed
    ClipboardStatus.SYSTEM_DEFAULT -> R.string.appop_clipboard_default
    ClipboardStatus.CONDITIONAL -> R.string.appop_clipboard_conditional
    ClipboardStatus.APP_OP_ALLOWED -> R.string.appop_clipboard_allowed
    ClipboardStatus.RESTRICTED -> R.string.appop_mode_denied
}
