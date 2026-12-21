// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Report categories, watched operations and traced methods, from assets/rules/access_categories.json. */
class AccessRules(
    val categories: List<Category>,
    val groups: List<Group> = emptyList(),
    /** IContentProvider transaction codes and their operation names. */
    val providerOperations: Map<Int, String> = emptyMap(),
    /** Operations the system also notes when it only checks an app's rights; their refusals say nothing. */
    val checkedOps: Set<String> = emptySet(),
    /** Operations used only while the system marks them active; their plain notes are checks. */
    val activeOnlyOps: Set<String> = emptySet(),
    /** Operations whose notes count as use only beside a traced call of the same category; see [callConfirmedOps]. */
    val callConfirmedOps: Set<String> = emptySet(),
    /** A projection is observed in the projection service, independently of AppOps. */
    val projectionOp: String? = null,
    /** An operation and its companion permission notes, when recorded together. */
    val companionNotes: Map<String, Set<String>> = emptyMap(),
    /** Timestamp tolerance for matching AppOps observations of one use. */
    val noteMatchMs: Long = 0
) {
    data class Category(val id: String, val ops: List<String>, val calls: List<String>, val recordedAs: List<String>,
                        val preferCall: Boolean = false)

    /** Specific request categories retain the method and remove only matched generic observations. */
    val preferredCalls: Set<String> = categories.filter { it.preferCall }.mapTo(HashSet()) { it.id }
    /** [icon] names the group's symbol in the app. */
    data class Group(val id: String, val categories: List<String>, val icon: String = "")

    private val groupByCategory: Map<String, Group> = buildMap {
        for (g in groups) for (c in g.categories) putIfAbsent(c, g)
    }
    private val categoryByOp = categories.flatMap { c -> c.ops.map { it to c.id } }.toMap()
    private val categoryByIfaceMethod: Map<String, Map<String, String>>
    private val wildcardCategoryByIface: Map<String, String>
    private val recordedAsByCategory: Map<String, Set<String>>

    init {
        val exact = HashMap<String, HashMap<String, String>>()
        val wildcard = HashMap<String, String>()
        for (c in categories) {
            for (call in c.calls) {
                val dot = call.lastIndexOf('.')
                if (dot <= 0) continue
                val iface = call.substring(0, dot)
                val method = call.substring(dot + 1)
                if (method == "*") wildcard[iface] = c.id
                else exact.getOrPut(iface) { HashMap() }[method] = c.id
            }
        }
        categoryByIfaceMethod = exact
        wildcardCategoryByIface = wildcard
        val withOps = categories.filter { it.ops.isNotEmpty() }.mapTo(HashSet()) { it.id }
        recordedAsByCategory = categories.associate { own ->
            val candidates = own.recordedAs.ifEmpty { listOf(own.id) }
            own.id to candidates.filterTo(LinkedHashSet()) { it in withOps }
        }
    }

    fun groupOf(category: String): Group? = groupByCategory[category]

    val ops: List<String> = categories.flatMap { it.ops }
    val calls: List<String> = categories.flatMap { it.calls }

    fun categoryOf(op: String): String? = categoryByOp[op]

    fun categoryOfCall(iface: String, method: String): String? =
        categoryByIfaceMethod[iface]?.get(method) ?: wildcardCategoryByIface[iface]

    /**
     * Categories whose AppOps records count as the system having recorded a call of [category];
     * empty when the system has no record that could cover it.
     */
    fun recordedAs(category: String): Set<String> = recordedAsByCategory[category].orEmpty()

    /** Specific requests that can overlap a coarse system count in this category. */
    fun separateRequestsFor(category: String): Set<String> =
        preferredCalls.filterTo(LinkedHashSet()) { category in recordedAs(it) }


    fun monitorConfig(callTracing: Boolean, spoolLimitMb: Int, exclusions: JSONArray): String = JSONObject()
        .put("ops", JSONArray(ops.filterNot { it == projectionOp }))
        .put("projectionOp", projectionOp)
        .put("calls", JSONObject().put("enabled", callTracing).put("methods", JSONArray(calls))
            .put("providerOperations", JSONObject(providerOperations.mapKeys { it.key.toString() })))
        .put("network", JSONObject().put("enabled", true).put("intervalMs", CONNECTION_POLL_MS).put("packets", true))
        .put("exclusions", exclusions)
        .put("spool", JSONObject().put("limitMb", spoolLimitMb))
        .toString()

    companion object {
        /** How often the monitor reads the socket tables; shorter connections may be missed. */
        /** Reading the four socket tables takes a few milliseconds; every 2 s catches far more short connections than 5 s. */
        private const val CONNECTION_POLL_MS = 2_000L

        fun load(context: Context): AccessRules =
            parse(context.assets.open("rules/access_categories.json").bufferedReader().use { it.readText() })

        fun parse(text: String): AccessRules {
            val root = JSONObject(text)
            val list = root.getJSONArray("categories")
            fun JSONObject.strings(key: String) = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val groups = root.optJSONArray("groups") ?: JSONArray()
            val companionNotes = root.optJSONObject("companionNotes")
            return AccessRules(
                (0 until list.length()).map { i ->
                    val item = list.getJSONObject(i)
                    Category(item.getString("id"), item.strings("ops"), item.strings("calls"), item.strings("recordedAs"),
                        item.optBoolean("preferCall"))
                },
                (0 until groups.length()).map { i ->
                    val item = groups.getJSONObject(i)
                    Group(item.getString("id"), item.strings("categories"), item.optString("icon"))
                },
                root.optJSONObject("providerOperations")?.let { o ->
                    o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.getString(k) } }.toMap()
                }.orEmpty(),
                root.strings("checkedOps").toSet(),
                root.strings("activeOnlyOps").toSet(),
                root.strings("callConfirmedOps").toSet(),
                root.optString("projectionOp").takeIf(String::isNotEmpty),
                companionNotes?.keys()?.asSequence()
                    ?.associateWith { companionNotes.strings(it).toSet() }.orEmpty(),
                root.optLong("noteMatchMs").coerceAtLeast(0)
            )
        }
    }
}
