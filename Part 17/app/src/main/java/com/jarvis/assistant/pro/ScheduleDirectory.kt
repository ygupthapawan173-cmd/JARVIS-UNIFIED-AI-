package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.routine.Routine
import com.jarvis.assistant.routine.RoutineStore
import com.jarvis.assistant.routine.RoutineTiming

internal object ScheduleDirectory {
    data class Entry(val item: ScheduledItem, val routine: Routine? = null)
    private var lastListing = emptyList<Entry>()

    internal fun merge(items: List<ScheduledItem>, routines: List<Routine>, now: Long): List<Entry> {
        val reminders = routines.mapNotNull { r ->
            val time = RoutineTiming.nextReminder(r, now) ?: return@mapNotNull null
            val repeat = when {
                r.id.startsWith("once_") -> "none"
                r.everyMin > 0 -> "routine every ${r.everyMin} min"
                else -> "routine"
            }
            Entry(ScheduledItem(r.id, "reminder", r.message.ifBlank { r.name }, time, repeat), r)
        }
        return (items.map { Entry(it) } + reminders).sortedWith(
            compareBy<Entry> { it.item.atMillis }.thenBy { it.routine != null }.thenBy { it.item.id })
    }

    fun list(c: Context) = merge(ScheduleStore.load(c), RoutineStore.load(c), System.currentTimeMillis())

    @Synchronized fun voiceList(c: Context): List<Entry> {
        lastListing = list(c)
        return lastListing
    }

    @Synchronized fun cancelNumber(c: Context, number: Int): Boolean {
        if (number !in 1..lastListing.size) return false
        val entry = lastListing[number - 1]
        if (list(c).getOrNull(number - 1) != entry) return false
        return cancel(c, entry)
    }

    @Synchronized fun cancel(c: Context, entry: Entry): Boolean {
        val id = entry.item.id
        if (entry.routine != null) {
            synchronized(RoutineStore) {
                if (RoutineStore.load(c).none { it == entry.routine }) return false
                RoutineStore.remove(c, id)
            }
        } else {
            synchronized(ScheduleStore) {
                if (ScheduleStore.find(c, id) != entry.item) return false
                ScheduleManager.cancel(c, id)
            }
        }
        lastListing = emptyList()
        return true
    }
}
