package app.mydesk.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class CardRow(val label:String,val title:String,val route:String)
internal data class DesktopCards(val signedIn:Boolean,val pending:List<CardRow>,val messages:List<CardRow>)

internal fun preview(value:String):String {
    if(Regex("验证码|校验码|动态密码|一次性|口令|\\bOTP\\b|verification code|security code",RegexOption.IGNORE_CASE).containsMatchIn(value)) return "验证消息 · 打开查看"
    return value.replace(Regex("(?<!\\d)\\d{4,8}(?!\\d)"),"••••").replace('\n',' ').take(85)
}

internal fun desktopCards(state:HomeState,now:Instant):DesktopCards {
    if(!state.authenticated || !state.ready) return DesktopCards(false,emptyList(),emptyList())
    val items=mutableListOf<CardRow>()
    val snap=state.snapshot
    val due=state.reminders.filter {it.status in setOf("pending","snoozed") && Instant.parse(it.remindAt)<=now}
    val fmt=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    for(r in due) items+=CardRow(fmt.format(Instant.parse(r.remindAt)),preview(r.title),"reminders")
    for(row in snap?.rows("attention").orEmpty()) {
        val kind=row.text("kind")
        if(kind=="reminder" || state.acknowledging(row.text("ack_token",""))) continue
        val label=when(kind) {
            "server"->"服务器"
            "network"->"网络"
            "task"->"自动任务"
            "steps"->"微信步数"
            "myagent"->"MyAgent"
            else->"待处理"
        }
        items+=CardRow(label,preview(row.text("title","").ifBlank {"打开工作台查看"}),"pending")
    }
    val messages=snap?.let { workbenchFeed(it) }.orEmpty().asSequence()
        .filter {it.kind==FeedKind.MAIL || it.kind==FeedKind.NOTICE}.take(5).map {
            val row=it.rows.first()
            val mail=it.kind==FeedKind.MAIL
            val source=if(mail) row.text("sender","邮件").substringBefore('<').substringBefore('@').trim().ifBlank {"邮件"} else row.text("source_name","通知")
            CardRow(preview(source),preview(row.text(if(mail)"subject" else "title","").ifBlank {"无标题"}),if(mail)"mail" else "notice")
        }.toList()
    return DesktopCards(true,items.take(5),messages)
}

internal fun cardViews(ctx:Context,kind:Class<*>,data:DesktopCards):RemoteViews {
    fun open(target:String):PendingIntent {
        val route=if(data.signedIn) target else "home"
        val intent=Intent(ctx,MainActivity::class.java).setAction("app.mydesk.android.desktop."+route)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if(route=="voice") attachVoiceProof(ctx,intent)
        return PendingIntent.getActivity(ctx,31040+route.hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    if(kind==AgentWidget::class.java) return RemoteViews(ctx.packageName,R.layout.desk_agent).apply {
        setOnClickPendingIntent(R.id.agent_write,open("agent"))
        setOnClickPendingIntent(R.id.agent_speak,open("voice"))
    }
    val pending=kind==PendingSmall::class.java || kind==PendingLarge::class.java
    val max=if(kind==PendingSmall::class.java || kind==MessagesSmall::class.java) 3 else 5
    val rows=if(pending)data.pending else data.messages
    val route=if(pending)"pending" else "home"
    return RemoteViews(ctx.packageName,R.layout.desk_cards).apply {
        setOnClickPendingIntent(R.id.cards_root,open(route))
        setTextViewText(R.id.cards_heading,if(pending)"待处理事项" else "最近消息")
        removeAllViews(R.id.cards_rows)
        for(item in rows.take(max).ifEmpty {listOf(CardRow("MyDesk",when {
            !data.signedIn->"请登录"
            pending->"暂无待处理事项"
            else->"暂无新消息"
        },route))}) {
            addView(R.id.cards_rows,RemoteViews(ctx.packageName,R.layout.desk_card_row).apply {
                setTextViewText(R.id.card_label,item.label)
                setTextViewText(R.id.card_title,item.title)
                setOnClickPendingIntent(R.id.card_line,open(item.route))
            })
        }
    }
}

internal object CardWidgets {
    val types=listOf(PendingSmall::class.java,PendingLarge::class.java,MessagesSmall::class.java,MessagesLarge::class.java,AgentWidget::class.java)
    @Synchronized fun render(graph:AppGraph) {
        val ctx=graph.context
        val mgr=AppWidgetManager.getInstance(ctx)
        val data by lazy { desktopCards(graph.state.value,Instant.now()) }
        for(kind in types) {
            val ids=mgr.getAppWidgetIds(ComponentName(ctx,kind))
            if(ids.isNotEmpty()) mgr.updateAppWidget(ids,cardViews(ctx,kind,data))
        }
    }
}

open class CardProvider:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        val result=goAsync()
        context.graph.scope.launch {
            try {
                val graph=context.graph
                graph.ready.await()
                CardWidgets.render(graph)
                if(graph.state.value.authenticated && this@CardProvider !is AgentWidget) graph.requestSync()
            } finally {result?.finish()}
        }
    }
}
class PendingSmall:CardProvider()
class PendingLarge:CardProvider()
class MessagesSmall:CardProvider()
class MessagesLarge:CardProvider()
class AgentWidget:CardProvider()
