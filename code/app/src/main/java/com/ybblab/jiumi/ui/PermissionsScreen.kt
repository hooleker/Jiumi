// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.AccessSnapshot
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.data.Capabilities
import com.ybblab.jiumi.data.CapabilityDef
import com.ybblab.jiumi.data.CapabilityHolder
import com.ybblab.jiumi.data.ClipboardStatus
import com.ybblab.jiumi.data.CLIPBOARD_READ_OP
import com.ybblab.jiumi.data.CapabilityKind
import com.ybblab.jiumi.data.CapabilitySection
import com.ybblab.jiumi.ui.icons.JiumiIcons
import com.ybblab.jiumi.ui.theme.StatusWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The kept snapshot, read again whenever a page using it opens or the monitor starts or stops. */
@Composable
private fun rememberAccess(controller: MonitorController, status: Pair<Boolean, Boolean>): AccessSnapshot? {
    val snapshot by controller.accessSnapshot.collectAsStateWithLifecycle()
    LaunchedEffect(status) { controller.refreshAccess(force = false) }
    return snapshot
}

/**
 * The Permissions tab: access looked at across apps rather than app by app, with the apps changed
 * from here and the network restriction list on top. Counts are what Android reports, nothing more.
 */
@Composable
internal fun PermissionsScreen(
    controller: MonitorController,
    onOpenCapability: (String) -> Unit,
    onOpenChanged: () -> Unit,
    onOpenNetworkManagement: () -> Unit
) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.canScrollBackward } }
    val status = accessStatus(controller)
    val network by controller.networkManagement.state.collectAsStateWithLifecycle()
    val snapshot = rememberAccess(controller, status)
    // Counted once per snapshot, not on every frame.
    val counts by produceState<Map<String, Int?>?>(null, snapshot) {
        val current = snapshot ?: return@produceState
        value = withContext(Dispatchers.Default) {
            Capabilities.all.associate { it.id to current.holders(it)?.count { h -> h.holding } }
        }
    }
    HidingTopBar(stringResource(R.string.tab_permissions), scrolled, pinned = true) { top ->
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + PageTopGap, bottom = 32.dp + LocalTabBarInset.current)
        ) {
            item(key = "managed") {
                Card {
                    ListRow(stringResource(R.string.changed_apps_title), leading = { IconTile(JiumiIcons.Undo) }, onClick = onOpenChanged) {
                        snapshot?.let { TrailingValue(it.changes.apps.size.toString()) }
                        Chevron()
                    }
                    InsetDivider()
                    ListRow(stringResource(R.string.network_management_title), leading = { IconTile(JiumiIcons.Network) },
                        onClick = onOpenNetworkManagement) {
                        TrailingValue(network.apps.size.toString())
                        Chevron()
                    }
                }
                GroupFooter(stringResource(R.string.changed_apps_desc))
            }
            CapabilitySection.entries.forEach { section ->
                item(key = "section-${section.name}") {
                    GroupTitle(stringResource(sectionTitle(section)))
                    CapabilityCard(Capabilities.all.filter { it.section == section },
                        counts?.filterKeys { it != "op:$CLIPBOARD_READ_OP" }, onOpenCapability)
                    sectionFooter(section, status.first)?.let { GroupFooter(stringResource(it)) }
                }
            }
        }
    }
}

private fun sectionTitle(section: CapabilitySection) = when (section) {
    CapabilitySection.COMMON -> R.string.capability_section_common
    CapabilitySection.BACKGROUND -> R.string.capability_section_background
    CapabilitySection.SPECIAL -> R.string.capability_section_special
    CapabilitySection.SYSTEM -> R.string.capability_section_system
}

private fun sectionFooter(section: CapabilitySection, monitorRunning: Boolean) = when {
    section == CapabilitySection.SYSTEM -> R.string.capability_section_system_desc
    section == CapabilitySection.COMMON -> null
    !monitorRunning -> R.string.capability_needs_monitor
    section == CapabilitySection.SPECIAL -> R.string.capability_desc
    else -> null
}

@Composable
private fun CapabilityCard(defs: List<CapabilityDef>, counts: Map<String, Int?>?, onOpen: (String) -> Unit) {
    Card {
        defs.forEachIndexed { index, def ->
            if (index > 0) InsetDivider()
            ListRow(capabilityLabel(def), subtitle = capabilityDescription(def), leading = { IconTile(capabilityIcon(def)) },
                onClick = { onOpen(def.id) }) {
                val count = counts?.get(def.id)
                TrailingValue(when {
                    counts == null -> "…"
                    count == null -> "—"
                    else -> count.toString()
                })
                Chevron()
            }
        }
    }
}

/** A short name for each permission (perm_<name>), with system labels loaded off the main thread. */
@Composable
private fun rememberPermissionLabels(names: List<String>): Map<String, String> {
    val context = LocalContext.current
    val initial = remember(names) {
        names.associateWith { name ->
            @Suppress("DiscouragedApi")
            val id = context.resources.getIdentifier("perm_" + name.substringAfterLast('.').lowercase(), "string", context.packageName)
            if (id != 0) context.getString(id) else name.substringAfterLast('.')
        }
    }
    val resolved by produceState(initial, names) {
        value = initial
        val pm = context.packageManager
        val loaded = withContext(Dispatchers.IO) {
            names.associateWith { name ->
                @Suppress("DiscouragedApi")
                val id = context.resources.getIdentifier("perm_" + name.substringAfterLast('.').lowercase(), "string", context.packageName)
                if (id != 0) context.getString(id)
                else runCatching { pm.getPermissionInfo(name, 0).loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() && it != name }
                    ?: name.substringAfterLast('.')
            }
        }
        value = loaded
    }
    return resolved
}

/**
 * The apps that ask for one capability: those it can be changed for here first, with a switch, then
 * those only Android changes, then those that ask without being granted it (folded). The order is
 * fixed when the page opens, so turning one off moves nothing; a change updates its own row only.
 * Single permissions of a group are changed on the app's own permissions page.
 */
@Composable
internal fun CapabilityScreen(controller: MonitorController, labels: AppLabels, id: String, onBack: () -> Unit,
                              onOpenApp: (AppKey) -> Unit) {
    val def = Capabilities.of(id)
    if (def == null) {
        LaunchedEffect(id) { onBack() }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status = accessStatus(controller)
    val snapshot = rememberAccess(controller, status)
    // Apps being changed, with the state asked for; their rows show it until the system answers.
    var pending by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var failed by remember { mutableStateOf(setOf<String>()) }
    var denied by remember { mutableStateOf(false) }

    val requested = remember(snapshot?.packages, def) { def.group?.let { g -> snapshot?.requested(g) }.orEmpty() }
    val permissionLabels = rememberPermissionLabels(requested)
    val holders = remember(snapshot, def) { snapshot?.holders(def) }
    // Where each app goes, decided the first time it is seen on this page and kept, so a switch moves nothing.
    val keys = remember(holders) { holders?.map { it.key } }
    val order by produceState<Map<AppKey, Pair<HolderPlace, Int>>>(emptyMap(), id, keys) {
        val new = holders.orEmpty().filterNot { it.key in value }
        if (new.isEmpty()) return@produceState
        val next = withContext(Dispatchers.IO) {
            val collator = java.text.Collator.getInstance()
            new.map { it to labels.label(it.key) }.sortedWith(compareBy(collator) { it.second }).map { it.first }
        }
        value = value + next.mapIndexed { i, h -> h.key to (holderPlace(def, h) to (value.size + i)) }
    }
    val groups = remember(holders, order) {
        holders?.filter { it.key in order }?.sortedBy { order.getValue(it.key).second }
            ?.groupBy { order.getValue(it.key).first }
    }

    // A switch asks first, saying what it turns off or gives back.
    var asking by remember { mutableStateOf<Pair<CapabilityHolder, Boolean>?>(null) }

    fun change(h: CapabilityHolder, on: Boolean) {
        val pkg = h.key.pkg ?: return
        failed = failed - pkg
        pending = pending + (pkg to on)
        scope.launch {
            val result = controller.changeCapability(def, h, on)
            failed = if (result.ok) failed - pkg else failed + pkg
            if (result.ok) denied = false else if (result.denied) denied = true
            pending = pending - pkg
        }
    }

    asking?.let { (h, on) ->
        val names = (if (on) h.ownedNames else h.changeable).map { permissionLabels[it] ?: it }
        ConfirmDialog(
            title = stringResource(if (on) R.string.confirm_capability_on else R.string.confirm_capability_off,
                labels.label(h.key), capabilityLabel(def)),
            text = {
                Text(when {
                    names.isNotEmpty() && on -> stringResource(R.string.confirm_capability_on_names, names.joinToString("、"))
                    names.isNotEmpty() -> stringResource(R.string.confirm_capability_off_names, names.joinToString("、"))
                    on -> stringResource(R.string.confirm_capability_on_body)
                    else -> stringResource(R.string.confirm_capability_off_body)
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            confirmLabel = stringResource(if (on) R.string.action_restore else R.string.action_turn_off),
            onConfirm = { asking = null; change(h, on) },
            onDismiss = { asking = null }
        )
    }

    val networkUnsupported = def.kind == CapabilityKind.NETWORK && snapshot?.reported?.networkSupported == false
    SubScreen(capabilityLabel(def), onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            item(key = "about") {
                CapabilityAbout(def, requested.map { permissionLabels[it] ?: it }, holders?.takeUnless { def.op == CLIPBOARD_READ_OP }?.let { all ->
                    val on = all.count { it.holding }
                    on to all.size - on
                })
                if (networkUnsupported) {
                    GroupFooter(stringResource(R.string.access_lock_unsupported), warning = true)
                    Spacer(Modifier.height(16.dp))
                }
                if (denied) {
                    GroupFooter(stringResource(R.string.access_permission_denied_hint), warning = true)
                    Spacer(Modifier.height(16.dp))
                }
            }
            when {
                snapshot == null || !holders.isNullOrEmpty() && order.isEmpty() -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                groups == null -> item(key = "unreadable") { EmptyCard(stringResource(R.string.capability_needs_monitor)) }
                groups.isEmpty() -> item(key = "none") { EmptyCard(stringResource(R.string.capability_none)) }
                else -> HolderPlace.entries.forEach { place ->
                    val list = groups[place] ?: return@forEach
                    item(key = "title-$place") {
                        GroupTitle(stringResource(place.title)) { TrailingValue(formatCount(list.size.toLong())) }
                    }
                    itemsIndexed(list, key = { _, h -> "app:${h.key.pkg}" }) { index, h ->
                        CardSlice(index == 0, index == list.lastIndex) {
                            if (index > 0) InsetDivider()
                            CapabilityRow(h, labels, permissionLabels, showNames = def.kind == CapabilityKind.PERMISSIONS,
                                asked = pending[h.key.pkg], failed = h.key.pkg in failed,
                                switch = holderPlace(def, h) == HolderPlace.MANAGED, canChange = status.first,
                                onOpenApp = onOpenApp) { on -> asking = h to on }
                        }
                    }
                    item(key = "footer-$place") {
                        place.footer?.let { GroupFooter(stringResource(it)) }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            item(key = "footer") {
                if (def.editable && !networkUnsupported && !status.first) {
                    GroupFooter(stringResource(R.string.capability_change_needs_monitor), warning = true)
                }
                if (def.kind == CapabilityKind.ACCESSIBILITY || def.kind == CapabilityKind.LISTENER) {
                    Spacer(Modifier.height(12.dp))
                    Card {
                        ListRow(stringResource(R.string.capability_open_settings), leading = { IconTile(JiumiIcons.Settings) }, onClick = {
                            runCatching {
                                context.startActivity(Intent(if (def.kind == CapabilityKind.ACCESSIBILITY) Settings.ACTION_ACCESSIBILITY_SETTINGS
                                    else Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }
                        }) { Chevron() }
                    }
                }
            }
        }
    }
}

/** Where an app is listed on a capability's page: what can be changed here first, then what only Android changes. */
private enum class HolderPlace(val title: Int, val footer: Int?) {
    MANAGED(R.string.capability_place_managed, null),
    FIXED(R.string.capability_place_fixed, R.string.capability_place_fixed_desc),
    UNGRANTED(R.string.capability_place_ungranted, null)
}

private fun holderPlace(def: CapabilityDef, h: CapabilityHolder) = when {
    h.clipboardStatus != null && (h.clipboardStatus != ClipboardStatus.RESTRICTED || h.owned) -> HolderPlace.MANAGED
    h.clipboardStatus == ClipboardStatus.RESTRICTED -> HolderPlace.FIXED
    def.editable && !h.fixed && (h.holding || h.owned) -> HolderPlace.MANAGED
    h.holding -> HolderPlace.FIXED
    else -> HolderPlace.UNGRANTED
}

/** How many apps have it on and off, then what it lets an app do and what it covers. */
@Composable
private fun CapabilityAbout(def: CapabilityDef, covers: List<String>, counts: Pair<Int, Int>?) {
    Card {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
            counts?.let { (on, off) ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                    SummaryCount(stringResource(R.string.capability_on), on, Modifier.weight(1f))
                    VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SummaryCount(stringResource(R.string.capability_off), off, Modifier.weight(1f).padding(start = 16.dp))
                }
                HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            Text(capabilityDescription(def), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (covers.size > 1) Text(stringResource(R.string.capability_covers, covers.joinToString("、")),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
    Spacer(Modifier.height(20.dp))
}

@Composable
private fun SummaryCount(title: String, count: Int, modifier: Modifier) {
    Column(modifier) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CapabilityRow(h: CapabilityHolder, labels: AppLabels, permissionLabels: Map<String, String>, showNames: Boolean,
                          asked: Boolean?, failed: Boolean, switch: Boolean, canChange: Boolean, onOpenApp: (AppKey) -> Unit,
                          onChange: (Boolean) -> Unit) {
    val pkg = h.key.pkg.orEmpty()
    val state = when {
        failed -> stringResource(R.string.capability_change_failed)
        !h.holding && h.owned -> stringResource(R.string.capability_turned_off_here)
        h.clipboardStatus != null -> stringResource(clipboardStatusLabel(h.clipboardStatus))
        showNames && h.granted.isNotEmpty() -> h.granted.joinToString("、") { permissionLabels[it] ?: it.substringAfterLast('.') }
        else -> null
    }
    val subtitle = state
    ListRow(labels.label(h.key), subtitle = subtitle,
        subtitleColor = if (failed) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
        leading = { AppIcon(labels, pkg, 36) },
        onClick = { if (h.key.uid >= 0) onOpenApp(h.key) }) {
        when {
            switch && h.clipboardStatus != null -> androidx.compose.material3.TextButton(
                enabled = canChange && asked == null, onClick = { onChange(h.owned) }
            ) { Text(stringResource(if (h.owned) R.string.action_restore else R.string.action_turn_off)) }
            switch -> JiumiSwitch(asked ?: h.switchOn, enabled = canChange) { if (asked == null) onChange(it) }
            else -> Chevron()
        }
    }
}

/**
 * The apps changed from here, each with every change still in effect, one kind per line, and a
 * button that puts them all back. What could not be put back is said on the app's row.
 */
@Composable
internal fun ChangedAppsScreen(controller: MonitorController, labels: AppLabels, onBack: () -> Unit, onOpenApp: (AppKey) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appsVersion by controller.appsVersion.collectAsStateWithLifecycle()
    val running = accessStatus(controller).first
    val snapshot by controller.accessSnapshot.collectAsStateWithLifecycle()
    val changes by produceState(snapshot?.changes, appsVersion, running) { value = controller.changedApps() }
    val groups by produceState(snapshot?.groups.orEmpty(), snapshot?.groups) {
        value = snapshot?.groups ?: withContext(Dispatchers.IO) { Capabilities.groupsOf(context) }
    }
    val appKeys = remember(changes?.apps) { changes?.apps?.map { it.key }.orEmpty() }
    val appNames by produceState(emptyMap<AppKey, String>(), appKeys, labels) {
        value = withContext(Dispatchers.IO) { appKeys.associateWith(labels::label) }
    }
    var working by remember { mutableStateOf(setOf<String>()) }
    var failed by remember { mutableStateOf(mapOf<String, Int>()) }
    var asking by remember { mutableStateOf<MonitorController.ChangedApp?>(null) }

    fun undo(change: MonitorController.ChangedApp) {
        val pkg = change.key.pkg ?: return
        working = working + pkg
        scope.launch {
            val left = try { controller.restoreAll(change).size } finally { working = working - pkg }
            failed = if (left > 0) failed + (pkg to left) else failed - pkg
        }
    }

    asking?.let { change ->
        val lines = changeLines(change, groups)
        val appTitle = appNames[change.key] ?: change.key.pkg.orEmpty()
        ConfirmDialog(
            title = stringResource(R.string.confirm_undo_title, appTitle),
            text = {
                Column {
                    Text(stringResource(R.string.confirm_undo_body), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    lines.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp)) }
                }
            },
            confirmLabel = stringResource(R.string.undo_changes_confirm),
            onConfirm = { asking = null; undo(change) },
            onDismiss = { asking = null }
        )
    }

    SubScreen(stringResource(R.string.changed_apps_title), onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            val current = changes
            when {
                current == null -> item {
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                current.apps.isEmpty() -> item { EmptyCard(stringResource(R.string.changed_apps_none)) }
                else -> itemsIndexed(current.apps, key = { _, c -> c.key.pkg ?: "uid:${c.key.uid}" }) { index, change ->
                    val pkg = change.key.pkg.orEmpty()
                    val lines = changeLines(change, groups)
                    CardSlice(index == 0, index == current.apps.lastIndex) {
                        if (index > 0) InsetDivider()
                        ListRow(appNames[change.key] ?: pkg, leading = { AppIcon(labels, pkg, 40) }, onClick = { onOpenApp(change.key) },
                            extra = {
                                lines.forEach { line ->
                                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp))
                                }
                                failed[pkg]?.let {
                                    Text(stringResource(R.string.undo_changes_partial, it), style = MaterialTheme.typography.bodySmall,
                                        color = StatusWarning, modifier = Modifier.padding(top = 2.dp))
                                }
                            }) {
                            if (pkg in working) Box(Modifier.size(width = 52.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else ActionText(stringResource(R.string.undo_changes_confirm), enabled = working.isEmpty()) {
                                asking = change
                            }
                        }
                    }
                }
            }
            if (current != null && !current.complete) item {
                GroupFooter(stringResource(R.string.changed_apps_incomplete), warning = true)
            }
        }
    }
}

/**
 * Every change still in effect, one kind per line: "Location: Precise location, Background location",
 * "Display over other apps", "Internet off".
 */
@Composable
private fun changeLines(change: MonitorController.ChangedApp, groups: Map<String, String>): List<String> {
    val names = rememberPermissionLabels(change.permissions)
    val byGroup = change.permissions.groupBy { groups[it] }
    val permissionLines = (Capabilities.permissionGroups + listOf<String?>(null)).mapNotNull { group ->
        val list = byGroup[group] ?: return@mapNotNull null
        val title = group?.let { resourceString("cap_$it") } ?: stringResource(R.string.change_other_permissions)
        val detail = list.map { names[it] ?: it }
        // "Camera", not "Camera: Camera", when the group is that one permission.
        if (detail == listOf(title)) title else stringResource(R.string.change_line, title, detail.joinToString("、"))
    }
    val opLines = change.ops.map { op -> Capabilities.all.firstOrNull { it.op == op }?.let { capabilityLabel(it) } ?: op }
    return permissionLines + listOfNotNull(
        opLines.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.change_line, stringResource(R.string.change_special), it.joinToString("、")) },
        stringResource(R.string.change_bucket).takeIf { change.bucket },
        stringResource(R.string.change_battery).takeIf { change.battery },
        stringResource(R.string.change_network).takeIf { change.network },
        stringResource(R.string.change_frozen).takeIf { change.frozen }
    )
}

@Composable
internal fun capabilityLabel(def: CapabilityDef): String = resourceString("cap_${def.key}") ?: def.key

@Composable
internal fun capabilityDescription(def: CapabilityDef): String = resourceString("cap_${def.key}_desc").orEmpty()

@Composable
private fun resourceString(name: String): String? {
    val context = LocalContext.current
    @Suppress("DiscouragedApi")
    val id = context.resources.getIdentifier(name, "string", context.packageName)
    return if (id != 0) stringResource(id) else null
}

private fun capabilityIcon(def: CapabilityDef): ImageVector = when (def.key) {
    "location" -> JiumiIcons.MapPin
    "camera" -> JiumiIcons.Camera
    "microphone" -> JiumiIcons.Microphone
    "contacts" -> JiumiIcons.Person
    "media" -> JiumiIcons.Image
    "phone" -> JiumiIcons.Phone
    "messages" -> JiumiIcons.MessageCheck
    "calendar" -> JiumiIcons.Calendar
    "nearby" -> JiumiIcons.Wifi
    "notifications" -> JiumiIcons.Notifications
    "health" -> JiumiIcons.Activity
    "clipboard" -> JiumiIcons.Clipboard
    "network" -> JiumiIcons.Network
    "background" -> JiumiIcons.Cpu
    "battery" -> JiumiIcons.Bolt
    "exact_alarm" -> JiumiIcons.History
    "boot" -> JiumiIcons.Play
    "overlay" -> JiumiIcons.Layers
    "install_apps" -> JiumiIcons.Download
    "all_files" -> JiumiIcons.Storage
    "usage_stats" -> JiumiIcons.Eye
    "write_settings" -> JiumiIcons.Sliders
    "full_screen" -> JiumiIcons.Smartphone
    "accessibility" -> JiumiIcons.Person
    "listeners" -> JiumiIcons.Notifications
    else -> JiumiIcons.Lock
}
