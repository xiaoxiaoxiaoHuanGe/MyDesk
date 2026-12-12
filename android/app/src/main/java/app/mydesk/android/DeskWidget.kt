package app.mydesk.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DESKTOP_PREFIX="app.mydesk.android.desktop."
private const val REFRESH_ACTION="app.mydesk.android.REFRESH_WIDGET"
private const val REFRESH_WORK="mydesk-home-widget"
private val destinations=setOf("home","pending","mail","notice","ip","voice","steps","new_reminder")

/** Launcher intents can only select a page. They never carry a command, recipient, or payload. */
internal fun desktopAction(intent:Intent):String? {
    val value=intent.action ?: return null
    if(!value.startsWith(DESKTOP_PREFIX)) return null
    return value.removePrefix(DESKTOP_PREFIX).takeIf {it in destinations}
}

internal data class WidgetSummary(
    val skin:String, val theme:String, val authenticated:Boolean,
    val quote:String, val credit:String="", val pending:String="—",
    val mail:String="—", val notices:String="—"
)

internal fun widgetSummary(state:HomeState,now:Instant):WidgetSummary {
    if(!state.ready || !state.authenticated) {
        return WidgetSummary(state.skin,state.theme,false,"请登录 MyDesk")
    }
    val snapshot=state.snapshot ?: return WidgetSummary(state.skin,state.theme,true,"等待工作台同步")
    val quote=snapshot.obj("daily_quote")
    val due=state.reminders.filter {reminder->
        reminder.status in setOf("pending","snoozed") &&
            runCatching {Instant.parse(reminder.remindAt)<=now}.getOrDefault(false)
    }.mapTo(mutableSetOf()) {it.id}
    val pending=snapshot.rows("attention").count {
        !state.acknowledging(it.text("ack_token","")) && (it.text("kind")!="reminder" || it.text("id") in due)
    }
    val mail=snapshot.obj("feeds").obj("mail").obj("data")
    val accounts=mail.rows("accounts")
    val visible=accounts.flatMap {it.rows("items")}.ifEmpty {mail.rows("items")}
    val unavailable=mail.isEmpty() || mail.text("error","").isNotBlank() ||
        (accounts.isNotEmpty() && accounts.all {it.text("error","").isNotBlank()})
    val unread=if(unavailable) "—" else {
        val count=visible.distinctBy(::mailSeenKey).count {
            it.text("unread")=="true" && mailSeenKey(it) !in state.seenMessages
        }
        if(mail.text("unread_complete")=="false" || accounts.any {it.text("error","").isNotBlank()}) "$count+"
        else count.toString()
    }
    return WidgetSummary(
        state.skin,state.theme,true,
        quote.text("text","").ifBlank {"把今天的事情，安静地安排好。"},
        listOf(quote.text("author",""),quote.text("source","")).filter(String::isNotBlank)
            .distinct().joinToString(" · "),
        pending.toString(),unread,snapshot.obj("inbox").text("unread","0")
    )
}

internal data class WidgetIp(val text:String,val time:Instant)

internal fun widgetViews(context:Context,model:WidgetSummary,network:WidgetIp?):RemoteViews {
    val dark=model.theme=="dark" || (model.theme=="system" &&
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
    val colors=deskColors(dark,model.skin)
    val accent=colors.primary.toArgb()
    val muted=colors.onSurfaceVariant.toArgb()
    val current=network.takeIf {model.authenticated}
    val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    val views=RemoteViews(context.packageName,R.layout.desk_widget)
    fun label(id:Int,value:String,color:Int) {
        views.setTextViewText(id,value)
        views.setTextColor(id,color)
    }
    fun link(id:Int,destination:String) {
        val intent=Intent(context,MainActivity::class.java).apply {
            action=DESKTOP_PREFIX+if(model.authenticated) destination else "home"
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        views.setOnClickPendingIntent(id,PendingIntent.getActivity(context,id,intent,flags))
    }
    views.setInt(R.id.widget_backdrop,"setColorFilter",colors.surface.toArgb())
    views.setInt(R.id.widget_backdrop,"setImageAlpha",if(model.skin=="glass") 232 else 255)
    views.setInt(R.id.widget_world,"setColorFilter",accent)
    views.setInt(R.id.widget_refresh,"setColorFilter",accent)
    views.setInt(R.id.widget_separator,"setBackgroundColor",colors.outlineVariant.toArgb())
    label(R.id.widget_quote,model.quote.take(200),colors.onSurface.toArgb())
    label(R.id.widget_author,model.credit.take(150),muted)
    label(R.id.widget_pending,model.pending,if(model.skin=="ink") colors.tertiary.toArgb() else accent)
    label(R.id.widget_mail,model.mail,accent)
    label(R.id.widget_unread,model.notices,accent)
    views.setTextColor(R.id.widget_pending_label,muted)
    views.setTextColor(R.id.widget_mail_label,muted)
    views.setTextColor(R.id.widget_notice_label,muted)
    val stamp=current?.let {
        val date=it.time.atZone(ZoneId.systemDefault())
        val pattern=if(date.toLocalDate()==java.time.LocalDate.now()) "HH:mm" else "MM-dd HH:mm"
        date.format(DateTimeFormatter.ofPattern(pattern))
    }.orEmpty()
    label(R.id.widget_ip,current?.text ?: if(model.authenticated) "正在检测出口 IP" else "—",accent)
    label(R.id.widget_time,stamp,muted)
    link(R.id.widget_open,"home")
    link(R.id.widget_network,"ip")
    link(R.id.widget_open_pending,"pending")
    link(R.id.widget_open_mail,"mail")
    link(R.id.widget_open_notice,"notice")
    val refresh=Intent(context,DeskWidget::class.java).setAction(REFRESH_ACTION)
    views.setOnClickPendingIntent(R.id.widget_refresh,PendingIntent.getBroadcast(context,0,refresh,flags))
    return views
}

/** The launcher gets counts and the public quote only, never message subjects, bodies or session data. */
class DeskWidget:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        schedule(context)
    }

    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action==REFRESH_ACTION) schedule(context)
        else super.onReceive(context,intent)
    }

    override fun onDisabled(context:Context) {
        WorkManager.getInstance(context).cancelUniqueWork(REFRESH_WORK)
        synchronized(DeskWidget) {cache(context).edit().clear().apply()}
    }

    private fun schedule(context:Context) {
        val work=OneTimeWorkRequestBuilder<DeskWidgetWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(REFRESH_WORK,ExistingWorkPolicy.KEEP,work)
    }

    companion object {
        private fun cache(context:Context)=context.getSharedPreferences("widget-ip",Context.MODE_PRIVATE)
        private fun ids(context:Context)=AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context,DeskWidget::class.java))

        fun observe(graph:AppGraph) {
            // Also runs when Android sends MY_PACKAGE_REPLACED to RescheduleReceiver.
            graph.scope.launch { installVoiceShortcut(graph.context) }
            graph.scope.launch {
                graph.state.filter {it.ready}.map {widgetSummary(it,Instant.now())}.distinctUntilChanged().collect {
                    refresh(graph)
                }
            }
        }

        suspend fun saveIp(graph:AppGraph,localIp:LocalIpState) {
            val at=localIp.updatedAt ?: return
            val ip=localIp.exits.firstOrNull {it.endpoint.id=="foreign"} ?: return
            withContext(Dispatchers.IO) {
                val text=when(ip.status) {
                    IpExitStatus.SUCCESS -> listOf(ip.location,ip.ip).filter(String::isNotBlank).joinToString("  ")
                    IpExitStatus.TIMEOUT -> "出口 IP 检测超时"
                    IpExitStatus.FAILED -> "未能检测出口 IP"
                    IpExitStatus.LOADING -> return@withContext
                }
                refresh(graph,WidgetIp(text,at))
            }
        }

        // Read the latest authenticated state inside the same lock as the launcher update. An old
        // worker finishing after logout must not republish a cached account's counts or address.
        @Synchronized internal fun refresh(graph:AppGraph,network:WidgetIp?=null) {
            val context=graph.context
            val state=graph.state.value
            val stored=cache(context)
            if(!state.authenticated) stored.edit().clear().apply()
            val targets=ids(context)
            if(targets.isEmpty()) return
            if(network!=null && state.authenticated && network.time.toEpochMilli()>=stored.getLong("time",0)) {
                stored.edit().putLong("time",network.time.toEpochMilli()).putString("text",network.text).apply()
            }
            val last=stored.getString("text",null)?.let {WidgetIp(it,Instant.ofEpochMilli(stored.getLong("time",0)))}
            val model=widgetSummary(state,Instant.now())
            AppWidgetManager.getInstance(context).updateAppWidget(targets,widgetViews(context,model,last))
        }
    }
}

class DeskWidgetWorker(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters) {
    override suspend fun doWork():Result {
        val graph=applicationContext.graph
        graph.ready.await()
        if(!graph.state.value.authenticated) {
            DeskWidget.refresh(graph)
            return Result.success()
        }
        val server=graph.state.value.server
        val endpoint=localIpEndpoints.first {it.id=="foreign"}
        val exit=try {
            LocalIpClient().fetch(endpoint)
        } catch(cancel:CancellationException) {
            throw cancel
        } catch(_:Exception) {
            IpExitResult(endpoint,IpExitStatus.FAILED)
        }
        if(graph.state.value.authenticated && graph.state.value.server==server) {
            DeskWidget.saveIp(graph,LocalIpState(listOf(exit),updatedAt=Instant.now()))
            graph.requestSync()
        }
        return Result.success()
    }
}
