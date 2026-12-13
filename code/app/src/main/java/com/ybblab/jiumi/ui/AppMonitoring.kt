// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ybblab.jiumi.R
import com.ybblab.jiumi.data.AppDetail
import com.ybblab.jiumi.data.AppKey
import com.ybblab.jiumi.data.AppSummary
import com.ybblab.jiumi.data.AttentionRules
import com.ybblab.jiumi.data.Report
import com.ybblab.jiumi.data.Segments
import com.ybblab.jiumi.data.SystemCount
import com.ybblab.jiumi.data.SystemShare
import com.ybblab.jiumi.data.SystemSlot
import com.ybblab.jiumi.data.LogEntry
import com.ybblab.jiumi.data.TimelineSource
import com.ybblab.jiumi.data.Destination
import com.ybblab.jiumi.data.TimelineItem
import com.ybblab.jiumi.ui.icons.JiumiIcons
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class AppCategory(val id: String, val total: Long, val background: Long, val refused: Long,
    val hasTimedRecords: Boolean, val includesUntimedCounts: Boolean, val hasUntimedUses: Boolean) {
    @Composable
    fun title(): String = if (id.startsWith("vendor:")) stringResource(R.string.vendor_op, id.removePrefix("vendor:"))
        else categoryName(id)

    @Composable
    fun count(): String = when {
        total == 0L -> stringResource(R.string.app_monitor_refused_count, formatCount(refused))
        hasUntimedUses && hasTimedRecords -> stringResource(R.string.app_monitor_at_least, monitorCount(total))
        else -> monitorCount(total)
    }
}

/** What an app's categories add up to, for an app whose every count lacks a time to plot. */
internal data class AppBehaviorTotals(val total: Long, val lowerBound: Boolean)

/**
 * The app's kinds of data over [from, to]: what the monitor recorded, plus what the system's [slots]
 * (the app's own) hold beyond it, by the rule the chart follows ([SystemShare]); the two always agree.
 * A maker's own operations have no slots: the system's count is all there is.
 */
internal fun AppDetail.monitorCategories(key: AppKey, slots: List<SystemSlot>, from: Long, to: Long): List<AppCategory> {
    val observed = summaries.associateBy { it.category }
    val system = systemCounts.associateBy { it.category }
    val routineKeys = if (routine) setOf(key) else emptySet()
    val extras = SystemShare.extras(items.map { LogEntry(key, it) }, slots.filter { it.key == key }, from, to, routineKeys)
        .groupBy { it.slot.category }
    return (observed.keys + extras.keys + system.keys).mapNotNull { id ->
        val timed = observed[id]
        val untimed = system[id]
        val refused = timed?.denied?.toLong() ?: 0L
        val permissionRefused = untimed?.rejected ?: 0L
        val recorded = timed?.let { (it.count - it.denied).toLong() } ?: 0L
        if (SystemCount.isVendor(id)) {
            // Counted over the whole window only: the larger stands.
            val uses = untimed?.let { it.fg + it.bg } ?: 0L
            val useSummary = uses > recorded
            return@mapNotNull AppCategory(id, if (useSummary) uses else recorded,
                if (useSummary) untimed?.bg ?: 0L else timed?.unattended?.toLong() ?: 0L,
                maxOf(refused, permissionRefused), timed != null, useSummary || permissionRefused > refused, useSummary)
        }
        val extra = extras[id].orEmpty()
        val added = extra.sumOf { it.count }
        val total = recorded + added
        val most = maxOf(refused, permissionRefused)
        if (total == 0L && most == 0L) return@mapNotNull null
        AppCategory(id, total, (timed?.unattended?.toLong() ?: 0L) + extra.sumOf { it.background },
            most, timed != null, added > 0 || permissionRefused > refused, added > 0)
    }
}

/** A group may contain events that did not trigger the finding. Keep only its matching members. */
internal suspend fun Report.appAttentionTimeline(key: AppKey, app: AppSummary?, finding: String): TimelineSource<TimelineItem> {
    val peak = when (finding) {
        AttentionRules.FREQUENT -> app?.frequent
        AttentionRules.FREQUENT_DENIED -> app?.frequentDenied
        else -> null
    }
    fun matches(item: TimelineItem): Boolean = when (finding) {
        AttentionRules.BACKGROUND -> categoryOf(item) != null && isUnattended(item)
        AttentionRules.SENT_IN_BACKGROUND -> (item as? TimelineItem.NetItem)?.sentInBackground == true
        AttentionRules.FREQUENT, AttentionRules.FREQUENT_DENIED -> peak != null && item.t in peak.from..peak.to &&
            categoryOf(item) == peak.category &&
            ((item as? TimelineItem.AccessItem)?.access?.denied == true) == (finding == AttentionRules.FREQUENT_DENIED)
        else -> false
    }
    val context = currentCoroutineContext()
    val results = buildList {
        for (entry in timeline) {
            context.ensureActive()
            if (entry.key != key) continue
            val item = entry.item
            if (item is TimelineItem.Segment) item.members.filterTo(this, ::matches)
            else if (matches(item)) add(item)
        }
    }
    return TimelineSource(Segments.merge(results)) { it }
}

@Composable
internal fun AppCategories(detail: AppDetail, categories: List<AppCategory>, onOpenTimeline: (String) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        if (categories.isEmpty()) {
            EmptyCard(stringResource(R.string.timeline_empty))
            return@Column
        }
        Card {
            categories.forEachIndexed { index, category ->
                if (index > 0) InsetDivider()
                val id = category.id
                val subtitle = listOfNotNull(
                    if (!category.hasTimedRecords) stringResource(R.string.app_monitor_summary_only) else null,
                    category.background.takeIf { it > 0 }?.let {
                        stringResource(R.string.app_monitor_background_count, formatCount(it))
                    },
                    category.refused.takeIf { it > 0 && category.total > 0 }?.let {
                        stringResource(R.string.app_monitor_refused_count, formatCount(it))
                    }
                ).takeIf { it.isNotEmpty() }?.joinToString(" · ")
                val icon = when {
                    id.startsWith("vendor:") -> JiumiIcons.Info
                    id == "microphone" -> JiumiIcons.Microphone
                    else -> groupIcon(detail.groupOf[id]?.let(detail.groupIcons::get).orEmpty())
                }
                AppCategoryRow(category.title(), subtitle, icon, category.count()) { onOpenTimeline(id) }
            }
        }
    }
}

@Composable
private fun AppCategoryRow(title: String, subtitle: String?, icon: ImageVector, count: String, onClick: () -> Unit) {
    // A title alone gets the same row height as a title with a short subtitle.
    ListRow(title, subtitle = subtitle, leading = { IconTile(icon) }, onClick = onClick, minHeight = 58.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(count, modifier = Modifier.widthIn(max = 112.dp).padding(start = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End)
            Chevron()
        }
    }
}

internal fun LazyListScope.appNetworkItems(
    detail: AppDetail,
    uid: Int,
    showAll: Boolean,
    onShowAll: () -> Unit,
    onOpenDestination: (Destination) -> Unit
) {
    val traffic = detail.traffic?.takeIf { it.total > 0 }
    val destinations = detail.destinations
    val lookups = detail.lookedUpOnly
    if (traffic == null && destinations.isEmpty() && lookups.isEmpty()) {
        item(key = "app-network-empty") {
            Column(Modifier.padding(top = 8.dp)) { EmptyCard(stringResource(R.string.timeline_empty)) }
        }
        return
    }
    if (traffic != null) item(key = "app-network-traffic") {
        Column(Modifier.padding(top = 8.dp)) {
            Card {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonitorStat(stringResource(R.string.key_sent), formatBytes(traffic.tx), Modifier.weight(1f))
                    MonitorStat(stringResource(R.string.app_monitor_download), formatBytes(traffic.rx), Modifier.weight(1f))
                }
            }
        }
    }
    val shownDestinations = if (showAll) destinations else destinations.take(DESTINATIONS_SHOWN)
    val shownLookups = if (showAll) lookups else lookups.take(DESTINATIONS_SHOWN)
    if (shownDestinations.isNotEmpty()) {
        item(key = "app-network-destinations") {
            GroupTitle(stringResource(R.string.app_monitor_destinations), Modifier.padding(top = 16.dp))
        }
        itemsIndexed(shownDestinations, key = { _, destination -> "app-destination-${destination.label}" }) { index, d ->
            CardSlice(first = index == 0, last = index == shownDestinations.lastIndex) {
                if (index > 0) InsetDivider(start = TIME_COLUMN_WIDTH + 24.dp)
                AppNetworkRow(destinationLabel(d.label), d.last, buildList {
                    add(pluralStringResource(R.plurals.dest_conversations, d.conversations, formatCount(d.conversations.toLong())))
                    if (d.lookups > 0) add(pluralStringResource(R.plurals.domain_lookups, d.lookups, formatCount(d.lookups.toLong())))
                    d.sent?.takeIf { it > 0 }?.let { add(stringResource(R.string.uploaded, formatBytes(it))) }
                }.joinToString(" · "), onClick = { onOpenDestination(d) })
            }
        }
    }
    if (shownLookups.isNotEmpty()) {
        item(key = "app-network-lookups") {
            GroupTitle(stringResource(R.string.app_monitor_dns_only), Modifier.padding(top = 16.dp))
        }
        itemsIndexed(shownLookups, key = { _, lookup -> "app-lookup-${lookup.domain}" }) { index, d ->
            CardSlice(first = index == 0, last = index == shownLookups.lastIndex) {
                if (index > 0) InsetDivider(start = TIME_COLUMN_WIDTH + 24.dp)
                val subtitle = listOfNotNull(
                    pluralStringResource(R.plurals.domain_lookups, d.lookups, formatCount(d.lookups.toLong())),
                    if (d.found) null else stringResource(R.string.domain_not_found)
                ).joinToString(" · ")
                AppNetworkRow(d.domain, d.last, subtitle)
            }
        }
    }
    val total = destinations.size + lookups.size
    if (shownDestinations.size + shownLookups.size < total) item(key = "app-network-show-all") {
        Row(Modifier.padding(top = 8.dp)) {
            ActionText(stringResource(R.string.show_all_destinations, formatCount(total.toLong())), onClick = onShowAll)
        }
    }
    if (detail.sharedUid.isNotEmpty()) item(key = "app-network-shared") {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            MonitorNote(stringResource(R.string.shared_uid_note, formatCount(detail.sharedUid.size.toLong()),
                uid.toString(), detail.sharedUid.joinToString(stringResource(R.string.list_separator))))
        }
    }
}

@Composable
private fun AppNetworkRow(title: String, last: Long, subtitle: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeColumn(last)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            MonitorNote(subtitle)
        }
        if (onClick != null) Chevron()
    }
}

@Composable
private fun MonitorStat(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        MonitorNote(label)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MonitorNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun monitorCount(value: Long): String =
    pluralStringResource(R.plurals.times_count, value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), formatCount(value))

private const val DESTINATIONS_SHOWN = 8
