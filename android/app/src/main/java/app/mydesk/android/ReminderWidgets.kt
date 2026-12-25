package app.mydesk.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object ReminderWidgets {
    val kinds=listOf(ReminderMini::class.java,ReminderWide::class.java,ReminderLarge::class.java)
    private val lock=Mutex()
    fun observe(graph:AppGraph) {
        graph.scope.launch {
            val minutes=flow {
                while(true) {
                    emit(System.currentTimeMillis()/60000)
                    kotlinx.coroutines.delay(60000-System.currentTimeMillis()%60000)
                }
            }
            combine(graph.state.filter {it.ready}.map {
                listOf(it.authenticated,it.theme,it.reminders,it.snapshot?.text("timezone"))
            }.distinctUntilChanged(),minutes) {_,_->Unit}.collect {refresh(graph)}
        }
    }

    suspend fun refresh(graph:AppGraph)=lock.withLock {
        val context=graph.context
        val manager=AppWidgetManager.getInstance(context)
        val ids=kinds.associateWith {manager.getAppWidgetIds(ComponentName(context,it))}
        if(ids.values.all {it.isEmpty()})return@withLock
        val current=graph.store.visible()
        val state=graph.state.value
        for((kind,targets) in ids) if(targets.isNotEmpty()) {
            manager.updateAppWidget(targets,views(context,kind,state.copy(reminders=current),Instant.now()))
        }
    }

    internal fun views(context:Context,kind:Class<*>,state:HomeState,now:Instant):RemoteViews {
        val small=kind==ReminderMini::class.java
        val large=kind==ReminderLarge::class.java
        val zone=state.snapshot?.text("timezone","Asia/Shanghai") ?: "Asia/Shanghai"
        val tz=ZoneId.of(zone)
        val dark=state.theme=="dark" || (state.theme=="system" &&
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
        val colors=deskColors(dark)
        val ink=colors.onSurface.toArgb()
        val accent=colors.tertiary.toArgb()
        val signed=state.ready && state.authenticated
        val items=state.reminders.filter {signed && it.status in setOf("pending","snoozed")}.sortedBy {Instant.parse(it.remindAt)}
        val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun open(target:String,item:Reminder?=null):PendingIntent {
            val intent=Intent(context,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setData(Uri.parse("mydesk://widget/$target/${item?.id.orEmpty()}"))
            if(item==null)intent.action="app.mydesk.android.desktop."+target
            else intent.putExtra("reminder_id",item.id).putExtra("edit_time",target=="edit")
            return PendingIntent.getActivity(context,0,intent,flags)
        }
        val widget=RemoteViews(context.packageName,R.layout.reminder_widget)
        widget.setInt(R.id.rw_background,"setColorFilter",colors.surface.toArgb())
        widget.setTextViewText(R.id.rw_title,if(small||items.isEmpty())"我的提醒" else "我的提醒  ·  "+items.size)
        widget.setTextColor(R.id.rw_title,accent)
        widget.setTextColor(R.id.rw_add,accent)
        widget.setOnClickPendingIntent(R.id.rw_title,open("reminders"))
        widget.setOnClickPendingIntent(R.id.rw_add,open("new_reminder"))
        widget.removeAllViews(R.id.rw_rows)
        fun heading(day:String) {
            widget.addView(R.id.rw_rows,RemoteViews(context.packageName,R.layout.reminder_widget_day).apply {
                setTextViewText(R.id.rw_day,day)
                setTextColor(R.id.rw_day,colors.onSurfaceVariant.toArgb())
                setOnClickPendingIntent(R.id.rw_day,open("reminders"))
            })
        }
        if(items.isEmpty())heading(if(signed)"暂无安排" else "请登录 MyDesk")
        var previous=""
        var slots=if(large)8 else 3
        for(item in items) {
            val at=Instant.parse(item.remindAt)
            val day=dayLabel(at,zone,now)
            if(large && day!=previous) {
                if(slots<2)break
                heading(day+"  ·  "+items.count {reminderGroup(it,zone,now)==day}+" 项")
                previous=day
                slots--
            }
            if(slots--<=0)break
            val prefix=when {
                large || day=="今天" -> ""
                day=="明天" -> if(small)"明 " else "明天 "
                else -> at.atZone(tz).format(DateTimeFormatter.ofPattern("M/d"))+" "
            }
            val time=prefix+at.atZone(tz).format(DateTimeFormatter.ofPattern("HH:mm"))
            val color=when {
                at<=now -> colors.error.toArgb()
                at<=now.plusSeconds(1800) -> if(dark)0xFFF4BA71.toInt() else 0xFFA25718.toInt()
                else -> ink
            }
            val done=Intent(context,NotificationActionReceiver::class.java)
                .setData(Uri.parse("mydesk://widget/complete/${item.id}/${item.revision}"))
                .putExtra("id",item.id).putExtra("revision",item.revision).putExtra("action","complete")
            widget.addView(R.id.rw_rows,RemoteViews(context.packageName,R.layout.reminder_widget_row).apply {
                setTextViewText(R.id.rw_time,time)
                setTextColor(R.id.rw_time,color)
                setTextViewText(R.id.rw_text,(if(item.repeat!=null&&!small)"↻  " else "")+preview(item.title))
                setTextColor(R.id.rw_text,ink)
                setTextColor(R.id.rw_done,accent)
                setViewVisibility(R.id.rw_done,if(small)View.GONE else View.VISIBLE)
                if(small)for(id in listOf(R.id.rw_time,R.id.rw_text))setTextViewTextSize(id,TypedValue.COMPLEX_UNIT_SP,11f)
                setContentDescription(R.id.rw_done,"完成 "+preview(item.title))
                setOnClickPendingIntent(R.id.rw_time,open("edit",item))
                setOnClickPendingIntent(R.id.rw_text,open("detail",item))
                setOnClickPendingIntent(R.id.rw_done,PendingIntent.getBroadcast(context,0,done,flags))
            })
        }
        return widget
    }
}

open class ReminderProvider:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        val pending=goAsync()
        context.graph.scope.launch {
            try {
                val graph=context.graph
                graph.ready.await()
                ReminderWidgets.refresh(graph)
                if(graph.state.value.authenticated)graph.requestSync()
            } finally {pending?.finish()}
        }
    }
}
class ReminderMini:ReminderProvider()
class ReminderWide:ReminderProvider()
class ReminderLarge:ReminderProvider()
