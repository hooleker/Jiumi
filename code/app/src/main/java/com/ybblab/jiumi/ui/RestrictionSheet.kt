// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.probe.Restriction
import com.ybblab.jiumi.data.RestrictionSnapshot
import com.ybblab.jiumi.probe.RestrictionState
import com.ybblab.jiumi.ui.icons.JiumiIcons
import com.ybblab.jiumi.ui.theme.AppShapes
import com.ybblab.jiumi.ui.theme.Ink
import com.ybblab.jiumi.ui.theme.StatusWarning
import kotlinx.coroutines.launch

internal enum class RestrictionMode { REVIEW, RESTORE }
internal enum class RestrictionGroup { PERMISSIONS, NETWORK, BACKGROUND }

@Composable
internal fun RestrictionSummary(snapshot: RestrictionSnapshot?, group: RestrictionGroup) {
    fun restricted(item: Restriction) = snapshot?.items?.get(item) == RestrictionState.RESTRICTED
    val label = when (group) {
        RestrictionGroup.PERMISSIONS -> when {
            restricted(Restriction.NOTIFICATION) && restricted(Restriction.OVERLAY) -> R.string.restriction_both_off
            restricted(Restriction.NOTIFICATION) -> R.string.restriction_notification_off
            restricted(Restriction.OVERLAY) -> R.string.restriction_overlay_off
            else -> null
        }?.let { stringResource(it) }
        RestrictionGroup.NETWORK -> if (restricted(Restriction.NETWORK)) stringResource(R.string.restriction_network_off) else null
        RestrictionGroup.BACKGROUND -> {
            val count = listOf(Restriction.BACKGROUND, Restriction.WAKE, Restriction.STANDBY).count(::restricted)
            if (count > 0) stringResource(R.string.restriction_count, count) else null
        }
    }
    if (label != null) TrailingValue(label)
    Chevron()
}

private val Restriction.label get() = when (this) {
    Restriction.NETWORK -> R.string.restriction_network
    Restriction.BACKGROUND -> R.string.restriction_background
    Restriction.WAKE -> R.string.restriction_wake
    Restriction.NOTIFICATION -> R.string.restriction_notification
    Restriction.OVERLAY -> R.string.restriction_overlay
    Restriction.STANDBY -> R.string.restriction_standby
}

private val Restriction.impact get() = when (this) {
    Restriction.NETWORK -> R.string.restriction_network_impact
    Restriction.BACKGROUND -> R.string.restriction_background_impact
    Restriction.WAKE -> R.string.restriction_wake_impact
    Restriction.NOTIFICATION -> R.string.restriction_notification_impact
    Restriction.OVERLAY -> R.string.restriction_overlay_impact
    Restriction.STANDBY -> R.string.restriction_standby_impact
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RestrictionSheet(
    mode: RestrictionMode, name: String, key: AppKey, controller: MonitorController,
    snapshot: RestrictionSnapshot?, running: Boolean,
    onUpdate: (RestrictionSnapshot) -> Unit, onDismiss: () -> Unit
) {
    val restore = mode == RestrictionMode.RESTORE
    val scope = rememberCoroutineScope()
    var choices by rememberSaveable(key, mode) { mutableStateOf(emptyList<String>()) }
    var failures by rememberSaveable(key, mode) { mutableStateOf(emptyList<String>()) }
    var finished by rememberSaveable(key, mode) { mutableStateOf(false) }
    var busy by remember(key, mode) { mutableStateOf(false) }
    val writing by rememberUpdatedState(busy)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !writing })
    val rows = if (restore) snapshot?.restorable.orEmpty().toList() else Restriction.entries.sortedBy {
        if (snapshot?.items?.get(it) == RestrictionState.AVAILABLE) 0 else 1
    }
    // Never carry a selection into a request after a fresh read has made it ineligible.
    val selected = rows.filterTo(mutableSetOf()) {
        restore || it.name in choices && snapshot?.items?.get(it) == RestrictionState.AVAILABLE
    }
    val canChange = running && snapshot != null && !finished &&
        (restore && rows.isNotEmpty() || !restore && rows.any { snapshot.items[it] == RestrictionState.AVAILABLE })
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (restore) R.string.restriction_restore else R.string.restriction_title),
                    style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss, enabled = !busy) {
                    Icon(JiumiIcons.Close, stringResource(R.string.action_close), modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                val message = when {
                    finished && failures.isNotEmpty() -> R.string.restriction_failed
                    finished && restore -> R.string.restriction_restored
                    finished -> R.string.restriction_changed
                    !running -> R.string.background_needs_monitor
                    snapshot == null -> R.string.restriction_loading
                    restore && rows.isEmpty() -> R.string.restriction_none
                    restore -> R.string.restriction_restore_info
                    else -> R.string.restriction_info
                }
                Text(stringResource(message), style = MaterialTheme.typography.bodySmall,
                    color = if (failures.isEmpty()) Ink.secondary else StatusWarning,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                if (finished && failures.isNotEmpty()) {
                    Restriction.entries.filter { it.name in failures }.forEach {
                        Text(stringResource(it.label), style = MaterialTheme.typography.bodyMedium,
                            color = StatusWarning, modifier = Modifier.padding(vertical = 4.dp))
                    }
                } else if (!finished && running && snapshot != null) {
                    rows.forEach { item ->
                        RestrictionRow(item, snapshot.items[item] ?: RestrictionState.UNKNOWN, restore,
                            checked = item in selected, busy = busy) { checked ->
                            choices = if (checked) choices + item.name else choices - item.name
                        }
                    }
                    if (!restore && snapshot.restorable.isNotEmpty() && canChange) {
                        Text(stringResource(R.string.restriction_latest), style = MaterialTheme.typography.bodySmall,
                            color = Ink.secondary, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            val label = when {
                busy -> stringResource(R.string.manage_working)
                !canChange -> stringResource(R.string.action_done)
                restore -> stringResource(R.string.action_restore)
                selected.isEmpty() -> stringResource(R.string.restriction_choose)
                else -> stringResource(R.string.restriction_apply, selected.size)
            }
            Button(
                enabled = !busy && (!canChange || selected.isNotEmpty()),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp),
                shape = AppShapes.Large,
                onClick = {
                    if (busy) return@Button
                    if (!canChange) {
                        onDismiss()
                        return@Button
                    }
                    busy = true
                    scope.launch {
                        try {
                            val result = controller.changeRestrictions(key, snapshot, selected, restore)
                            onUpdate(result.snapshot)
                            failures = result.failed.map { it.name }
                            finished = true
                        } finally {
                            busy = false
                        }
                    }
                }
            ) { Text(label) }
        }
    }
}

@Composable
private fun RestrictionRow(item: Restriction, state: RestrictionState, restore: Boolean,
                           checked: Boolean, busy: Boolean, onChecked: (Boolean) -> Unit) {
    val editable = !restore && state == RestrictionState.AVAILABLE
    val row = Modifier.fillMaxWidth().heightIn(min = 50.dp)
    Row(
        (if (editable) row.toggleable(checked, enabled = !busy, role = Role.Checkbox, onValueChange = onChecked) else row)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (editable) {
            Checkbox(checked, onCheckedChange = null, enabled = !busy)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(item.label), style = MaterialTheme.typography.bodyMedium)
            if (editable) Text(stringResource(item.impact), style = MaterialTheme.typography.bodySmall,
                color = Ink.secondary, modifier = Modifier.padding(top = 2.dp))
        }
        if (!restore && !editable) {
            Spacer(Modifier.width(8.dp))
            val label = when (state) {
                RestrictionState.LOCKED -> R.string.restriction_locked
                RestrictionState.RESTRICTED -> R.string.restriction_active
                RestrictionState.UNSUPPORTED -> R.string.restriction_unsupported
                else -> R.string.restriction_unknown
            }
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = Ink.secondary)
            if (state == RestrictionState.RESTRICTED) {
                Spacer(Modifier.width(6.dp))
                Icon(JiumiIcons.Check, null, tint = Ink.secondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}
