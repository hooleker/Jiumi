// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import org.json.JSONObject

internal typealias Restriction = com.ybblab.jiumi.probe.Restriction
internal typealias RestrictionState = com.ybblab.jiumi.probe.RestrictionState

internal data class RestrictionSnapshot(
    val items: Map<Restriction, RestrictionState>,
    val restorable: Set<Restriction>,
    val background: JSONObject?,
    val key: AppKey,
    val installedAt: Long,
    val batch: String
) {
    fun permits(item: Restriction, restore: Boolean) = installedAt > 0 &&
        if (restore) item in restorable else items[item] == RestrictionState.AVAILABLE

    companion object {
        fun read(key: AppKey, result: JSONObject?): RestrictionSnapshot {
            val installedAt = result?.optLong("installedAt") ?: 0L
            val batch = result?.optString("batch").orEmpty()
            val items = Restriction.entries.associateWith { item ->
                val value = result?.optString(item.name)
                RestrictionState.entries.find { it.name == value } ?: RestrictionState.UNKNOWN
            }
            val owned = result?.optJSONArray("restorable")
            val restorable = if (owned == null || batch.isBlank() || installedAt <= 0) emptySet() else
                (0 until owned.length()).mapNotNullTo(linkedSetOf()) { i ->
                    Restriction.entries.find { it.name == owned.optString(i) && items[it] == RestrictionState.RESTRICTED }
                }
            return RestrictionSnapshot(items, restorable, result?.optJSONObject("background"), key, installedAt, batch)
        }
    }
}

internal data class RestrictionResult(val snapshot: RestrictionSnapshot, val failed: Set<Restriction>)

/** Check both the per-item acknowledgement and the current state of the same installation. */
internal fun RestrictionSnapshot.confirms(
    item: Restriction, before: RestrictionSnapshot, batchId: String, restore: Boolean
): Boolean {
    if (key != before.key || installedAt != before.installedAt || !before.permits(item, restore)) return false
    return if (restore) item !in restorable && items[item] == RestrictionState.AVAILABLE
    else batch == batchId && item in restorable
}
