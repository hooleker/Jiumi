// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ybblab.jiumi.data.RestrictionSnapshot
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.access.AccessMethod
import com.ybblab.jiumi.MonitorController.ManageResult
import com.ybblab.jiumi.MonitorController.ManageStatus
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.launch
import com.ybblab.jiumi.data.Refusal
import com.ybblab.jiumi.data.Management
import com.ybblab.jiumi.data.AppSource
import com.ybblab.jiumi.data.Risk
import com.ybblab.jiumi.data.ManageAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.text.KeyboardOptions
import com.ybblab.jiumi.MonitorController.Range
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.Activity
import com.ybblab.jiumi.data.AppDetail
import com.ybblab.jiumi.data.AttentionRules
import com.ybblab.jiumi.data.SystemCount
import com.ybblab.jiumi.data.TimelineItem
import com.ybblab.jiumi.data.TimelineSource
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.data.LogEntry
import com.ybblab.jiumi.ui.icons.JiumiIcons
import com.ybblab.jiumi.ui.theme.AppIconSize
import com.ybblab.jiumi.ui.theme.StatusWarning
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What an app's page last showed, kept while a record opened from it is on screen. */
internal class AppDetailSnapshot {
    var detail: Pair<List<Any?>, AppDetail>? = null
    var managed: Pair<List<Any?>, MonitorController.Managed?>? = null
    var activity: Pair<List<Any?>, Activity>? = null
    var attention: Pair<List<Any?>, TimelineSource<TimelineItem>>? = null
    val timeline = TimelineSnapshot<TimelineItem>()
}

private enum class AppMonitorView(val label: Int) {
    TIMELINE(R.string.section_timeline),
    NETWORK(R.string.view_network),
    CATEGORIES(R.string.view_categories)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppDetailScreen(
    controller: MonitorController,
    labels: AppLabels,
    key: AppKey,
    snapshot: AppDetailSnapshot,
    onBack: () -> Unit,
    onOpenLog: (LogEntry) -> Unit,
    onOpenAppManagement: () -> Unit,
    onOpenAccess: (AppKey, AccessKind) -> Unit,
    onOpenBackground: (AppKey) -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenExport: () -> Unit = {}
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val appsVersion by controller.appsVersion.collectAsStateWithLifecycle()
    // Back from a record, the page draws what it showed at once and refreshes only what changed since.
    val detailInputs = listOf(key, state.range, state.ledger)
    val detail by produceState(snapshot.detail?.takeIf { it.first[0] == key && it.first[1] == state.range }?.second,
        key, state.range, state.ledger) {
        if (snapshot.detail?.first == detailInputs) return@produceState
        val next = controller.detail(key)
        snapshot.detail = detailInputs to next
        value = next
    }
    var managedLoaded by remember(key) { mutableStateOf(snapshot.managed != null) }
    var manageRevision by remember(key.pkg) { mutableStateOf(0) }
    val managedInputs = listOf(key.pkg, appsVersion, manageRevision, state.allowRemovePreinstalled, state.expertMode)
    val managed by produceState(snapshot.managed?.second, key.pkg, appsVersion, manageRevision,
        state.allowRemovePreinstalled, state.expertMode) {
        if (snapshot.managed?.first != managedInputs) {
            val next = key.pkg?.let { controller.managed(it) }
            snapshot.managed = managedInputs to next
            value = next
        }
        managedLoaded = true
    }
    val name = managed?.backup?.takeIf { managed?.facts == null }?.label
        ?: key.pkg?.takeIf { key.uid < 0 } ?: labels.label(key)
    val routine = detail?.routine ?: false
    var view by rememberSaveable(key) { mutableStateOf(AppMonitorView.TIMELINE) }
    var timelineFilter by rememberSaveable(key) { mutableStateOf(TimelineFilter.ALL) }
    var category by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var allDestinations by rememberSaveable(key) { mutableStateOf(false) }
    val list = rememberLazyListState()
    var categoryScrollIndex by rememberSaveable(key) { mutableIntStateOf(-1) }
    var categoryScrollOffset by rememberSaveable(key) { mutableIntStateOf(0) }
    var restoringScroll by remember { mutableStateOf(list.firstVisibleItemIndex > 0) }
    val ledger = state.ledger
    val categories = remember(detail, ledger, key) {
        detail?.let { it.monitorCategories(key, ledger?.systemSlots.orEmpty(), it.from, it.to) }.orEmpty()
    }
    val selectedCategory = categories.firstOrNull { it.id == category }
    val app = remember(ledger, key) { ledger?.apps?.firstOrNull { it.key == key } }
    val attention = remember(ledger, key) { ledger?.attention?.firstOrNull { key in it.apps }?.id }
    var attentionFilter by rememberSaveable(key, state.shownRange) { mutableStateOf<String?>(null) }
    val attentionFocus = attentionFilter
    val totals = remember(categories) {
        val counts = categories.filterNot { SystemCount.isVendor(it.id) }
        counts.takeIf { it.isNotEmpty() }?.let {
            AppBehaviorTotals(it.sumOf(AppCategory::total), it.any(AppCategory::hasUntimedUses))
        }
    }
    val activityInputs = listOf(ledger, detail, state.spans, state.window, key)
    val activity by produceState(snapshot.activity?.second?.takeIf { snapshot.activity?.first?.get(4) == key },
        ledger, detail, state.spans, state.window, key) {
        if (snapshot.activity?.first == activityInputs) return@produceState
        val next = detail?.let { current ->
            withContext(Dispatchers.Default) {
                Activity.of(current.items.map { LogEntry(key, it) }, ledger?.attention.orEmpty(), listOfNotNull(app),
                    current.from, current.to, state.spans, ledger?.systemSlots.orEmpty().filter { it.key == key },
                    routineKinds = ledger?.routineKinds.orEmpty())
            }
        }
        if (next != null) snapshot.activity = activityInputs to next
        value = next
    }
    val live = state.running && (state.shownRange != Range.SESSION || state.sessionOpen)
    var picked by remember(key, state.shownRange, state.window.first, activity?.buckets?.stepMs) { mutableStateOf<Int?>(null) }

    val attentionSource = composeKey(key, attentionFocus, state.shownRange) {
        val inputs = listOf(key, attentionFocus, state.shownRange, ledger)
        produceState(snapshot.attention?.takeIf { it.first.take(3) == inputs.take(3) }?.second, ledger) {
            if (snapshot.attention?.first == inputs) return@produceState
            val next = if (attentionFocus != null && ledger != null) withContext(Dispatchers.Default) {
                ledger.appAttentionTimeline(key, app, attentionFocus)
            } else null
            snapshot.attention = next?.let { inputs to it }
            value = next
        }
    }.value
    val timelineQuery = listOf(state.shownRange, category, timelineFilter, attentionFocus)
    val toggled = rememberToggledDays(key, timelineQuery)
    val source = if (attentionFocus != null) attentionSource else detail?.timelineSource
    val timeline = source?.takeIf { view == AppMonitorView.TIMELINE }?.let { current ->
        rememberTimeline(controller, current, timelineQuery, list, snapshot.timeline) {
            (category == null || categoryOf(it) == category) && timelineFilter.matches(it)
        }
    }
    val filterActive = category != null || timelineFilter != TimelineFilter.ALL || attentionFocus != null
    val days = rememberTimelineDays(timeline?.days.orEmpty(), toggled.value, latestOnly = filterActive)

    // A backup reinstall may get a new UID. Keep history on its original key, controls on the live app.
    val accessKey = managed?.facts?.takeIf { it.installed }?.let { AppKey(it.uid, it.pkg) } ?: key
    val showAccess = key.pkg != null && key.uid >= 0 && Management.isPackageName(key.pkg) &&
        managed?.refusal?.reason != Refusal.Reason.SELF &&
        managed?.facts?.let { it.installed && it.hasCode == true } == true
    // Returning from a control page or Settings may change permissions without a package broadcast.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var restrictions by remember(accessKey, showAccess, state.running) { mutableStateOf<RestrictionSnapshot?>(null) }
    var sheet by rememberSaveable(accessKey) { mutableStateOf<RestrictionMode?>(null) }
    LaunchedEffect(accessKey, showAccess, state.running, appsVersion, manageRevision, lifecycle) {
        if (!showAccess || !state.running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val before = restrictions
            val next = controller.restrictions(accessKey)
            // A newer, verified change can finish while this read is in flight.
            if (restrictions === before) restrictions = next
        }
    }
    if (showAccess) sheet?.let { mode ->
        RestrictionSheet(
            mode = mode, name = name, key = accessKey, controller = controller,
            snapshot = restrictions, running = state.running,
            onUpdate = { restrictions = it }, onDismiss = { sheet = null }
        )
    }
    val background = restrictions?.background
    val runningNow = background?.takeIf { it.optString("lock").isEmpty() && it.has("running") && !it.isNull("running") }
        ?.optBoolean("running")
    // Nothing counted, timed or not, says nothing: no card, rather than a total of none of unknown time.
    val chart = activity?.takeIf { totals != null && (it.total > 0 || totals.total > 0) }
    val attentionIndex = 3 + listOf(managed != null, showAccess, chart != null).count { it }
    val tabsIndex = attentionIndex + if (attention != null) 1 else 0
    val density = LocalDensity.current
    var switchSpacing by rememberSaveable(state.shownRange) { mutableIntStateOf(0) }
    var pendingScroll by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    fun holdScrollForSwitch(index: Int = list.firstVisibleItemIndex, offset: Int = list.firstVisibleItemScrollOffset) {
        // A shorter result must still be tall enough to keep the selector at its current position.
        switchSpacing = list.layoutInfo.viewportSize.height
        pendingScroll = index to offset
    }

    fun selectView(next: AppMonitorView) {
        if (next == view) return
        if (next == AppMonitorView.CATEGORIES && categoryScrollIndex >= 0) {
            holdScrollForSwitch(categoryScrollIndex, categoryScrollOffset)
            categoryScrollIndex = -1
            category = null
        } else holdScrollForSwitch()
        attentionFilter = null
        view = next
    }

    fun clearFilter(index: Int = tabsIndex, offset: Int = 0) {
        holdScrollForSwitch(index, offset)
        category = null
        categoryScrollIndex = -1
        attentionFilter = null
        timelineFilter = TimelineFilter.ALL
    }

    val inCategoryTimeline = view == AppMonitorView.TIMELINE && category != null
    BackHandler(enabled = inCategoryTimeline || attentionFocus != null) {
        if (inCategoryTimeline) selectView(AppMonitorView.CATEGORIES) else clearFilter(attentionIndex)
    }

    LaunchedEffect(view, timeline, timelineQuery, pendingScroll) {
        val (index, offset) = pendingScroll ?: return@LaunchedEffect
        if (view == AppMonitorView.TIMELINE && timeline == null) return@LaunchedEffect
        withFrameNanos {}
        list.scrollToItem(index, offset)
        withFrameNanos {}
        val layout = list.layoutInfo
        val spacer = layout.visibleItemsInfo.firstOrNull { it.key == "app-switch-space" }
        val gap = spacer?.let { layout.viewportEndOffset - layout.afterContentPadding - it.offset }
        switchSpacing = (gap ?: 0).coerceIn(0, switchSpacing)
        pendingScroll = null
    }

    // Avoid clamping a restored offset before its rows return.
    if (restoringScroll && (detail == null || !managedLoaded ||
            (view == AppMonitorView.TIMELINE && timeline == null))) return

    SideEffect { restoringScroll = false }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = list,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)
    ) {
        item(key = "app-back") {
            IconButton(onClick = {
                when {
                    inCategoryTimeline -> selectView(AppMonitorView.CATEGORIES)
                    attentionFocus != null -> clearFilter(attentionIndex)
                    else -> onBack()
                }
            }) {
                Icon(JiumiIcons.ArrowBack, contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onBackground)
            }
        }
        item(key = "app-header") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                val facts = managed?.facts
                val fromBackup = facts == null && managed?.backup != null
                val deleted = facts?.installed == false || fromBackup
                val frozen = facts?.let { it.installed && it.disabled && !it.suspendedByShell } == true
                val badge = when {
                    deleted -> JiumiIcons.Trash
                    frozen -> JiumiIcons.Snowflake
                    else -> null
                }
                if (badge != null && key.pkg != null) {
                    AppIconWithBadge(controller, labels, key.pkg, 44, badge, fromBackup = fromBackup)
                } else AppIcon(labels, key.pkg, 44)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                        color = if (badge != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val pkg = key.pkg
                    if (pkg != null) {
                        CopyablePackageText(pkg)
                    } else {
                        Text("UID ${key.uid}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // Where it came from: the store by name, installed directly, or part of the phone.
                    facts?.let { f ->
                        val source = when (Management.source(f)) {
                            AppSource.STORE -> stringResource(R.string.source_from,
                                labels.label(com.ybblab.jiumi.data.AppKey(0, f.installer)))
                            AppSource.SIDELOADED -> stringResource(R.string.source_detail_sideloaded)
                            AppSource.PREINSTALLED -> stringResource(R.string.source_detail_preinstalled)
                        }
                        Text(source, style = MaterialTheme.typography.labelMedium, color = com.ybblab.jiumi.ui.theme.Ink.tertiary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }

                }
            }
        }
        // What may be done to the app comes first, right under its name.
        managed?.let { m ->
            item(key = "manage") {
                ManageBar(controller, m, name, monitorRunning = state.running,
                    allowReset = m.facts?.updatedSystemApp == true && state.method != AccessMethod.ROOT &&
                        !(state.method == AccessMethod.SHIZUKU && state.shizuku.root),
                    onChanged = { manageRevision++ }, onDiscarded = onBack, onOpenAppManagement = onOpenAppManagement,
                    // Shown whatever the app is doing, so the buttons stay put; the state is said below them.
                    onReviewRestrictions = { sheet = RestrictionMode.REVIEW },
                    canForceStop = showAccess && m.refusal == null && m.facts?.installed == true,
                    running = runningNow, runningKnown = state.running,
                    forceStop = { controller.background(accessKey, "forceStop")?.let { !it.optBoolean("failed") && it.optString("lock").isEmpty() } == true })
            }
        }
        if (showAccess) {
            item(key = "access") {
                Spacer(Modifier.height(16.dp))
                Card {
                    ListRow(stringResource(R.string.access_permissions), leading = { IconTile(JiumiIcons.Lock) },
                        onClick = { onOpenAccess(accessKey, AccessKind.PERMISSIONS) }) {
                        RestrictionSummary(restrictions, RestrictionGroup.PERMISSIONS)
                    }
                    InsetDivider()
                    ListRow(stringResource(R.string.access_network), leading = { IconTile(JiumiIcons.Network) },
                        onClick = { onOpenAccess(accessKey, AccessKind.NETWORK) }) {
                        RestrictionSummary(restrictions, RestrictionGroup.NETWORK)
                    }
                    InsetDivider()
                    ListRow(stringResource(R.string.background_title), leading = { IconTile(JiumiIcons.Snowflake) },
                        onClick = { onOpenBackground(accessKey) }) {
                        RestrictionSummary(restrictions, RestrictionGroup.BACKGROUND)
                    }
                    InsetDivider()
                    ListRow(stringResource(R.string.profile_title), leading = { IconTile(JiumiIcons.FileText) },
                        onClick = onOpenProfile) { Chevron() }
                    InsetDivider()
                    ListRow(stringResource(R.string.export_app), leading = { IconTile(JiumiIcons.Download) },
                        onClick = onOpenExport) { Chevron() }
                }
                if (!restrictions?.restorable.isNullOrEmpty()) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ActionText(stringResource(R.string.restriction_restore)) { sheet = RestrictionMode.RESTORE }
                    }
                }
            }
        }
        item(key = "app-range") {
            Segmented(
                Range.entries.map { rangeLabel(it, state.session) },
                selected = state.range.ordinal,
                onSelect = { controller.setRange(Range.entries[it]) },
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp)
            )
        }

        chart?.let {
            item(key = "app-activity") {
                Column(Modifier.padding(top = 12.dp)) {
                    Card { ActivityCard(it, state.shownRange, live, picked, { picked = it }, appTotals = totals) }
                }
            }
        }
        if (attention != null) item(key = "app-attention") {
            Column(Modifier.padding(top = 12.dp)) {
                GroupTitle(stringResource(R.string.attention_title))
                Card {
                    ListRow(attentionName(attention), leading = { IconTile(attentionIcon(attention)) },
                        onClick = {
                            holdScrollForSwitch(tabsIndex, 0)
                            category = null
                            categoryScrollIndex = -1
                            timelineFilter = TimelineFilter.ALL
                            attentionFilter = attention
                            view = AppMonitorView.TIMELINE
                        }) { Chevron() }
                }
            }
        }
        item(key = "app-views") {
            ViewTabs(
                AppMonitorView.entries.map { stringResource(it.label) },
                selected = view.ordinal,
                onSelect = { selectView(AppMonitorView.entries[it]) },
                modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)
            )
        }

        when (view) {
            AppMonitorView.TIMELINE -> {
                val summaryOnly = selectedCategory?.hasTimedRecords == false
                if (!summaryOnly && attentionFocus == null) item(key = "app-timeline-filter") {
                    FilterChips(TimelineFilter.entries.map { stringResource(it.label) }, timelineFilter.ordinal,
                        Modifier.padding(top = 4.dp)) {
                        val next = TimelineFilter.entries[it]
                        if (next != timelineFilter) {
                            holdScrollForSwitch()
                            timelineFilter = next
                        }
                    }
                }
                if (filterActive) stickyHeader(key = "app-active-filter") {
                    val title = when {
                        attentionFocus != null -> attentionName(attentionFocus)
                        category != null -> selectedCategory?.title() ?: categoryName(category.orEmpty())
                        else -> stringResource(timelineFilter.label)
                    }
                    val background = if (category != null && timelineFilter == TimelineFilter.BACKGROUND)
                        stringResource(timelineFilter.label) else null
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            if (background != null) Text(background, style = MaterialTheme.typography.bodySmall)
                        }
                        // Clearing undoes the step that set the filter: back to the category or the
                        // finding it was opened from, where the user left off; a chip alone keeps the place.
                        TextButton(onClick = {
                            when {
                                inCategoryTimeline -> selectView(AppMonitorView.CATEGORIES)
                                attentionFocus != null -> clearFilter(attentionIndex)
                                list.firstVisibleItemIndex < tabsIndex ->
                                    clearFilter(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                                else -> clearFilter()
                            }
                        }) {
                            Text(stringResource(R.string.app_monitor_clear_filter))
                        }
                    }
                }
                if (selectedCategory?.includesUntimedCounts == true && timelineFilter == TimelineFilter.ALL) {
                    item(key = "app-category-summary") {
                        Column(Modifier.padding(top = 8.dp)) {
                            Card {
                                val selected = selectedCategory
                                val note = if (selected.hasTimedRecords) R.string.app_monitor_some_times_unknown
                                    else R.string.app_monitor_all_times_unknown
                                val count = selected.count()
                                val title = if (selected.total > 0 && !selected.hasTimedRecords)
                                    stringResource(R.string.app_monitor_recorded, count) else count
                                ListRow(title, subtitle = stringResource(note))
                                if (selected.total > 0 && selected.refused > 0) {
                                    ListRow(stringResource(R.string.app_monitor_refused_count, formatCount(selected.refused)))
                                }
                            }
                        }
                    }
                }
                if (!summaryOnly && timeline?.days?.isEmpty() == true) item {
                    val message = if (attentionFocus == AttentionRules.BACKGROUND &&
                        (app?.systemBackground ?: 0L) > 0L) R.string.app_monitor_all_times_unknown else R.string.timeline_empty
                    Column(Modifier.padding(top = 12.dp)) { EmptyCard(stringResource(message)) }
                }
                val groupOf = detail?.groupOf.orEmpty()
                val groupIcons = detail?.groupIcons.orEmpty()
                timelineItems(days, timeline?.records, "app-timeline", toggled::toggle, stickyDates = !filterActive) { item, first, last ->
                    LogRow(item, routine, recordIcon(item, groupOf, groupIcons), app = null, first = first, last = last,
                        onClick = { onOpenLog(LogEntry(key, item)) })
                }
            }
            AppMonitorView.NETWORK -> detail?.let {
                appNetworkItems(it, key.uid, allDestinations, onShowAll = { allDestinations = true },
                    onOpenDestination = { destination -> onOpenLog(LogEntry(key, destination.latest)) })
            }
            AppMonitorView.CATEGORIES -> detail?.let {
                item(key = "app-categories") {
                    AppCategories(it, categories,
                        onOpenTimeline = { id ->
                            categoryScrollIndex = list.firstVisibleItemIndex
                            categoryScrollOffset = list.firstVisibleItemScrollOffset
                            holdScrollForSwitch(tabsIndex, 0)
                            attentionFilter = null
                            category = id
                            timelineFilter = TimelineFilter.ALL
                            view = AppMonitorView.TIMELINE
                        })
                }
            }
        }
        if (switchSpacing > 0) item(key = "app-switch-space") {
            Spacer(Modifier.height(with(density) { switchSpacing.toDp() }))
        }
    }
    if (view == AppMonitorView.TIMELINE) {
        TimelineScrubber(list, days, Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(vertical = 24.dp), trailingItems = if (switchSpacing > 0) 1 else 0)
    }
    }
}

/**
 * The app's actions as a row of buttons: disable or enable, delete; restore or discard the backup of
 * a deleted app. Disabling, removing, deleting and discarding ask first; undoing asks nothing. An
 * app left alone says why instead.
 */
@Composable
private fun ManageBar(controller: MonitorController, m: MonitorController.Managed, name: String, monitorRunning: Boolean, allowReset: Boolean,
                      onChanged: () -> Unit, onDiscarded: () -> Unit, onOpenAppManagement: () -> Unit,
                      onReviewRestrictions: () -> Unit,
                      canForceStop: Boolean = false, forceStop: suspend () -> Boolean = { false },
                      running: Boolean? = null, runningKnown: Boolean = false) {
    var askStop by rememberSaveable(m.pkg) { mutableStateOf(false) }
    var stopFailed by rememberSaveable(m.pkg) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable(m.pkg) { mutableStateOf<String?>(null) }
    var attempted by rememberSaveable(m.pkg) { mutableStateOf<String?>(null) }
    var outcome by rememberSaveable(m.pkg, stateSaver = manageResultSaver) { mutableStateOf<ManageResult?>(null) }
    var working by remember(m.pkg) { mutableStateOf(false) }
    // The buttons always answer; a monitor that is not running is started on the way.
    fun execute(action: ManageAction, keepData: Boolean = true, resetUpdates: Boolean = false) {
        asking = null
        working = true
        attempted = action.id
        outcome = null
        scope.launch {
            try {
                outcome = controller.manage(m.pkg, action, m.facts?.uid, keepData = keepData, resetUpdates = resetUpdates)
                onChanged()
            } finally {
                working = false
            }
        }
    }
    val refused = outcome?.status in setOf(ManageStatus.PERMISSION_DENIED, ManageStatus.NOT_APPLIED, ManageStatus.VENDOR_BLOCKED)
    val removalRefused = refused && attempted == ManageAction.REMOVE.id && ManageAction.REMOVE in m.actions
    val disableRequested = attempted == ManageAction.DISABLE.id
    val disableRefused = refused && disableRequested && ManageAction.DISABLE in m.actions
    val offerRestrictions = canForceStop && (refused || outcome?.status == ManageStatus.POLICY_BLOCKED ||
        outcome?.status == ManageStatus.RESET_ONLY) &&
        (disableRequested || attempted == ManageAction.REMOVE.id || attempted == ManageAction.UNINSTALL.id)
    val offerSuspension = (removalRefused || disableRefused) && Management.maySuspend(m.facts, m.actions)
    val systemDetails = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Settings does not report whether the package changed. Refresh even without a broadcast.
        if (!disableRequested) outcome = null
        controller.invalidateAppInventory()
        onChanged()
    }
    LaunchedEffect(m.facts?.disabled, disableRequested) {
        if (disableRequested && m.facts?.disabled == true && refused) outcome = null
    }
    val discard = m.backup != null && m.facts == null
    val actions = if (m.removable) m.actions + ManageAction.REMOVE else m.actions
    Column(Modifier.padding(top = 20.dp)) {
        if (actions.isNotEmpty() || discard || canForceStop) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canForceStop) ManageButton(stringResource(R.string.action_force_stop), JiumiIcons.Close, Tone.NEUTRAL,
                    enabled = !working, Modifier.weight(1f)) { askStop = true }
                actions.forEach { action ->
                    val label = if (action == ManageAction.REMOVE) R.string.manage_action_uninstall else actionLabel(action)
                    ManageButton(stringResource(label), actionIcon(action), actionTone(action), enabled = !working,
                        Modifier.weight(1f)) {
                        if (Management.isUndo(action)) execute(action) else asking = action.id
                    }
                }
                if (discard) ManageButton(stringResource(R.string.manage_action_discard), JiumiIcons.Trash, Tone.DANGER,
                    enabled = !working, Modifier.weight(1f)) {
                    asking = DISCARD
                }
            }
        }
        val status = outcome?.status
        val suspension = attempted == ManageAction.SUSPEND.id || attempted == ManageAction.UNSUSPEND.id
        val explanation = when (status) {
            ManageStatus.BACKUP_FAILED -> R.string.manage_backup_failed
            ManageStatus.POLICY_BLOCKED -> R.string.manage_policy_blocked
            ManageStatus.VENDOR_BLOCKED -> when {
                offerRestrictions -> R.string.restriction_protected
                disableRequested -> R.string.manage_disable_protected
                else -> R.string.manage_vendor_blocked
            }
            ManageStatus.RESET_ONLY -> R.string.manage_reset_only
            ManageStatus.NO_MONITOR -> R.string.manage_monitor_failed
            ManageStatus.PERMISSION_DENIED ->
                if (outcome?.asRoot == true) R.string.manage_permission_denied_root else R.string.manage_permission_denied
            ManageStatus.NOT_APPLIED -> when {
                suspension -> R.string.manage_suspension_failed
                m.facts?.preinstalled == true && attempted == ManageAction.DISABLE.id -> R.string.manage_preinstalled_disable_failed
                removalRefused -> R.string.manage_preinstalled_remove_failed
                else -> if (outcome?.asRoot == true) R.string.manage_not_applied_root else R.string.manage_not_applied
            }
            ManageStatus.UNVERIFIED -> R.string.manage_unverified_explanation
            ManageStatus.FAILED -> R.string.manage_failed_explanation
            else -> null
        }
        val failureTitle = when {
            status == ManageStatus.UNVERIFIED -> R.string.manage_unverified
            offerRestrictions && status == ManageStatus.VENDOR_BLOCKED ->
                if (disableRequested) R.string.restriction_disable_blocked else R.string.restriction_remove_blocked
            disableRefused -> R.string.manage_disable_failed
            explanation != null -> R.string.manage_failed
            else -> null
        }
        val facts = m.facts
        val note = when {
            working -> stringResource(if (monitorRunning) R.string.manage_working else R.string.manage_starting_monitor)
            failureTitle != null -> null
            m.refusal != null && m.expertUnlocks -> when (m.refusal.reason) {
                Refusal.Reason.PROTECTED -> stringResource(R.string.refusal_protected_expert)
                Refusal.Reason.ROLE -> stringResource(R.string.refusal_role_expert, roleName(m.refusal.role))
                else -> stringResource(R.string.refusal_platform_expert)
            }
            m.refusal != null -> refusalText(m.refusal)
            outcome == null && m.risk != null && m.actions.any { !Management.isUndo(it) } -> stringResource(R.string.risk_note)
            else -> null
        }
        if (canForceStop) {
            val state = when {
                running == true -> stringResource(R.string.manage_state_running)
                running == false -> stringResource(R.string.manage_state_stopped)
                !runningKnown -> stringResource(R.string.manage_state_unknown)
                else -> null
            }
            state?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp, start = 4.dp))
            }
        }
        note?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = if (actions.isNotEmpty() || discard) 8.dp else 0.dp))
        }
        val showSettings = disableRefused || removalRefused ||
            refused && attempted == ManageAction.UNINSTALL.id && ManageAction.UNINSTALL in m.actions && m.backup != null
        failureTitle?.let { title ->
            ManageNotice(title, explanation, warning = true, detail = outcome?.detail,
                onDismiss = if (offerRestrictions) ({ outcome = null }) else null) { expanded ->
                if (offerRestrictions) {
                    NoticeAction(R.string.restriction_review, enabled = !working, onClick = onReviewRestrictions)
                }
                val showAlternatives = !offerRestrictions || expanded
                if (showAlternatives && showSettings) {
                    NoticeAction(R.string.manage_open_system_details, enabled = !working) {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", m.pkg, null))
                        runCatching { systemDetails.launch(intent) }.onFailure { outcome = ManageResult(ManageStatus.FAILED) }
                    }
                }
                if (showAlternatives && offerSuspension) {
                    NoticeAction(R.string.manage_try_suspend, enabled = !working) { asking = ManageAction.SUSPEND.id }
                }
            }
        }
        if (stopFailed) ManageNotice(R.string.manage_failed, R.string.background_failed, warning = true)
        val process = when (status) {
            ManageStatus.DISABLED, ManageStatus.REMOVED -> when (outcome?.running) {
                false -> R.string.manage_process_stopped
                true -> R.string.manage_process_running
                null -> R.string.manage_process_unknown
            }
            else -> null
        }
        when {
            facts?.installed == false && facts.preinstalled ->
                ManageNotice(R.string.state_deleted, R.string.manage_preinstalled_deleted_explanation, process, warning = outcome?.running == true)
            discard -> ManageNotice(R.string.state_deleted, R.string.manage_backup_deleted_explanation)
            facts?.installed == false -> ManageNotice(R.string.state_deleted, null)
            facts?.installed == true && facts.suspendedByShell ->
                ManageNotice(R.string.state_suspended, R.string.manage_suspended_explanation)
            facts?.installed == true && facts.disabled ->
                ManageNotice(R.string.state_disabled, R.string.manage_disabled_explanation, process,
                    warning = outcome?.running == true)
            facts?.installed == true && m.lapsedAt != null ->
                ManageNotice(R.string.state_lapsed, R.string.manage_lapsed_explanation, warning = true)
        }
    }
    if (askStop) ConfirmDialog(
        title = stringResource(R.string.confirm_force_stop_title, name),
        text = {
            Text(stringResource(R.string.confirm_force_stop_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        confirmLabel = stringResource(R.string.action_force_stop),
        onConfirm = {
            askStop = false
            working = true
            stopFailed = false
            scope.launch {
                try {
                    stopFailed = !forceStop()
                    onChanged()
                } finally {
                    working = false
                }
            }
        },
        onDismiss = { askStop = false },
        confirmColor = StatusWarning
    )
    when (val a = asking) {
        null -> Unit
        DISCARD -> ConfirmDiscard(name, onConfirm = {
            asking = null
            // The page goes back once the backup is gone, so the removal shows.
            scope.launch { controller.discardBackup(m.pkg); onDiscarded() }
        }, onDismiss = { asking = null })
        else -> ManageAction.of(a)?.let { action ->
            when {
                action == ManageAction.REMOVE && m.removable -> ConfirmDialog(
                    title = stringResource(R.string.settings_allow_remove),
                    text = { Text(stringResource(R.string.remove_setting_required)) },
                    confirmLabel = stringResource(R.string.remove_open_app_management),
                    onConfirm = {
                        asking = null
                        onOpenAppManagement()
                    },
                    onDismiss = { asking = null },
                    warningIcon = true,
                    confirmWeight = FontWeight.Normal
                )
                action in m.actions || action == ManageAction.SUSPEND && offerSuspension -> ConfirmManage(
                    action, name, m.pkg, m.risk, allowReset,
                    onConfirm = { keep, reset -> execute(action, keep, reset) }, onDismiss = { asking = null })
                else -> Unit
            }
        }
    }
}

@Composable
private fun NoticeAction(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageNotice(
    title: Int, explanation: Int?, process: Int? = null, warning: Boolean = false,
    detail: String? = null, onDismiss: (() -> Unit)? = null, actions: @Composable (Boolean) -> Unit = {}
) {
    Spacer(Modifier.height(8.dp))
    Card {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Icon(if (warning) JiumiIcons.Warning else JiumiIcons.Info, null,
                tint = if (warning) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                var expanded by remember(title, detail) { mutableStateOf(false) }
                val showDetail = !detail.isNullOrBlank()
                val header = if (showDetail) Modifier.clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(if (expanded) R.string.manage_hide_detail else R.string.manage_show_detail)
                ) { expanded = !expanded } else Modifier
                Column(header.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        if (showDetail) {
                            Icon(if (expanded) JiumiIcons.ChevronDown else JiumiIcons.ChevronRight,
                                contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                    explanation?.let {
                        Text(stringResource(it), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                if (expanded && !detail.isNullOrBlank()) SelectionContainer {
                    Text(detail, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                process?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.bodySmall,
                        color = if (warning) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) { actions(expanded || !showDetail) }
            }
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(JiumiIcons.Close, contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

private val manageResultSaver = listSaver<ManageResult?, String>(
    save = { result ->
        if (result == null) emptyList() else listOf(
            result.status.name, result.running?.toString().orEmpty(), result.asRoot.toString(), result.detail.orEmpty()
        )
    },
    restore = { parts ->
        ManageResult(ManageStatus.valueOf(parts.first()), parts[1].toBooleanStrictOrNull(), parts[2].toBoolean(),
            detail = parts.getOrNull(3)?.takeIf { it.isNotBlank() })
    }
)

private const val DISCARD = "discard"

/**
 * Buttons stay neutral, grey tiles alike, so the page stays calm; only what deletes carries a muted
 * red, in its symbol and word. The difference is said again, plainly, by the confirmation.
 */
private enum class Tone { NEUTRAL, DANGER }

private fun actionTone(action: ManageAction) = when (action) {
    ManageAction.UNINSTALL, ManageAction.REMOVE -> Tone.DANGER
    else -> Tone.NEUTRAL
}

private fun actionIcon(action: ManageAction) = when (action) {
    ManageAction.ENABLE, ManageAction.UNSUSPEND -> JiumiIcons.Play
    ManageAction.RESTORE, ManageAction.REINSTALL -> JiumiIcons.Undo
    ManageAction.DISABLE, ManageAction.SUSPEND -> JiumiIcons.Ban
    ManageAction.UNINSTALL, ManageAction.REMOVE -> JiumiIcons.Trash
}

/** A tile sharing the row evenly: its symbol over its word, as iOS lays out a contact's actions. */
@Composable
private fun ManageButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: Tone, enabled: Boolean,
                         modifier: Modifier, onClick: () -> Unit) {
    val content = if (tone == Tone.DANGER) MaterialTheme.colorScheme.error.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurface
    Surface(onClick = onClick, enabled = enabled, shape = com.ybblab.jiumi.ui.theme.AppShapes.Control,
        color = MaterialTheme.colorScheme.surface, contentColor = content,
        modifier = modifier.height(56.dp).alpha(if (enabled) 1f else 0.5f)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp, start = 6.dp, end = 6.dp))
        }
    }
}

/** Throwing a backup away cannot be undone, so it asks. */
@Composable
private fun ConfirmDiscard(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.confirm_discard_title, name),
        text = {
            Text(stringResource(R.string.confirm_discard_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        confirmLabel = stringResource(R.string.manage_action_discard),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmColor = StatusWarning
    )
}

/**
 * Asks before a change that is not simply undone; deleting needs the package name typed out. An app
 * the phone leans on ([risk]) says so first, and nothing goes ahead until the risk is acknowledged.
 */
@Composable
private fun ConfirmManage(
    action: ManageAction, name: String, pkg: String, risk: Risk?, allowReset: Boolean,
    onConfirm: (keepData: Boolean, resetUpdates: Boolean) -> Unit, onDismiss: () -> Unit
) {
    var keepData by remember(pkg, action) { mutableStateOf(true) }
    var resetUpdates by remember(pkg, action, allowReset) { mutableStateOf(false) }
    var confirmLoss by remember(pkg, action, allowReset) { mutableStateOf(false) }
    val reset = action == ManageAction.REMOVE && allowReset && resetUpdates
    val keep = keepData && !reset
    var typed by rememberSaveable(pkg, action) { mutableStateOf("") }
    var acknowledged by rememberSaveable(pkg, action) { mutableStateOf(false) }
    val (title, body) = when (action) {
        ManageAction.SUSPEND -> R.string.confirm_suspend_title to R.string.confirm_suspend_body
        ManageAction.UNINSTALL -> R.string.confirm_uninstall_title to R.string.confirm_uninstall_body
        ManageAction.REMOVE -> R.string.confirm_remove_title to R.string.confirm_remove_body
        else -> R.string.confirm_disable_title to R.string.confirm_disable_body
    }
    val typedOut = (action != ManageAction.UNINSTALL || typed.trim() == pkg) && (risk == null || acknowledged)
    if (confirmLoss && !keep && typedOut) {
        ConfirmDialog(
            title = stringResource(if (reset) R.string.confirm_reset_title else R.string.confirm_data_loss_title, name),
            text = {
                Text(stringResource(if (reset) R.string.confirm_reset_body else R.string.confirm_data_loss_body, pkg),
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmLabel = stringResource(if (reset) R.string.confirm_reset_action else R.string.confirm_delete_action),
            onConfirm = { onConfirm(false, reset) },
            onDismiss = { confirmLoss = false },
            warningIcon = true,
            confirmColor = MaterialTheme.colorScheme.error
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(title, name), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (risk != null) RiskWarning(risk, Modifier.padding(bottom = 12.dp))
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (action == ManageAction.REMOVE) {
                    ManagementOption(R.string.confirm_keep_data, keep, enabled = !reset) { keepData = it }
                    if (allowReset) {
                        ManagementOption(R.string.confirm_reset_updates, reset) { resetUpdates = it }
                    }
                    if (!keep) {
                        Text(stringResource(if (reset) R.string.confirm_reset_warning else R.string.confirm_delete_warning),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (risk != null) {
                    ManagementOption(R.string.risk_acknowledge, acknowledged) { acknowledged = it }
                }
                if (action == ManageAction.UNINSTALL) {
                    Text(pkg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 10.dp))
                    OutlinedTextField(
                        value = typed, onValueChange = { typed = it }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (keep) onConfirm(true, false) else confirmLoss = true }, enabled = typedOut) {
                Text(stringResource(if (keep) actionLabel(action) else R.string.confirm_remove_continue), fontWeight = FontWeight.SemiBold,
                    color = when {
                        !typedOut -> MaterialTheme.colorScheme.onSurfaceVariant
                        action == ManageAction.DISABLE -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.error
                    })
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onSurface)
            }
        }
    )
}

@Composable
private fun ManagementOption(label: Int, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(com.ybblab.jiumi.ui.theme.AppShapes.Control)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 10.dp).alpha(if (enabled) 1f else 0.5f))
    }
}

/** An amber panel: what the phone may lose if this app is turned off or removed. */
@Composable
private fun RiskWarning(risk: Risk, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(com.ybblab.jiumi.ui.theme.AppShapes.Control)
            .background(StatusWarning.copy(alpha = 0.10f)).padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(JiumiIcons.Warning, null, tint = StatusWarning, modifier = Modifier.size(16.dp).padding(top = 1.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(stringResource(if (risk == Risk.CORE) R.string.risk_title_core else R.string.risk_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Text(emphasizeAppName(stringResource(when (risk) {
                Risk.CORE -> R.string.risk_core
                Risk.LISTED -> R.string.risk_listed
                Risk.BACKGROUND -> R.string.risk_background
                Risk.PROTECTED -> R.string.risk_protected
                Risk.ROLE -> R.string.risk_role
            })),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun refusalText(r: Refusal): String = when (r.reason) {
    Refusal.Reason.SELF -> stringResource(R.string.refusal_self)
    Refusal.Reason.PLATFORM -> stringResource(R.string.refusal_platform)
    Refusal.Reason.PROTECTED -> stringResource(R.string.refusal_protected)
    Refusal.Reason.ROLE -> if (r.role == "keyboard") stringResource(R.string.refusal_keyboard)
        else stringResource(R.string.refusal_role, roleName(r.role))
}

@Composable
private fun roleName(role: String?): String = stringResource(when (role) {
    "home" -> R.string.role_home
    "keyboard" -> R.string.role_keyboard
    "sms" -> R.string.role_sms
    else -> R.string.role_dialer
})
