package com.jarvis.assistant.pro

import java.util.UUID

/** One saved occurrence. A notification and a direct launch share the same ticket. */
internal object ScheduleDelivery {
    const val PENDING = "pending"
    data class Fire(val due: ScheduledItem, val next: ScheduledItem?)

    fun ticket(item: ScheduledItem): ScheduledItem =
        item.copy(id = "due.${item.id}.${UUID.randomUUID()}", type = PENDING, repeat = "none")

    // A rejected handoff stays available for a deliberate retry. Old intents must stay spent.
    fun retry(item: ScheduledItem): ScheduledItem {
        require(item.type == PENDING)
        return item.copy(id = item.id.substringBeforeLast('.') + "." + UUID.randomUUID())
    }

    fun belongsTo(item: ScheduledItem, id: String) =
        item.type == PENDING && item.id.startsWith("due.$id.")

    /** Called under the store lock. A late/duplicate broadcast cannot advance a future repeat. */
    fun fire(items: MutableList<ScheduledItem>, id: String, expected: Long?, now: Long): Fire? {
        val item = items.singleOrNull { it.id == id } ?: return null
        if (item.type == PENDING || item.atMillis > now || (expected != null && expected != item.atMillis)) return null
        val next = if (item.repeat == "none") null
            else item.copy(atMillis = ScheduleManager.nextOccurrence(item, now))
        items.remove(item)
        if (next != null) items.add(next)
        val due = if (item.type == "task") ticket(item).also { items.add(it) } else item
        return Fire(due, next)
    }

    fun claim(items: MutableList<ScheduledItem>, id: String): ScheduledItem? {
        val item = items.singleOrNull { it.type == PENDING && it.id == id } ?: return null
        items.remove(item)
        return item
    }
}
