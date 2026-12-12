package app.mydesk.android

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.*

@OptIn(ExperimentalSerializationApi::class)
@Serializable data class ReminderRepeat(
    val days: List<Int>,val hour: Int,val minute: Int,val timezone: String,val seed: String="",
    @SerialName("day_of_month") @EncodeDefault(EncodeDefault.Mode.NEVER) val dayOfMonth:Int?=null
) {
    fun next(after:Instant):Instant = occurrence(after,forward=true)
    internal fun latest(now:Instant):Instant = occurrence(now,forward=false)

    private fun occurrence(pivot:Instant,forward:Boolean):Instant {
        val zone=ZoneId.of(timezone)
        val date=pivot.atZone(zone).toLocalDate()
        // Cover a skipped wall time in a DST gap. Always use the first occurrence during an overlap.
        val horizon=if(dayOfMonth!=null) 64L else 15L
        for(offset in 0L..horizon) {
            val day=date.plusDays(if(forward) offset else -offset)
            if(dayOfMonth!=null) {
                if(day.dayOfMonth!=minOf(dayOfMonth,day.lengthOfMonth())) continue
            } else if(day.dayOfWeek.value !in days) continue
            val local=day.atTime(hour,minute)
            val offsets=zone.rules.getValidOffsets(local)
            if(offsets.isEmpty()) continue
            val candidate=local.toInstant(offsets.first())
            if(if(forward) candidate>pivot else candidate<=pivot) return candidate
        }
        error("无法计算重复提醒时间")
    }
    fun revision(at: Instant)="${seed}_${at.epochSecond}"
    fun label(): String=if(dayOfMonth!=null) "每月 $dayOfMonth 日" else when(days.sorted()) {
        (1..7).toList()->"每天"
        (1..5).toList()->"周一至周五"
        listOf(6,7)->"周末"
        else->"每周"+days.sorted().joinToString("、") {listOf("一","二","三","四","五","六","日")[it-1]}
    }
}

internal fun nextReminderMinute(now: Instant,zone: ZoneId)=now.atZone(zone).plusMinutes(1).withSecond(0).withNano(0)

/** Project the latest occurrence from a cached rule even when the phone is offline. */
internal fun currentOccurrence(reminder: Reminder,now: Instant): Reminder {
    val repeat=reminder.repeat ?: return reminder
    if(reminder.status !in setOf("pending","snoozed")) return reminder
    val scheduled=Instant.parse(reminder.scheduledAt ?: reminder.remindAt)
    if(scheduled>=now) return reminder
    val latest=repeat.latest(now)
    if(latest<=scheduled) return reminder
    return reminder.copy(remindAt=latest.toString(),scheduledAt=latest.toString(),status="pending",revision=repeat.revision(latest))
}

internal fun followingOccurrence(reminder: Reminder,after: Instant): Reminder {
    val repeat=checkNotNull(reminder.repeat)
    val whenNext=repeat.next(maxOf(after,Instant.parse(reminder.scheduledAt ?: reminder.remindAt)))
    return reminder.copy(remindAt=whenNext.toString(),scheduledAt=whenNext.toString(),status="pending",revision=repeat.revision(whenNext))
}

internal fun reminderDraftTime(selected: LocalDateTime,manual: Boolean,now: Instant,zone: ZoneId): LocalDateTime =
    if(manual) selected else nextReminderMinute(now,zone).toLocalDateTime()
