package app.mydesk.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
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
                listOf(it.authenticated,it.style,it.theme,it.reminders,it.snapshot?.text("timezone"))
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
            val shown=state.copy(reminders=current)
            val now=Instant.now()
            if(kind!=ReminderMini::class.java)manager.updateAppWidget(targets,views(context,kind,shown,now))
            else for(id in targets){
                val options=manager.getAppWidgetOptions(id)
                val landscape=context.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val width=options.getInt(if(landscape)AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,110)
                val height=options.getInt(if(landscape)AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,118)
                manager.updateAppWidget(id,views(context,kind,shown,now,height,width))
            }
        }
    }

    internal fun views(context:Context,kind:Class<*>,state:HomeState,now:Instant,miniHeight:Int=118,miniWidth:Int=110):RemoteViews {
        val small=kind==ReminderMini::class.java
        val large=kind==ReminderLarge::class.java
        val zone=state.snapshot?.text("timezone","Asia/Shanghai") ?: "Asia/Shanghai"
        val tz=ZoneId.of(zone)
        val layered=state.style!=DeskStyle.PAPER
        val dark=context.widgetNight(state.theme)
        val colors=styleColors(state.style,dark)
        val ink=colors.onSurface.toArgb()
        val accent=(if(layered) colors.primary else colors.tertiary).toArgb()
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
        val widget=RemoteViews(context.packageName,if(layered) R.layout.harbor_widget_reminder else R.layout.reminder_widget)
        widget.setInt(R.id.rw_background,"setColorFilter",colors.surface.toArgb())
        val capacity=if(miniHeight>=166)3 else 2
        widget.setTextViewText(R.id.rw_title,when {
            small && miniWidth>=142 && items.size>capacity->"提醒 · "+items.size
            small->"提醒"
            items.isEmpty()->"我的提醒"
            else->"我的提醒  ·  "+items.size
        })
        widget.setTextColor(R.id.rw_title,accent)
        if(small)widget.setContentDescription(R.id.rw_title,if(signed)"查看全部提醒，共 "+items.size+" 项" else "提醒")
        if(layered) {
            widget.layeredArt(state.style,dark,when {
                small -> R.drawable.harbor_widget_reminder_mini
                large -> R.drawable.harbor_widget_reminder_large
                else -> R.drawable.harbor_widget_reminder_wide
            },PrismArt.REMINDER,PrismArt.TIME)
            if(small) widget.compactHarborPadding(context,R.id.harbor_reminder_body)
            widget.setInt(R.id.rw_add,"setColorFilter",accent)
            widget.setOnClickPendingIntent(R.id.harbor_emblem,open("reminders"))
        } else {
            widget.paperArtwork(dark,when {
                small->R.drawable.paper_widget_reminder_mini
                large->R.drawable.paper_widget_reminder_large
                else->R.drawable.paper_widget_reminder_wide
            })
            if(small) widget.paperReminderMargins(context)
            widget.setInt(R.id.rw_add,"setColorFilter",accent)
            widget.setOnClickPendingIntent(R.id.paper_stamp,open("reminders"))
        }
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
        var slots=if(large)8 else if(small)capacity else 3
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
                small || large || day=="今天" -> ""
                day=="明天" -> "明天 "
                else -> at.atZone(tz).format(DateTimeFormatter.ofPattern("M/d"))+" "
            }
            val time=prefix+at.atZone(tz).format(DateTimeFormatter.ofPattern("HH:mm"))
            val color=when {
                at<=now -> colors.error.toArgb()
                at<=now.plusSeconds(1800) -> colors.tertiary.toArgb()
                else -> ink
            }
            if(small) {
                val date=if(day=="今天"||day=="明天")day else at.atZone(tz).format(DateTimeFormatter.ofPattern("M/d"))
                val label=preview(item.title)
                val edit=open("edit",item)
                widget.addView(R.id.rw_rows,RemoteViews(context.packageName,R.layout.reminder_widget_mini_row).apply {
                    setViewVisibility(R.id.rw_divider,if(slots==capacity-1)View.INVISIBLE else View.VISIBLE)
                    setInt(R.id.rw_divider,"setBackgroundColor",colors.outlineVariant.toArgb())
                    setTextViewText(R.id.rw_time,time)
                    setTextColor(R.id.rw_time,if(at<=now)colors.error.toArgb() else accent)
                    setTextViewText(R.id.rw_day,date)
                    setTextColor(R.id.rw_day,if(at<=now)colors.error.toArgb() else colors.onSurfaceVariant.toArgb())
                    setTextViewText(R.id.rw_text,label)
                    setTextColor(R.id.rw_text,ink)
                    setContentDescription(R.id.rw_time,"修改时间 · $day $time")
                    setContentDescription(R.id.rw_text,"查看提醒 · $label")
                    setOnClickPendingIntent(R.id.rw_time,edit)
                    setOnClickPendingIntent(R.id.rw_day,edit)
                    setOnClickPendingIntent(R.id.rw_text,open("detail",item))
                })
                continue
            }
            val done=Intent(context,NotificationActionReceiver::class.java)
                .setData(Uri.parse("mydesk://widget/complete/${item.id}/${item.revision}"))
                .putExtra("id",item.id).putExtra("revision",item.revision).putExtra("action","complete")
            widget.addView(R.id.rw_rows,RemoteViews(context.packageName,if(layered) R.layout.harbor_widget_reminder_row else R.layout.reminder_widget_row).apply {
                if(layered) {
                    setInt(R.id.harbor_tick,"setBackgroundColor",if(color==ink) accent else color)
                } else {
                    setInt(R.id.paper_tick,"setBackgroundColor",if(color==ink) colors.outline.toArgb() else color)
                }
                setTextViewText(R.id.rw_time,time)
                setTextColor(R.id.rw_time,color)
                setTextViewText(R.id.rw_text,(if(item.repeat!=null)"↻  " else "")+preview(item.title))
                setTextColor(R.id.rw_text,ink)
                setTextColor(R.id.rw_done,accent)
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
class ReminderMini:ReminderProvider() {
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:android.os.Bundle) {
        val token=goAsync()
        context.graph.scope.launch {
            try {context.graph.ready.await();ReminderWidgets.refresh(context.graph)}
            finally {token?.finish()}
        }
    }
}
class ReminderWide:ReminderProvider()
class ReminderLarge:ReminderProvider()
