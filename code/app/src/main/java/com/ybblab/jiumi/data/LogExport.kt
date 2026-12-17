// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes the record of a time window as a zip of CSV files, split by purpose:
 *
 * - timeline.csv: one readable row per record, as the timeline shows it, for reading and analysis;
 * - the files under raw/: the stored tables as recorded, for auditing what the report was built from;
 * - sessions.csv: the monitoring sessions with their covered time;
 * - summary.md: each app's totals in one table, for a reader or an AI model to start from;
 * - README.txt and, when given, diagnostics files and the app's profile (app/profile.json).
 *
 * With [only], the record is that one app's: the timeline holds its entries and the raw tables the
 * rows of its UID (which apps sharing the UID share too).
 *
 * Names (apps, kinds of data, actions) are passed in, in the language of the app; codes such as
 * app states stay as recorded and README.txt explains them. CSV files start with a byte order mark
 * so spreadsheets read them as UTF-8.
 */
class LogExport(
    private val store: JiumiStore,
    private val label: (AppKey) -> String,
    /** The resource text for [prefix] + [id] ("cat_", "group_", "act_"), or null. */
    private val name: (prefix: String, id: String) -> String?,
    private val activeOnlyOps: Set<String> = emptySet()
) {
    /** A session with what [Coverage] made of it. */
    class SessionRow(val session: JiumiStore.Session, val coverage: Coverage.Result)

    fun write(
        out: OutputStream,
        from: Long,
        to: Long,
        report: Report,
        sessions: List<SessionRow>,
        readme: String,
        diagnostics: Map<String, ByteArray> = emptyMap(),
        only: AppKey? = null,
        extra: Map<String, ByteArray> = emptyMap(),
        /** Files copied in as they are, such as the app's APKs, by path in the zip. */
        files: Map<String, java.io.File> = emptyMap(),
        /** Lines describing the app, for the summary's profile section. */
        about: List<Pair<String, String>> = emptyList()
    ) {
        val shown = if (only == null) report else Report(report.from, report.groups, report.apps.filter { it.key == only },
            report.attention, report.timeline.filter { it.key == only }, report.groupOf, report.groupIcons, report.routineKinds,
            report.systemSlots.filter { it.key == only })
        val uid = only?.uid
        ZipOutputStream(out).use { zip ->
            fun text(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            fun csv(path: String, header: List<String>, rows: Sequence<List<Any?>>) {
                zip.putNextEntry(ZipEntry(path))
                val writer = zip.bufferedWriter(Charsets.UTF_8)
                writer.write(BOM)
                writer.write(Csv.row(header))
                rows.forEach { writer.write(Csv.row(it)) }
                writer.flush()
                zip.closeEntry()
            }

            text("README.txt", readme)
            text("summary.md", summary(shown, from, to, label, only, about, extra.keys + files.keys))
            csv("timeline.csv", TIMELINE_HEADER, timelineRows(shown, label, name))
            csv("sessions.csv", listOf("id", "start", "end", "covered_minutes", "interruptions", "lost_records", "last_seen"),
                sessions.asSequence().map { s ->
                    listOf(s.session.id, Csv.time(s.session.start), Csv.time(s.session.end), s.coverage.coveredMs / 60_000,
                        s.coverage.interruptions, s.coverage.lostEvents, Csv.time(s.coverage.lastSeen))
                })
            csv("raw/accesses.csv", listOf("time", "time_ms", "end_time", "op", "uid", "package", "attribution", "count", "state",
                "screen_on", "result", "proxied", "source"),
                store.accesses(from, to, uid, activeOnlyOps = activeOnlyOps).asSequence().map { a ->
                    listOf(Csv.time(a.t), a.t, Csv.time(a.end), a.op, a.uid, a.pkg, a.attr, a.count, a.state, a.screen, a.result,
                        a.proxied, a.source)
                })
            csv("raw/calls.csv", listOf("time", "time_ms", "end_time", "uid", "pid", "process", "thread", "interface", "method",
                "count", "state", "screen_on"),
                store.calls(from, to, uid).asSequence().map { c ->
                    listOf(Csv.time(c.t), c.t, Csv.time(c.end), c.uid, c.pid, c.process, c.thread, c.iface, c.method, c.count,
                        c.state, c.screen)
                })
            csv("raw/connections.csv", listOf("time", "time_ms", "end_time", "uid", "protocol", "address", "port", "sockets",
                "state", "screen_on", "sent_bytes", "received_bytes", "sent_in_background_bytes"),
                store.connections(from, to, uid).asSequence().map { c ->
                    listOf(Csv.time(c.t), c.t, Csv.time(c.end), c.uid, c.proto, c.addr, c.port, c.count, c.state, c.screen,
                        c.sent, c.received, c.sentUnattended)
                })
            csv("raw/dns.csv", listOf("time", "time_ms", "end_time", "uid", "domain", "query_type", "answers", "result", "lookups"),
                store.lookups(from, to, uid).asSequence().map { l ->
                    listOf(Csv.time(l.t), l.t, Csv.time(l.end), l.uid, l.domain, l.type, l.answers.joinToString(";").ifEmpty { null },
                        l.rcode, l.count)
                })
            csv("raw/process_starts.csv", listOf("time", "time_ms", "pid", "uid", "process", "reason", "component"),
                store.processStarts(from, to, uid).asSequence().map { p ->
                    listOf(Csv.time(p.t), p.t, p.pid, p.uid, p.process, p.reason, p.component)
                })
            csv("raw/monitor_events.csv", listOf("time", "time_ms", "state", "reason"),
                store.monitorEvents(from, to).asSequence().map { e -> listOf(Csv.time(e.t), e.t, e.state, e.reason) })
            extra.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            // APKs are compressed already: stored as they are, which is quicker and no larger.
            zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
            files.forEach { (path, file) ->
                runCatching { file.inputStream() }.getOrNull()?.use { input ->
                    zip.putNextEntry(ZipEntry(path))
                    input.copyTo(zip)
                    zip.closeEntry()
                }
            }
            zip.setLevel(java.util.zip.Deflater.DEFAULT_COMPRESSION)
            diagnostics.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry("diagnostics/$path"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    companion object {
        private const val BOM = "\uFEFF"

        private fun mdCell(value: Any?): String =
            value?.toString().orEmpty().replace('\r', ' ').replace('\n', ' ').replace("|", "\\|")

        /**
         * Each app's totals over the window as a Markdown table, busiest first, with how the files fit
         * together. Only counts the record holds; it names no app good or bad.
         */
        fun summary(report: Report, from: Long, to: Long, label: (AppKey) -> String, only: AppKey? = null,
                    about: List<Pair<String, String>> = emptyList(), attached: Collection<String> = emptyList()): String = buildString {
            appendLine("# Jiumi record summary")
            appendLine()
            appendLine("- Window: ${Csv.time(from)} – ${Csv.time(to)}")
            if (only != null) appendLine("- App: ${mdCell(label(only))} (${only.pkg ?: "uid ${only.uid}"}, uid ${only.uid}); raw/ holds every row of this UID")
            appendLine("- Apps with records: ${report.apps.size}")
            appendLine()
            appendLine("Counts are what Jiumi recorded on this phone. `accesses` went through; `refused` were denied by the system;")
            appendLine("`background` happened while the app was not in use; `process_starts` are times the system started one of its")
            appendLine("processes (reasons in raw/process_starts.csv); bytes are as the system counted them. Every row behind these")
            appendLine("numbers is in timeline.csv and raw/.")
            appendLine()
            appendLine("| app | package | uid | kind | accesses | calls | refused | background | process_starts | destinations | sent_bytes | received_bytes | kinds_of_data |")
            appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
            report.apps.sortedByDescending { it.accesses + it.calls + it.processStarts }.forEach { a ->
                val cells = listOf(label(a.key), a.key.pkg.orEmpty(), a.key.uid, a.kind.id, a.accesses, a.calls, a.denied, a.background,
                    a.processStarts, a.destinations, a.traffic?.tx ?: "", a.traffic?.rx ?: "",
                    a.categories.joinToString(", ") { report.groupOf[it]?.let { g -> "$g/$it" } ?: it })
                appendLine(cells.joinToString(" | ", "| ", " |") { mdCell(it) })
            }
            if (about.isNotEmpty()) {
                appendLine()
                appendLine("## App profile")
                appendLine()
                about.forEach { (k, v) -> appendLine("- ${mdCell(k)}: ${mdCell(v)}") }
            }
            val records = report.timeline.asSequence().flatMap { e ->
                ((e.item as? TimelineItem.Segment)?.members ?: listOf(e.item)).asSequence()
            }.toList()
            if (only != null) {
                val byKind = records.mapNotNull { item ->
                    when (item) {
                        is TimelineItem.AccessItem -> Triple(item.category, item.access.count, if (item.access.denied) item.access.count else 0)
                        is TimelineItem.CallItem -> Triple(item.category, item.call.count, 0)
                        else -> null
                    }
                }.groupBy { it.first }
                if (byKind.isNotEmpty()) {
                    appendLine()
                    appendLine("## Behavior by kind of data")
                    appendLine()
                    appendLine("| group | kind_of_data | times | refused | first | last |")
                    appendLine("|---|---|---|---|---|---|")
                    val times = records.groupBy { (it as? TimelineItem.AccessItem)?.category ?: (it as? TimelineItem.CallItem)?.category }
                    byKind.entries.sortedByDescending { e -> e.value.sumOf { it.second } }.forEach { (kind, rows) ->
                        val t = times[kind].orEmpty().map { it.t }
                        appendLine("| ${report.groupOf[kind] ?: "-"} | $kind | ${rows.sumOf { it.second }} | ${rows.sumOf { it.third }} | " +
                            "${Csv.time(t.minOrNull() ?: 0) ?: "-"} | ${Csv.time(t.maxOrNull() ?: 0) ?: "-"} |")
                    }
                }
                val nets = records.filterIsInstance<TimelineItem.NetItem>()
                if (nets.isNotEmpty()) {
                    appendLine()
                    appendLine("## Network destinations")
                    appendLine()
                    appendLine("| destination | conversations | sent_bytes | received_bytes | sent_in_background_bytes |")
                    appendLine("|---|---|---|---|---|")
                    nets.groupBy { it.label }.entries.sortedByDescending { e -> e.value.sumOf { it.connection.count } }
                        .take(MAX_SUMMARY_DESTINATIONS).forEach { (dest, list) ->
                            fun sum(f: (JiumiStore.Connection) -> Long?) = list.mapNotNull { f(it.connection) }.takeIf { it.isNotEmpty() }?.sum() ?: ""
                            appendLine("| ${mdCell(dest)} | ${list.sumOf { it.connection.count }} | ${sum { it.sent }} | " +
                                "${sum { it.received }} | ${sum { it.sentUnattended }} |")
                        }
                }
            }
            if (attached.isNotEmpty()) {
                appendLine()
                appendLine("## Files about the app")
                appendLine()
                attached.sorted().forEach { appendLine("- $it") }
            }
            val starts = report.timeline.asSequence().flatMap { e ->
                ((e.item as? TimelineItem.Segment)?.members ?: listOf(e.item)).asSequence().map { e.key to it }
            }.mapNotNull { (key, item) -> (item as? TimelineItem.ProcessItem)?.let { key to it.start } }.toList()
            if (starts.isNotEmpty()) {
                appendLine()
                appendLine("## Process starts by reason")
                appendLine()
                appendLine("| app | reason | component | count |")
                appendLine("|---|---|---|---|")
                starts.groupingBy { (key, s) -> Triple(key, s.reason, s.component) }.eachCount().entries
                    .sortedByDescending { it.value }.take(MAX_SUMMARY_STARTS).forEach { (k, count) ->
                        appendLine("| ${mdCell(label(k.first))} | ${mdCell(k.second.ifEmpty { "-" })} | ${mdCell(k.third.ifEmpty { "-" })} | $count |")
                    }
            }
        }

        private const val MAX_SUMMARY_STARTS = 200
        private const val MAX_SUMMARY_DESTINATIONS = 100
        private const val PROVIDER_PREFIX = "ContentProvider@"

        val TIMELINE_HEADER = listOf(
            "time", "end_time", "time_ms", "app", "package", "uid", "app_kind", "routine_system_work", "record",
            "kind_of_data", "data", "action", "api", "count", "app_state", "screen_on", "refused",
            "destination", "address", "protocol", "port", "sent_bytes", "received_bytes", "sent_in_background_bytes",
            "same_action_calls"
        )

        /** Every record of the timeline, segments opened into their records, newest first. */
        fun timelineRows(report: Report, label: (AppKey) -> String, name: (String, String) -> String?): Sequence<List<Any?>> {
            val kinds = report.apps.associate { it.key to it.kind }
            return report.timeline.asSequence().flatMap { entry ->
                val members = (entry.item as? TimelineItem.Segment)?.members ?: listOf(entry.item)
                members.asSequence().map { item -> timelineRow(entry.key, kinds[entry.key], item, report, label, name) }
            }
        }

        private fun timelineRow(
            key: AppKey, kind: AppKind?, item: TimelineItem, report: Report, label: (AppKey) -> String, name: (String, String) -> String?
        ): List<Any?> {
            val routine = kind?.id in report.routineKinds
            val app = listOf(label(key), key.pkg, key.uid, kind?.id, routine)
            fun data(category: String) = listOf(report.groupOf[category]?.let { name("group_", it) ?: it }, name("cat_", category) ?: category)
            return when (item) {
                is TimelineItem.AccessItem -> with(item.access) {
                    listOf(Csv.time(t), Csv.time(end), t) + app + listOf("access") + data(item.category) + listOf(
                        name("act_", op.removePrefix("android:")), op, count, state, screen, denied,
                        null, null, null, null, null, null, null,
                        item.calls.groupBy { "${it.iface}.${it.method}" }.entries.joinToString(";") { (m, cs) -> "$m×${cs.sumOf { it.count }}" }
                            .ifEmpty { null }
                    )
                }
                is TimelineItem.CallItem -> with(item.call) {
                    listOf(Csv.time(t), Csv.time(end), t) + app + listOf("call") + data(item.category) + listOf(
                        if (iface.startsWith(PROVIDER_PREFIX)) name("op_", method)
                        else name("act_", "${iface.lowercase()}_${method.lowercase()}") ?: name("act_", method.lowercase()),
                        "$iface.$method", count, state, screen, null,
                        null, null, null, null, null, null, null, null
                    )
                }
                is TimelineItem.NetItem -> with(item.connection) {
                    listOf(Csv.time(t), Csv.time(end), t) + app + listOf("network", null, null, null, null, count, state, screen, false,
                        item.label.ifEmpty { null }, addr.ifEmpty { null }, proto, port, sent, received, sentUnattended, null)
                }
                is TimelineItem.ProcessItem -> with(item.start) {
                    listOf(Csv.time(t), Csv.time(t), t) + app + listOf("process_start", null, null, reason, component, 1, null, null,
                        false, null, null, null, null, null, null, null, null)
                }
                is TimelineItem.ActionItem -> with(item.action) {
                    listOf(Csv.time(t), Csv.time(t), t) + app + listOf(
                        if (JiumiStore.PackageEvent.entries.any { it.id == action }) "package_event" else "user_action", null, null, name("manage_done_", action), action, 1,
                        null, null, false, null, null, null, null, null, null, null, null)
                }
                is TimelineItem.Segment -> emptyList()
            }
        }
    }
}
