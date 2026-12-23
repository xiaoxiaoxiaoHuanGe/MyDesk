package app.mydesk.android

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.net.URI
import kotlinx.serialization.json.*

@Serializable
data class Reminder(val id: String, val title: String, @SerialName("remind_at") val remindAt: String,
                    val status: String, val revision: String,val repeat: ReminderRepeat?=null,
                    @SerialName("scheduled_at") val scheduledAt: String?=null,
                    @SerialName("nag_minutes") val nagMinutes:Int=0)

@Serializable
data class PendingAction(val operationId: String, val reminderId: String, val revision: String,
                         val action: String, val minutes: Int, val occurredAt: String)

object ReminderPolicy {
    fun project(reminder: Reminder, action: PendingAction): Reminder {
        if (reminder.id != action.reminderId || reminder.revision != action.revision) return reminder
        return when (action.action) {
            "snooze" -> reminder.copy(remindAt=Instant.parse(action.occurredAt).plusSeconds(action.minutes * 60L).toString(), status="snoozed", revision="local:${action.operationId}")
            "complete" -> if(reminder.repeat!=null) followingOccurrence(reminder,Instant.parse(action.occurredAt)).copy(revision="local:${action.operationId}") else reminder.copy(status="completed", revision="local:${action.operationId}")
            "pause" -> reminder.copy(status="paused",revision="local:${action.operationId}")
            "resume" -> reminder.repeat?.let {rule->val at=rule.next(Instant.parse(action.occurredAt));reminder.copy(status="pending",remindAt=at.toString(),scheduledAt=at.toString(),revision="local:${action.operationId}")} ?: reminder
            "stop_nag" -> reminder.copy(nagMinutes=0)
            "cancel" -> reminder.copy(status="cancelled", revision="local:${action.operationId}")
            else -> error("无效提醒操作")
        }
    }
    fun visible(reminders: List<Reminder>, actions: List<PendingAction>,now: Instant=Instant.now()): List<Reminder> = reminders.map { r ->
        // Apply queued actions before rolling forward so offline pause/cancel remains effective.
        currentOccurrence(actions.fold(r) { current, a -> project(current, a) },now)
    }.filter { it.status in setOf("pending", "snoozed","paused") }.sortedBy { Instant.parse(it.remindAt) }
    fun acknowledge(actions: List<PendingAction>, operationId: String, revision: String): List<PendingAction> =
        actions.filterNot { it.operationId == operationId }.map { if (it.revision == "local:$operationId") it.copy(revision=revision) else it }
    fun conflict(actions: List<PendingAction>, reminderId: String): List<PendingAction> = actions.filterNot { it.reminderId == reminderId }
}

internal fun Reminder.slot(now:Instant):Long {
    if(nagMinutes !in 1..1440) return 0
    return (now.epochSecond-Instant.parse(remindAt).epochSecond).coerceAtLeast(0)/(nagMinutes*60L)
}
internal fun Reminder.alertKey(now:Instant):String = slot(now).let { if(it==0L) revision else "$revision#$it" }
internal fun Reminder.nextAlert(receipt:String?,now:Instant):Instant? {
    if(status!="pending" && status!="snoozed") return null
    val start=Instant.parse(remindAt)
    if(nagMinutes in 1..1440) {
        val tick=slot(now)
        val next=start.plusSeconds((tick+if(receipt==alertKey(now))1 else 0)*nagMinutes*60)
        return if(repeat==null) next else minOf(next,Instant.parse(followingOccurrence(this,now).remindAt))
    }
    if(receipt!=revision && receipt?.startsWith("$revision#")!=true) return start
    return repeat?.let {Instant.parse(followingOccurrence(this,now).remindAt)}
}

object DeliveryPolicy {
    fun shouldDisplay(reminder: Reminder, revision: String, delivered: String?, now: Instant): Boolean =
        reminder.status in setOf("pending", "snoozed") && reminder.revision == revision && reminder.nextAlert(delivered,now)?.let {it<=now}==true
}

object InputRules {
    fun deviceName(text: String): String {
        require(text.length <= 80 && text.none {it.isISOControl()} && text.isNotBlank()) {"设备名称需要 1–80 个字符，且不能包含换行或控制字符"}
        return text.trim()
    }
    fun steps(text: String): Int {
        require(text.matches(Regex("[0-9]{1,6}"))) { "请输入 0–30000 的整数" }
        return text.toInt().also { require(it <= 30000) { "步数不能超过 30000" } }
    }
    fun server(text: String): String {
        val value=text.trim().trimEnd('/')
        val uri=URI(value)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.path.isNullOrEmpty() && uri.query == null && uri.fragment == null) { "请输入不带路径的 HTTPS 服务器地址" }
        return value
    }
}

val deskJson = Json { ignoreUnknownKeys=true; encodeDefaults=true }
fun JsonObject.text(key: String, fallback: String = "—") = (this[key] as? JsonPrimitive)?.contentOrNull ?: fallback
fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: buildJsonObject { }
fun JsonObject.rows(key: String) = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
