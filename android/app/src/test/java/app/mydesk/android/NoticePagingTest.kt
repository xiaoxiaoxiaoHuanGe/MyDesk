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
class NoticePagingTest {
  @get:Rule val ui=createComposeRule()
  @Test fun restoringAfterDetailUsesPageAndSource() {
    val ctx=RuntimeEnvironment.getApplication()
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val prefs=PreferenceDataStoreFactory.create(scope=scope){ctx.cacheDir.resolve("notice-test-${java.util.UUID.randomUUID()}.preferences_pb")}
    val graph=AppGraph(ctx,AppPrefs(ctx,prefs))
    try {
      runBlocking{withTimeout(20000){graph.ready.await()}}
      val src="a".repeat(32)
      val snap=deskJson.parseToJsonElement("""{
        "capabilities":{"inbox":true},
        "inbox":{"archive_supported":true,"inbox_count":25,"archive_count":45,
          "sources":[{"id":"$src","name":"示例来源"}]}}""").jsonObject
      fun message(i:Int)=buildJsonObject {
         put("seq",i);put("id",i.toString().padStart(32,'0'));put("source_id",src)
         put("source_name","示例来源");put("read_at","read");put("received_at","2026-12-20T04:30:00Z")
         put("title","第 $i 条消息");put("body","示例正文 $i")
      }
      val requests=java.util.concurrent.CopyOnWriteArrayList<String>()
      val fake=OkHttpClient.Builder().addInterceptor { chain->
        val req=chain.request()
        requests.add(req.url.toString())
        val body=if(req.url.encodedPath=="/api/inbox"){
          val page=req.url.queryParameter("page")?.toInt()?:1
          val archived=req.url.queryParameter("archived")=="true"
          val filter=req.url.queryParameter("source_id")
          val max=if(archived)45 else 25
          buildJsonObject {
             put("page",page);put("pages",(max+19)/20);put("anchor",70)
             put("inbox_count",if(filter==src)20 else 25);put("archive_count",45)
             put("items",JsonArray((1..max).drop((page-1)*20).take(20).map(::message)))
          }.toString()
        }else message(21).toString()
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("OK").code(200).body(body.toResponseBody()).build()
      }.build()
      val api=MyDeskApi("https://example.invalid",object:SessionVault{override var cookie="fixture";override var csrf="fixture"},fake)
      graph.javaClass.getDeclaredField("client").apply{isAccessible=true}.set(graph,api)
      @Suppress("UNCHECKED_CAST")
      val state=graph.javaClass.getDeclaredField("mutable").apply{isAccessible=true}.get(graph) as MutableStateFlow<HomeState>
      state.value=HomeState(ready=true,authenticated=true,connected=true,server=api.base,snapshot=snap)
      var manage=false
      ui.setContent {DeskAppTheme(false) {InboxSheet(graph,snap,{},null){manage=true}}}
      fun waitFor(text:String){ui.waitUntil(16000){ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
      waitFor("第 1 条消息")
      ui.onNodeWithContentDescription("管理通知来源").performClick()
      Assert.assertTrue(manage)
      ui.onNodeWithText("已归档 45").performClick()
      waitFor("1 / 3")
      ui.onAllNodes(hasText("示例来源") and hasClickAction()).onFirst().performClick()
      waitFor("收件箱 20")
      ui.onNodeWithContentDescription("下一页").performClick()
      waitFor("第 21 条消息")
      ui.onNodeWithText("第 21 条消息").performClick()
      waitFor("示例正文 21")
      ui.onNodeWithContentDescription("返回列表").performClick()
      waitFor("2 / 3")
      ui.onNodeWithText("第 21 条消息").assertIsDisplayed()
      ui.onNodeWithText("第 1 条消息").assertDoesNotExist()
      Assert.assertTrue(requests.any{it.contains("page=2")&&it.contains("anchor=70")&&it.contains("source_id=$src")})
    }finally{graph.scope.cancel();scope.cancel();graph.store.close()}
  }

  @Test fun offlinePageNeverMixesSourceOrArchive(){
    val all=(1..51).map{i->buildJsonObject {
        put("seq",i);put("source_id",if(i==51)"other" else "selected")
        if(i<25)put("archived_at","today") else put("archived_at",JsonNull)
    }}
    val window=offlineInbox(all,"selected",true,2)
    Assert.assertEquals(24,window.archive)
    Assert.assertEquals(26,window.inbox)
    Assert.assertEquals(4,window.rows.size)
    Assert.assertTrue(window.cached)
  }
}
