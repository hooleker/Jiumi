// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.ui.icons.JiumiIcons
import com.ybblab.jiumi.ui.theme.Ink
import com.ybblab.jiumi.ui.theme.StatusWarning
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * How one app may run in the background, through Android's own controls: whether it runs now (with
 * force-stop), its standby bucket, and its battery-optimization exemption. Every value is read back
 * from the system; a change made here is recorded so it can be put back as it was.
 */
@Composable
internal fun AppBackgroundScreen(controller: MonitorController, labels: AppLabels, key: AppKey, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val monitor by controller.state.collectAsStateWithLifecycle()
    var state by remember(key) { mutableStateOf<JSONObject?>(null) }
    var pending by remember(key) { mutableStateOf(true) }
    var lastReadable by remember(key) { mutableStateOf<JSONObject?>(null) }
    var operation by remember(key) { mutableStateOf<String?>(null) }
    var outcome by remember(key) { mutableStateOf<BackgroundOutcome?>(null) }
    var askStop by remember(key) { mutableStateOf(false) }
    // Each change asks first.
    var asking by remember(key) { mutableStateOf<String?>(null) }
    fun run(action: String) {
        if (pending) return
        pending = true
        operation = action
        outcome = null
        scope.launch {
            val result = controller.background(key, action)
            state = result
            if (result.isReadable()) lastReadable = result
            outcome = backgroundOutcome(action, result)
            pending = false
        }
    }
    // Reads again, after a read that failed or gave no answer in time.
    fun reload() {
        if (pending) return
        pending = true
        operation = null
        outcome = null
        scope.launch {
            val result = controller.background(key)
            state = result
            if (result.isReadable()) lastReadable = result
            pending = false
        }
    }
    var resumeRead by remember(key) { mutableStateOf(0L) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeRead++ }
    LaunchedEffect(key, monitor.running, resumeRead) {
        if (pending && operation != null) return@LaunchedEffect
        pending = true
        val result = controller.background(key)
        state = result
        if (result.isReadable()) lastReadable = result
        pending = false
    }
    val lock = state?.optString("lock").orEmpty()
    // If an operation loses its reply, keep its row visible for feedback but don't edit stale state.
    val current = state.takeIf { it.isReadable() } ?: lastReadable.takeIf { operation != null }
    val editable = state.isReadable() && lock.isEmpty()
    val running = current?.takeIf { it.has("running") && !it.isNull("running") }?.optBoolean("running")
    val bucket = current?.takeIf { it.has("bucket") && !it.isNull("bucket") }?.optInt("bucket")
    val bucketOwned = current?.optBoolean("bucketOwned") == true
    val battery = current?.optString("battery").orEmpty()
    val batteryOwned = current?.optBoolean("batteryOwned") == true

    SubScreen(stringResource(R.string.background_title), onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)) {
            Text(labels.label(key), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Ink.primary)
            key.pkg?.let { CopyablePackageText(it, color = Ink.secondary) }
            Spacer(Modifier.height(16.dp))
            if (current != null) {
                Card {
                    ListRow(stringResource(R.string.background_running),
                        leading = { IconTile(JiumiIcons.Activity) }) {
                        TrailingValue(stringResource(when (running) {
                            true -> R.string.background_running_yes
                            false -> R.string.background_running_no
                            null -> R.string.background_unreadable
                        }))
                    }
                    if (editable && running != false) {
                        InsetDivider()
                        ListRow(stringResource(R.string.action_force_stop), leading = { IconTile(JiumiIcons.Ban) },
                            onClick = if (!pending) ({ askStop = true }) else null)
                    }
                }
                if (operation == "forceStop") BackgroundFeedback(operation, outcome, pending, ::reload)
                GroupFooter(stringResource(R.string.background_force_stop_desc))

                Spacer(Modifier.height(16.dp))
                val restricted = bucket == RESTRICTED_BUCKET
                // A restriction set elsewhere is shown, not lifted: only what was set here is put back.
                val bucketEditable = editable && current.optBoolean("restrictSupported") && bucket != null &&
                    bucket >= ACTIVE_BUCKET && (!restricted || bucketOwned)
                Card {
                    ListRow(stringResource(R.string.background_restrict),
                        subtitle = stringResource(R.string.background_bucket_now, bucketName(bucket)),
                        leading = { IconTile(JiumiIcons.Snowflake) },
                        onClick = if (bucketEditable && !pending) ({ asking = if (restricted) "bucketRestore" else "bucketRestrict" }) else null) {
                        if (bucketEditable) JiumiSwitch(restricted, enabled = !pending) {
                            asking = if (it) "bucketRestrict" else "bucketRestore"
                        } else TrailingValue(stringResource(R.string.access_read_only))
                    }
                }
                if (operation == "bucketRestrict" || operation == "bucketRestore") {
                    BackgroundFeedback(operation, outcome, pending, ::reload)
                }
                GroupFooter(stringResource(R.string.background_restrict_desc))

                Spacer(Modifier.height(16.dp))
                val exempt = battery == "user" || battery == "system"
                val batteryEditable = editable && (battery == "user" || (battery == "none" && batteryOwned))
                Card {
                    ListRow(stringResource(R.string.background_battery_exempt),
                        subtitle = stringResource(when (battery) {
                            "system" -> R.string.background_battery_system
                            "user" -> R.string.background_battery_user
                            "none" -> R.string.background_battery_none
                            else -> R.string.background_unreadable
                        }),
                        leading = { IconTile(JiumiIcons.Bolt) },
                        onClick = if (batteryEditable && !pending) ({ asking = if (exempt) "batteryRemove" else "batteryRestore" }) else null) {
                        if (batteryEditable) JiumiSwitch(exempt, enabled = !pending) {
                            asking = if (it) "batteryRestore" else "batteryRemove"
                        } else TrailingValue(stringResource(R.string.access_read_only))
                    }
                }
                if (operation == "batteryRemove" || operation == "batteryRestore") {
                    BackgroundFeedback(operation, outcome, pending, ::reload)
                }
                GroupFooter(stringResource(R.string.background_battery_desc))
                if (editable) BackgroundOps(controller, key)
            }
            when {
                pending && operation == null -> GroupFooter(stringResource(R.string.access_reading))
                operation != null -> Unit // Action feedback is next to its own control.
                state == null -> Feedback(stringResource(R.string.access_unknown), ::reload)
                lock == "timeout" -> Feedback(stringResource(R.string.access_timeout), ::reload)
                lock == "monitor" -> GroupFooter(stringResource(R.string.background_needs_monitor))
                lock.isNotEmpty() -> GroupFooter(stringResource(when (lock) {
                    "shared" -> R.string.access_lock_shared
                    "protected" -> R.string.access_lock_protected
                    else -> R.string.access_unknown
                }))
            }
        }
    }
    asking?.let { action ->
        ConfirmDialog(
            title = stringResource(when (action) {
                "bucketRestrict" -> R.string.confirm_bucket_restrict
                "bucketRestore" -> R.string.confirm_bucket_restore
                "batteryRemove" -> R.string.confirm_battery_remove
                else -> R.string.confirm_battery_restore
            }),
            text = {
                Text(stringResource(R.string.confirm_background_body, labels.label(key)), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            confirmLabel = stringResource(if (action.endsWith("Restore")) R.string.action_restore else R.string.action_confirm_change),
            onConfirm = { asking = null; run(action) },
            onDismiss = { asking = null }
        )
    }
    if (askStop) ConfirmDialog(
        title = stringResource(R.string.confirm_force_stop_title, labels.label(key)),
        text = {
            Text(stringResource(R.string.confirm_force_stop_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        confirmLabel = stringResource(R.string.action_force_stop),
        onConfirm = { askStop = false; run("forceStop") },
        onDismiss = { askStop = false },
        confirmColor = StatusWarning
    )
}

/** A management reply is usable only when it contains state, not a monitor/timeout placeholder. */
private fun JSONObject?.isReadable(): Boolean =
    this != null && optString("lock").let { it != "monitor" && it != "timeout" }

internal enum class BackgroundOutcome { APPLIED, FAILED, UNKNOWN }

internal fun backgroundOutcome(action: String, result: JSONObject?): BackgroundOutcome {
    if (result?.optBoolean("failed") == true) return BackgroundOutcome.FAILED
    if (result == null || result.optString("lock").isNotEmpty() || !result.has("failed")) {
        return BackgroundOutcome.UNKNOWN
    }
    if (action == "bucketRestrict" || action == "bucketRestore") {
        val bucket = result.optInt("bucket", -1)
        if (bucket < 0) return BackgroundOutcome.UNKNOWN
        val matches = if (action == "bucketRestrict") bucket == RESTRICTED_BUCKET
            else bucket in ACTIVE_BUCKET until RESTRICTED_BUCKET
        return if (matches) BackgroundOutcome.APPLIED else BackgroundOutcome.FAILED
    }
    return BackgroundOutcome.APPLIED
}

@Composable
private fun BackgroundFeedback(action: String?, outcome: BackgroundOutcome?, pending: Boolean, reload: () -> Unit) {
    val message = when {
        pending -> R.string.access_applying
        outcome == BackgroundOutcome.FAILED -> R.string.background_failed
        outcome == BackgroundOutcome.UNKNOWN -> R.string.background_unverified
        outcome != BackgroundOutcome.APPLIED -> return
        action == "bucketRestrict" -> R.string.background_restrict_applied
        action == "bucketRestore" -> R.string.background_restrict_removed
        else -> return // Other successful changes are already shown by their row's state.
    }
    if (!pending && outcome == BackgroundOutcome.UNKNOWN) Feedback(stringResource(message), reload)
    else GroupFooter(stringResource(message), warning = outcome == BackgroundOutcome.FAILED)
}

@Composable
private fun bucketName(bucket: Int?): String = stringResource(when {
    bucket == null -> R.string.background_unreadable
    bucket < ACTIVE_BUCKET -> R.string.bucket_exempted
    bucket <= 10 -> R.string.bucket_active
    bucket <= 20 -> R.string.bucket_working_set
    bucket <= 30 -> R.string.bucket_frequent
    bucket <= 40 -> R.string.bucket_rare
    bucket == RESTRICTED_BUCKET -> R.string.bucket_restricted
    else -> R.string.bucket_never
})

private const val ACTIVE_BUCKET = 10
private const val RESTRICTED_BUCKET = 45
