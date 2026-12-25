package app.mydesk.android

import android.content.Context
import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

// Preserve the original deadline even when a snapshot arrives milliseconds before it.
internal fun alarmDeadline(target: Long, now: Long) = if (target > now) target else now+500L

class ReminderScheduler(val context: Context, val store: NativeStore) {
    private val alarms=context.getSystemService(AlarmManager::class.java)
    private val notifications=context.getSystemService(NotificationManager::class.java)
    private val prefs=context.getSharedPreferences("alarm-state",Context.MODE_PRIVATE)
    private val lock=Mutex()
    private val nextDue=kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    private var reservation: Triple<String,String,Long>?=null
    init {
        DeskNotificationChannels.create(context)
    }
    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(context,1,
        Intent().setClassName(context,"app.mydesk.android.AlarmReceiver").setAction("MYDESK_ALARM")
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun cancelScheduledAlarm() {
        nextDue.value=null
        reservation=null
        alarms.cancel(alarmIntent())
        // Updating a PendingIntent's extras doesn't upgrade an existing token's delivery flags.
        // Retire the old key when upgrading so its ordinary-priority alarm cannot remain queued.
        val legacy=PendingIntent.getBroadcast(context,0,
            Intent().setClassName(context,"app.mydesk.android.AlarmReceiver").setAction("MYDESK_ALARM"),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if(legacy != null) {alarms.cancel(legacy);legacy.cancel()}
    }
    suspend fun apply(reminders: List<Reminder>) = lock.withLock { scheduleLocked(reminders) }

    // Alarm broadcast, websocket and service timer share the same delivery receipt and lock.
    suspend fun reconcile():Int = lock.withLock {
        reconcileLocked()
    }

    suspend fun commit(update:suspend ()->Unit) = lock.withLock {
        persistAndScheduleReminders(update) {reconcileLocked()}
    }

    private suspend fun reconcileLocked():Int {
        val current=store.visible()
        val now=Instant.now()
        var count=0
        for (item in current) {
            if (!Instant.parse(item.remindAt).isAfter(now) && deliverLocked(item,item.revision)) count++
        }
        scheduleLocked(current)
        return count
    }

    suspend fun followDeadlines() {
        reconcile()
        nextDue.collectLatest { target ->
            if(target==null) return@collectLatest
            delay((target-System.currentTimeMillis()).coerceAtLeast(0))
            reconcile()
        }
    }

    private suspend fun scheduleLocked(reminders:List<Reminder>) {
        prefs.all.keys.filter { it.startsWith("shown:") }.forEach { key ->
            val id=key.removePrefix("shown:")
            if (reminders.none { it.id == id && it.revision == prefs.getString(key,"") }) {
                notifications.cancel(id,1); prefs.edit().remove(key).apply()
            }
        }
        val now=Instant.now()
        val undelivered=reminders.mapNotNull {
            val current=currentOccurrence(it,now)
            current.nextAlert(store.delivered(current.id),now)?.let { time -> current.copy(remindAt=time.toString()) }
        }
        if (!notifications.areNotificationsEnabled() || notifications.getNotificationChannel("reminders")?.importance == NotificationManager.IMPORTANCE_NONE || (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) {cancelScheduledAlarm();return}
        val next=undelivered.minByOrNull { Instant.parse(it.remindAt) } ?: run {cancelScheduledAlarm();return}
        val whenMillis=alarmDeadline(Instant.parse(next.remindAt).toEpochMilli(),System.currentTimeMillis())
        val key=Triple(next.id,next.revision,whenMillis)
        val exact=Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        // Only reuse a future reservation that the system still reports. Recreate after
        // process restart, delivery, permission changes or removal by the system.
        if(exact && reservation==key && alarms.nextAlarmClock?.triggerTime==whenMillis) return
        cancelScheduledAlarm()
        nextDue.value=whenMillis
        if (exact) {
            // User-chosen deadlines are visible alarm reservations. Android treats these
            // as wake-up alarms instead of deferrable ordinary background work.
            val show=PendingIntent.getActivity(context,0,
                Intent().setClassName(context,"app.mydesk.android.MainActivity")
                    .setData(Uri.parse("mydesk://reminder/${next.id}"))
                    .putExtra("reminder_id",next.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(whenMillis,show),alarmIntent())
            reservation=key
            // AlarmClockInfo reports the requested time, not OEM-adjusted execution time.
            ReminderDiagnostics.event("scheduled","mode=alarm_clock requested_ms=$whenMillis reported_request_ms=${runCatching {alarms.nextAlarmClock?.triggerTime}.getOrNull()} actual_dispatch_ms=unknown")
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,whenMillis,alarmIntent())
            ReminderDiagnostics.event("scheduled","mode=inexact target_ms=$whenMillis foreground=true")
        }
    }
    suspend fun deliver(id: String, revision: String): Boolean = lock.withLock {
        val reminder=store.visible().firstOrNull { it.id == id } ?: return@withLock false
        deliverLocked(reminder,revision)
    }
    private suspend fun deliverLocked(reminder:Reminder,revision:String):Boolean {
        val id=reminder.id
        val now=Instant.now()
        if (!DeliveryPolicy.shouldDisplay(reminder,revision,store.delivered(id),now)) {
            ReminderDiagnostics.event("display_skipped","reason=not_due_or_already_delivered")
            return false
        }
        if (!notifications.areNotificationsEnabled() || notifications.getNotificationChannel("reminders")?.importance == NotificationManager.IMPORTANCE_NONE || (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return false
        val open=PendingIntent.getActivity(context,0,Intent().setClassName(context,"app.mydesk.android.MainActivity")
            .setData(Uri.parse("mydesk://reminder/$id")).putExtra("reminder_id",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(name: String,minutes: Int=10,choices: Boolean=false)=PendingIntent.getBroadcast(context,0,
            Intent().setClassName(context,"app.mydesk.android.NotificationActionReceiver").setData(Uri.parse("mydesk://action/$id/$revision/$name/$minutes"))
                .putExtra("id",id).putExtra("revision",revision).putExtra("action",name).putExtra("minutes",minutes).putExtra("choose_snooze",choices),
            PendingIntent.FLAG_UPDATE_CURRENT or if(choices) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        val snoozeInput=RemoteInput.Builder(NotificationInput.SNOOZE_KEY).setLabel("延后多久？")
            .setChoices(arrayOf("10 分钟","30 分钟","60 分钟")).setAllowFreeFormInput(false).build()
        val builder=Notification.Builder(context,"reminders").setSmallIcon(R.drawable.ic_notification).setContentTitle(reminder.title)
            .setContentText("到提醒时间了 · 打开 MyDesk 查看或延后").setContentIntent(open).setAutoCancel(false).setOnlyAlertOnce(reminder.nagMinutes==0)
            .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setStyle(Notification.BigTextStyle().bigText("到提醒时间了。可以完成，或选择延后 10 / 30 / 60 分钟。"))
            .addAction(Notification.Action.Builder(null,"完成",action("complete")).build())
            .addAction(Notification.Action.Builder(null,"延后…",action("snooze",choices=true)).addRemoteInput(snoozeInput).build())
        if(reminder.nagMinutes>0) {
            builder.addAction(Notification.Action.Builder(null,"停止重复",action("stop_nag")).build())
            builder.setContentText("每 ${reminder.nagMinutes} 分钟提醒，直到完成")
        } else builder.addAction(Notification.Action.Builder(null,"打开",open).build())
        val notice=builder.build()
        if(prefs.getString("shown:$id",null)?.let {it!=revision}==true) notifications.cancel(id,1)
        notifications.notify(id,1,notice)
        ReminderDiagnostics.event("notify_requested")
        prefs.edit().putString("shown:$id",revision).apply()
        store.markDelivered(id,reminder.alertKey(now))
        return true
    }
    suspend fun cancelAll()=lock.withLock {
        cancelScheduledAlarm(); notifications.cancelAll(); prefs.edit().clear().apply()
    }
}
