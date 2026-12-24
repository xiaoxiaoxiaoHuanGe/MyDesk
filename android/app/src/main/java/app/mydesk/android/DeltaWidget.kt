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
import androidx.work.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject

open class DeltaWidget:AppWidgetProvider() {
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray) {
        val pending=goAsync()
        context.graph.scope.launch {
            try {
                context.graph.ready.await()
                render(context.graph)
                schedule(context,false)
            } finally { pending.finish() }
        }
    }

    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action==REFRESH) schedule(context,true) else super.onReceive(context,intent)
    }

    companion object {
        private const val REFRESH="app.mydesk.android.DELTA_REFRESH"
        private val layouts=mapOf(DeltaPocket::class.java to R.layout.delta_pocket,
            DeltaWide::class.java to R.layout.delta_wide,DeltaFull::class.java to R.layout.delta_full)

        private fun schedule(context:Context,force:Boolean) {
            val work=OneTimeWorkRequestBuilder<DeltaSync>().setInputData(workDataOf("force" to force)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("delta-sync",ExistingWorkPolicy.KEEP,work)
        }

        @Synchronized fun render(graph:AppGraph,offline:Boolean=false) {
            val ctx=graph.context
            val mgr=AppWidgetManager.getInstance(ctx)
            for((kind,layout) in layouts) {
                val ids=mgr.getAppWidgetIds(ComponentName(ctx,kind))
                if(ids.isNotEmpty()) mgr.updateAppWidget(ids,views(ctx,graph.state.value,kind,layout,offline))
            }
        }

        internal fun views(ctx:Context,state:HomeState,kind:Class<*>,layout:Int,offline:Boolean=false):RemoteViews {
            val small=layout==R.layout.delta_pocket
            val data=deltaBoard(state.snapshot.takeIf {state.authenticated},offline=offline)
            val dark=state.theme=="dark" || (state.theme=="system" &&
                ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
            val colors=deskColors(dark)
            val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return RemoteViews(ctx.packageName,layout).apply {
                setInt(R.id.df_bg,"setColorFilter",colors.surface.toArgb())
                setInt(R.id.df_refresh,"setColorFilter",colors.tertiary.toArgb())
                fun label(id:Int,s:String,color:Int=colors.onSurface.toArgb()) {
                    setTextViewText(id,s)
                    setTextColor(id,color)
                }
                val empty=data.items.isEmpty()
                label(R.id.df_title,when {
                    !state.authenticated -> "请登录"
                    empty -> "暂无行情"
                    small -> coins(data.total)
                    else -> "四台单批   "+coins(data.total)
                },colors.tertiary.toArgb())
                listOf(R.id.df_0,R.id.df_1,R.id.df_2,R.id.df_3).forEachIndexed { i,id ->
                    val item=data.items.getOrNull(i)
                    label(id,when {
                        item==null -> stations[i]+"  —"
                        small -> stations[i].first().toString()+"  "+item.name
                        else -> item.place+" "+item.level+"级   "+coins(item.total)+"   "+item.name
                    })
                }
                if(layout==R.layout.delta_full) {
                    label(R.id.df_daily,when {
                        data.codes.isEmpty()->"暂无密码"
                        data.oldCodes->"旧密码 · "+data.codeTime
                        else->"每日密码 · "+data.codeTime
                    },if(data.oldCodes)colors.error.toArgb() else colors.tertiary.toArgb())
                    fun codes(i:Int)=data.codes.drop(i).take(3).joinToString("   ") {it.first.take(2)+" "+it.second}
                    label(R.id.df_codes1,codes(0))
                    label(R.id.df_codes2,codes(3))
                }
                label(R.id.df_time,when {
                    empty->"三角洲行动"
                    data.stale->"旧数据 "+data.time
                    small->"更新 "+data.time
                    else->"来源更新于 "+data.time
                },if(data.stale&&!empty) colors.error.toArgb() else colors.onSurfaceVariant.toArgb())
                val open=Intent(ctx,MainActivity::class.java).setAction("app.mydesk.android.desktop.delta")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                setOnClickPendingIntent(R.id.df_open,PendingIntent.getActivity(ctx,layout,open,flags))
                setOnClickPendingIntent(R.id.df_refresh,PendingIntent.getBroadcast(ctx,layout,Intent(ctx,kind).setAction(REFRESH),flags))
            }
        }
    }
}
class DeltaPocket:DeltaWidget()
class DeltaWide:DeltaWidget()
class DeltaFull:DeltaWidget()

class DeltaSync(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val graph=applicationContext.graph
        graph.ready.await()
        try {
            if(graph.state.value.authenticated) {
                if(inputData.getBoolean("force",false)) graph.command("delta/refresh",buildJsonObject {})
                else graph.sync(false)
            }
            DeltaWidget.render(graph)
        } catch(e:kotlinx.coroutines.CancellationException) { throw e }
        catch(_:Exception) { DeltaWidget.render(graph,true) }
        return Result.success()
    }
}
