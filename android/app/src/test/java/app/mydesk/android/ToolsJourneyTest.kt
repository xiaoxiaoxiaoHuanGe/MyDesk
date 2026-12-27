package app.mydesk.android
import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.time.Instant
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h794dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolsJourneyTest {
  @get:Rule val ui=createComposeRule()
  @Test fun paperNavigation()=walk(DeskStyle.PAPER)
  @Test fun prismNavigation()=walk(DeskStyle.PRISM)
  @Test fun harborNavigation()=walk(DeskStyle.HARBOR)
  private fun walk(theme:DeskStyle) {
    val ctx=RuntimeEnvironment.getApplication()
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val data=PreferenceDataStoreFactory.create(scope=scope){ctx.cacheDir.resolve("review-${java.util.UUID.randomUUID()}.preferences_pb")}
    val graph=AppGraph(ctx,AppPrefs(ctx,data))
    try {
      runBlocking{withTimeout(20000){graph.ready.await()}}
      val time=Instant.now()
      val settings="""{"timezone":"Asia/Shanghai","github_tasks":{"sample":{}},"gmail_accounts":{"demo":{}},"server_sources":{"beijing":{},"la":{}}}"""
      val tasks=(0..8).map { i->buildJsonObject {
        put("run_count",if(i%2==0)10 else 26);put("id",71-i);put("task_id","demo"+i%2);put("task_name",if(i%2==0)"每日签到" else "定时备份")
        put("message",if(i==3)"请求超时，已暂停" else "执行成功")
        put("status",if(i==3)"failed" else "success")
        put("timestamp",time.minusSeconds(i*2400L).toString())
      }}
      val snap=deskJson.parseToJsonElement("""{
        "daily_quote":{"text":"明月松间照，清泉石上流。","author":"王维","date":"today","source":"山居秋暝"},
        "timezone":"Asia/Shanghai","configured":{"servers":true},"tasks":${JsonArray(tasks.take(2))},
        "feeds":{"network":{"data":{"online":true}},"servers":{"updated_at":"$time","data":{"items":[
          {"id":"bj","name":"北京服务器","ip":"192.0.2.5","updated_at":"$time","provider":"local","status":"up","cpu":6.2,"ram":43.1,"disk":36.5,"network":{"sent_bytes_per_second":24000,"received_bytes_per_second":10500}},
          {"id":"la","name":"洛杉矶服务器","ip":"203.0.113.4","updated_at":"$time","provider":"agent","status":"up","cpu":4.0,"ram":52.2,"disk":18.0,"network":{"sent_bytes_per_second":3000,"received_bytes_per_second":8200}}
        ]}}}
      }""").jsonObject
      val agent="""{"online":true,"la_online":true,"paused":false,"mode":"值守中","updated_at":"$time","budget":300,"usage":10,
        "hosts":[{"name":"北京服务器","id":"beijing","fresh":true,"services":[{"name":"reader.service","expected":"stopped","status":"up","actual":"已停止"},{"name":"cron.service","status":"up"},{"name":"nginx","status":"down"}],"updated_at":"$time","status":"up","summary":"CPU 6.2% · 内存 43.1% · 磁盘 36.5%","detail":"nginx.service · 正常\ncron.service · 正常\nssh.service · 正常\nreader.service · 已停止\nmydesk · 正常\nredis · 正常\ndocker.service · 正常\n数据库 · 正常\n任务服务 · 正常\n通知服务 · 正常\n网络服务 · 正常\n定时任务 · 正常"},
        {"id":"la","name":"洛杉矶服务器","fresh":true,"services":[],"updated_at":"$time","status":"up","summary":"CPU 4.0% · 内存 52.2% · 磁盘 18.0%","detail":"nginx.service · 正常"}],
        "tools":["两地巡检","网站与证书","服务与容器","故障记录","任务诊断","日程与邮件","微信步数","每日简报"],
        "service_rules":[{"id":"item","name":"reader.service","host_name":"北京服务器","status":"match","expected":"stopped"}],
        "policies":[{"id":"cleanup","name":"磁盘自动清理","detail":"按已有规则定期清理","enabled":true,"available":true},
        {"id":"schedule","name":"cron.service","detail":"服务恢复","enabled":true,"available":true},
        {"id":"job","name":"每日签到","detail":"失败后自动重试","enabled":true,"available":true}],
        "events":[{"id":"example","title":"磁盘维护","status":"已完成","detail":"已通过检查","created_at":"$time"}]}"""
      val ip=LocalIpState(localIpEndpoints.mapIndexed { i,e->IpExitResult(e,IpExitStatus.SUCCESS,"192.0.2."+(11+i),if(i==0)"中国 深圳" else "美国 洛杉矶")},false,time)
      val http=OkHttpClient.Builder().addInterceptor { chain->
        val req=chain.request()
        val body=when(req.url.encodedPath){
          "/api/assistant/manage"->agent
          "/api/assistant/engine"->"""{"engine":"Codex","online":true,"provider":"openai","model":"gpt-6.2-sol","effort":"high","options":[{"id":"openai","configured":true}],"tool_groups":["测试"],"proactive":true,"stats":[]}"""
          "/api/command"->{
            val b=okio.Buffer()
            req.body?.writeTo(b)
            val cmd=deskJson.parseToJsonElement(b.readUtf8()).jsonObject
            when(cmd.text("action")){
              "task/page"->{
                val p=cmd.obj("payload")
                val task=p.text("task_id")
                val page=p.text("page","1").toInt()
                val filter=p.text("status","all")
                val n=if(task=="demo0")10 else 26
                val all=(1..n).map {i->buildJsonObject {
                  put("id",i);put("task_id",task);put("task_name",if(n==10)"每日签到" else "定时备份")
                  put("status",if(i==22)"failed" else "success")
                  put("timestamp",time.minusSeconds(3600L*i).toString())
                  put("message",if(i==22)"请求超时" else "本次执行成功")
                }}.filter {filter=="all" || it.text("status")==filter}
                buildJsonObject {put("task_id",task);put("page",page);put("total",all.size);put("pages",(all.size+19)/20)
                  put("status",filter);put("anchor",26);put("items",JsonArray(all.drop((page-1)*20).take(20)))
                }.toString()
              }
              "snapshot"->snap.toString()
              else->error("Read only")
            }
          }
          "/api/settings"->settings
          "/api/mobile/devices"->"""{"devices":[{"id":"${graph.repo.deviceId()}"}]}"""
          else->"{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("OK").code(200).body(body.toResponseBody()).build()
      }.build()
      val api=MyDeskApi("https://example.invalid",object:SessionVault{override var cookie="test"; override var csrf="test"},http)
      graph.javaClass.getDeclaredField("client").apply{isAccessible=true}.set(graph,api)
      @Suppress("UNCHECKED_CAST")
      val state=graph.javaClass.getDeclaredField("mutable").apply{isAccessible=true}.get(graph) as MutableStateFlow<HomeState>
      val home=HomeState(authenticated=true,ready=true,theme="light",style=theme,connected=true,server=api.base,snapshot=snap,realtimeStatus=RealtimeStatus.CONNECTED)
      state.value=home

      var longQuote by mutableStateOf(false)
      ui.setContent {DeskAppTheme(theme==DeskStyle.HARBOR,theme) {

        val q=if(!longQuote)null else buildJsonObject{put("author","王维");put("text","行到水穷处，坐看云起时。偶然值林叟，谈笑无还期。");put("source","终南别业");put("date","today")}
        Workbench(home.copy(previewVerse=q),graph,ip,{},{},{},{},{},null,{})
      }}
      fun item(t:String)=ui.onAllNodes(hasText(t) and hasClickAction()).onFirst()
      fun tap(t:String){item(t).performClick();ui.waitForIdle()}
      fun back(){ui.onNodeWithContentDescription("返回").performClick();ui.waitForIdle()}
      fun waitFor(t:String){ui.waitUntil(12000){ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()}}
      tap("工具")
      ui.onNodeWithContentDescription("外观主题").assertIsDisplayed()
      ui.onNodeWithContentDescription("管理服务器接入").assertIsDisplayed().performClick()
      waitFor("服务器接入")
      ui.onNodeWithContentDescription("关闭接入管理").performClick()
      ui.onNodeWithText("MyAgent 管理").assertDoesNotExist()
      ui.onAllNodesWithText("北京服务器").assertCountEquals(1)
      ui.onNodeWithText("192.0.2.5").assertIsDisplayed()
      ui.onNodeWithText("203.0.113.4").assertIsDisplayed()
      tap("北京服务器")
      waitFor("全部服务")
      ui.onNodeWithText("询问 MyAgent").assertDoesNotExist()
      ui.onNodeWithText("reader.service").assertDoesNotExist()
      item("全部服务").performScrollTo().performClick()
      ui.onNodeWithText("reader.service").assertIsDisplayed()
      ui.onNodeWithText("按计划停止").assertIsDisplayed()
      ui.onNode(hasSetTextAction()).performTextInput("cron")
      ui.onNodeWithText("reader.service").assertDoesNotExist()
      ui.onNodeWithText("cron.service").assertIsDisplayed()
      back();back()
      item("自动任务").performScrollTo().performClick()
      ui.onNodeWithContentDescription("管理自动任务").performClick()
      waitFor("GitHub 任务")
      ui.onNodeWithText("步数").assertDoesNotExist()
      ui.onNodeWithContentDescription("关闭 GitHub 任务").performClick()
      ui.onAllNodesWithText("每日签到").assertCountEquals(1)
      ui.onNodeWithText("10 次").assertIsDisplayed()
      tap("定时备份")
      waitFor("共 26 次执行")
      ui.onNodeWithContentDescription("下一页").performClick()
      waitFor("2 / 2")
      tap("失败")
      waitFor("共 1 次执行")
      ui.onNodeWithText("请求超时").assertDoesNotExist()
      ui.onNodeWithTag("execution-22").performClick()
      waitFor("请求超时")
      ui.onNodeWithText("关闭").performClick()
      back();back()
      ui.onNodeWithContentDescription("设置").performClick()
      ui.onNodeWithText("外观主题").assertIsDisplayed()
      for (removed in listOf("数据来源","通用","连接、模型与偏好")) ui.onNodeWithText(removed).assertDoesNotExist()
      tap("通知与提醒")
      waitFor("后台实时接收")
      ui.onNodeWithText("通知策略").assertDoesNotExist()
      ui.onNodeWithText("静默时段").assertDoesNotExist()
      back()
      tap("账号与数据")
      ui.onNodeWithContentDescription("扫一扫").assertDoesNotExist()
      ui.onNodeWithContentDescription("修改密码").assertIsDisplayed()
      back()
      tap("关于 MyDesk")
      waitFor("更新历史")
      back()
      back()
      ui.onNodeWithText("网络监控").performScrollTo().performClick()
      ui.onNodeWithContentDescription("管理网络监控目标").assertIsDisplayed()
      back()
      tap("工作台")
      tap("通知")
      ui.onNodeWithText("全部通知与归档").assertDoesNotExist()
      tap("邮件")
      ui.onNodeWithText("添加邮箱").assertExists()
      ui.onNodeWithText("概况").assertDoesNotExist()
      ui.onNodeWithText("服务预期状态").assertDoesNotExist()
    }finally{graph.scope.cancel();scope.cancel();graph.store.close()}
  }
}
