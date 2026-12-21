// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import kotlin.math.abs

/**
 * One action, seen twice: when a method call and a permission record of the same caller fall
 * together, in the call's category or one the rules say records it, the system noted the call it
 * served (getConnectionInfo is noted as a Wi-Fi scan, a contacts query as reading contacts). Such
 * calls are counted once, as the access; each access absorbs at most as many calls as it counts,
 * accesses of the call's own category first, and the rest of a call stays a call of its own.
 */
object Overlap {
    /** Clock slack between the two sources, which bucket their records separately. */
    const val SLACK_MS = 5_000L

    /** An active row's start is the request evidence. Its duration is not another request. */
    fun matches(access: JiumiStore.Access, call: JiumiStore.Call): Boolean {
        val end = when {
            access.source == "active" -> access.t
            else -> maxOf(access.t, access.end)
        }
        val rounding = if (access.source == "system" && access.t % SystemRecord.MINUTE_MS == 0L)
            SystemRecord.MINUTE_MS else 0L
        return call.t <= end + SLACK_MS + rounding && call.end >= access.t - SLACK_MS
    }

    /** [calls] left to count on their own, with what was absorbed taken off; [absorbed] per access. */
    class Result(
        val calls: List<Pair<JiumiStore.Call, String>>,
        val absorbed: Map<JiumiStore.Access, List<JiumiStore.Call>>
    ) {
        /** Count only the observations not already matched to a more specific request. */
        fun unmatchedObservations(row: JiumiStore.Access, specific: (JiumiStore.Call) -> Boolean): Int =
            row.count - absorbed[row].orEmpty().filter(specific).sumOf { it.count }
    }

    fun absorb(
        accesses: List<Pair<JiumiStore.Access, String>>,
        calls: List<Pair<JiumiStore.Call, String>>,
        ownerOf: (JiumiStore.Call) -> String?,
        recordedAs: (category: String) -> Set<String> = { emptySet() }
    ): Result {
        val room = IntArray(accesses.size) { accesses[it].first.count }
        val byKey = accesses.indices.filter { accesses[it].first.pkg != null }.groupBy({ idx ->
            val (access, category) = accesses[idx]
            AppKey(access.uid, access.pkg) to category
        }).mapValues { (_, indices) -> Candidates(indices, accesses) }
        val absorbed = LinkedHashMap<JiumiStore.Access, MutableList<JiumiStore.Call>>()
        val left = ArrayList<Pair<JiumiStore.Call, String>>()
        for (entry in calls.sortedBy { it.first.t }) {
            val (call, category) = entry
            var remaining = call.count
            val key = AppKey(call.uid, ownerOf(call))
            val candidates = (listOf(category) + (recordedAs(category) - category))
                .flatMap { byKey[key to it]?.near(call).orEmpty() }
            for (idx in candidates) {
                if (remaining == 0) break
                val a = accesses[idx].first
                if (!matches(a, call)) continue
                val take = minOf(remaining, room[idx])
                if (take == 0) continue
                room[idx] -= take
                remaining -= take
                absorbed.getOrPut(a) { ArrayList() } += call.copy(count = take)
            }
            if (remaining > 0) left += (if (remaining == call.count) call else call.copy(count = remaining)) to category
        }
        return Result(left, absorbed)
    }

    /**
     * One app's accesses of one category, by start. Only those that can meet a call are looked at:
     * none starting after it ends, none ending (as [matches] reckons) well before it starts.
     */
    private class Candidates(indices: List<Int>, accesses: List<Pair<JiumiStore.Access, String>>) {
        // Positions in the given order, by start: what is returned keeps the given order.
        private val order = indices.indices.sortedBy { accesses[indices[it]].first.t }
        private val sorted = IntArray(order.size) { indices[order[it]] }
        private val alreadyOrdered = order.indices.all { order[it] == it }
        private val starts = LongArray(sorted.size) { accesses[sorted[it]].first.t }
        // The latest end among each prefix; at least as late as [matches] lets any of them reach.
        private val reach = LongArray(sorted.size).also { reach ->
            var latest = Long.MIN_VALUE
            sorted.forEachIndexed { i, idx ->
                val a = accesses[idx].first
                latest = maxOf(latest, a.t, a.end)
                reach[i] = latest
            }
        }

        fun near(call: JiumiStore.Call): List<Int> {
            val from = call.t - SLACK_MS - SystemRecord.MINUTE_MS
            var low = 0
            var high = reach.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (reach[mid] < from) low = mid + 1 else high = mid
            }
            val first = low
            low = first
            high = starts.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (starts[mid] <= call.end + SLACK_MS) low = mid + 1 else high = mid
            }
            if (first >= low) return emptyList()
            if (alreadyOrdered) return List(low - first) { sorted[first + it] }
            return (first until low).sortedBy { order[it] }.map { sorted[it] }
        }
    }

    private data class NoteKey(
        val op: String, val uid: Int, val pkg: String?, val attr: String?,
        val source: String, val state: String?, val screen: Boolean?
    ) {
        constructor(a: JiumiStore.Access) : this(a.op, a.uid, a.pkg, a.attr, a.source, a.state, a.screen)
    }

    /**
     * An active start can account for a note of the same operation. Companion operations can
     * account for notes made together by the same caller. For rounded system times, keep the
     * lower bound in the same slot.
     */
    fun withoutRepeatedNotes(
        rows: List<JiumiStore.Access>, companions: Map<String, Set<String>>, slackMs: Long
    ): List<JiumiStore.Access> {
        val sessionOps = rows.asSequence().filter(::canMatchSession).map { it.op }.toSet()
        val companionOps = sessionOps + companions.values.flatten()
        if (companionOps.isEmpty()) return rows
        val available = IntArray(rows.size) { rows[it].count }
        val notes = rows.indices.filter { i -> rows[i].let { it.op in companionOps && canMatchNote(it) } }
            .groupBy { NoteKey(rows[it]) }.mapValues { (_, indices) -> indices.sortedBy { rows[it].t } }
        for (rowIndex in rows.indices) {
            val row = rows[rowIndex]
            val session = canMatchSession(row)
            val ops = when {
                session -> setOf(row.op)
                canMatchNote(row) -> companions[row.op] ?: continue
                else -> continue
            }
            var remaining = available[rowIndex]
            if (remaining <= 0) continue
            for (op in ops) {
                val key = NoteKey(row).copy(op = op, source = if (session) "live" else row.source)
                val indices = notes[key] ?: continue
                val start = row.t - slackMs
                // Binary search for the first candidate, including ties at the window boundary.
                val first = indices.binarySearch { i -> if (rows[i].t < start) -1 else 1 }.let { -it - 1 }
                for (j in first until indices.size) {
                    val i = indices[j]
                    if (i == rowIndex) continue
                    val candidate = rows[i]
                    if (remaining == 0 || candidate.t > row.t + slackMs) break
                    if (row.source == "system" && row.t != candidate.t &&
                        (row.t % SystemRecord.MINUTE_MS == 0L || candidate.t % SystemRecord.MINUTE_MS == 0L)) continue
                    if (!session && abs(candidate.end - row.end) > slackMs) continue
                    val taken = minOf(remaining, available[i])
                    available[i] -= taken
                    remaining -= taken
                }
            }
        }
        return rows.mapIndexedNotNull { i, row ->
            when (val count = available[i]) {
                0 -> null
                row.count -> row
                else -> row.copy(count = count)
            }
        }
    }

    private fun canMatchNote(row: JiumiStore.Access): Boolean =
        row.allowed && !row.proxied && row.pkg != null &&
            (row.source == "live" || row.source == "system" && row.t == row.end)

    private fun canMatchSession(row: JiumiStore.Access): Boolean =
        row.source == "active" && row.allowed && !row.proxied && row.pkg != null

    /** History has only slot totals. Keep the lower bound when counts could describe the same calls. */
    fun withoutCompanionCounts(rows: List<JiumiStore.OpCount>, companions: Map<String, Set<String>>): List<JiumiStore.OpCount> {
        if (companions.isEmpty()) return rows
        return rows.groupBy { HistoryKey(it.from, it.to, it.uid, it.pkg) }.values.flatMap { slot ->
            val counts = LinkedHashMap<String, JiumiStore.OpCount>()
            for (row in slot) {
                val existing = counts[row.op]
                counts[row.op] = if (existing == null) row else existing.copy(
                    fg = existing.fg + row.fg, bg = existing.bg + row.bg,
                    fgRejected = existing.fgRejected + row.fgRejected,
                    bgRejected = existing.bgRejected + row.bgRejected,
                    durationMs = existing.durationMs + row.durationMs
                )
            }
            for ((op, companionOps) in companions) {
                val primary = counts[op] ?: continue
                var fg = primary.fg
                var bg = primary.bg
                for (other in companionOps) {
                    val companion = counts[other] ?: continue
                    val takenFg = minOf(fg, companion.fg)
                    val takenBg = minOf(bg, companion.bg)
                    counts[other] = companion.copy(fg = companion.fg - takenFg, bg = companion.bg - takenBg)
                    fg -= takenFg
                    bg -= takenBg
                }
            }
            counts.values
        }
    }

    private data class HistoryKey(val from: Long, val to: Long, val uid: Int, val pkg: String)
}
