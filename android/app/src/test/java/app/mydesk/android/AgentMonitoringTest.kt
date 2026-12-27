package app.mydesk.android

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentMonitoringTest {
    @get:Rule val compose=createComposeRule()

    private val settings=deskJson.parseToJsonElement("""{
        "capabilities":{"local_monitor":true,"agent_monitor":true},
        "server_sources":{"host":{"provider":"local","name":"北京","enabled":true,"ip":"192.0.2.4"}}
    }""").jsonObject

    @Test fun agentCanBeAddedWithoutPanelOrCredentialsAndDoesNotReplaceTheHost() {
        var saved: JsonObject?=null
        compose.setContent {MaterialTheme {MultiServiceSettings(false,settings,false,{value,_->saved=value},{})}}
        compose.onNodeWithText("添加服务器").performScrollTo().performClick()
        compose.onNodeWithText("MyDesk Agent").performScrollTo().performClick()
        for(label in listOf("面板地址","API Key","密码","API 签名","登录邮箱")) compose.onNodeWithText(label).assertDoesNotExist()
        compose.onNode(hasText("服务器名称") and hasSetTextAction()).performScrollTo().performTextReplacement("洛杉矶")
        val ip=compose.onNode(hasText("IP 地址（选填）") and hasSetTextAction())
        ip.performScrollTo().performTextReplacement("https://192.0.2.8")
        compose.onNodeWithText("保存服务器").performScrollTo().performClick()
        compose.runOnIdle {assertNull(saved)}
        ip.performScrollTo().performTextReplacement(" 2001:db8::8 ")
        compose.onNodeWithText("保存服务器").performScrollTo().performClick()
        compose.runOnIdle {
            val rows=saved!!.obj("server_sources")
            assertEquals(settings.obj("server_sources")["host"],rows["host"])
            val agent=rows.filterKeys {it!="host"}.values.single().jsonObject
            assertEquals(buildJsonObject {put("provider","agent");put("name","洛杉矶");put("enabled",true);put("ip","2001:db8::8")},agent)
        }
    }

    @Test fun aNewAgentCanGetASingleUseCommandOnlyAfterItIsSaved() {
        val config=mutableStateOf(settings)
        var issuedFor: String?=null
        val code="a".repeat(43)
        lateinit var clipboard: ClipboardManager
        compose.setContent {MaterialTheme {
            clipboard=LocalContext.current.getSystemService(ClipboardManager::class.java)!!
            MultiServiceSettings(false,config.value,false,{value,done->
                config.value=buildJsonObject {put("capabilities",settings.obj("capabilities"));put("server_sources",value.obj("server_sources"))}
                done()
            },{},issueAgentCommand={id->
                issuedFor=id
                agentInstallCommand("https://desk.example.org:8443/",code)
            })
        }}
        compose.onNodeWithText("添加服务器").performScrollTo().performClick()
        compose.onNodeWithText("MyDesk Agent").performScrollTo().performClick()
        compose.onNode(hasText("服务器名称") and hasSetTextAction()).performScrollTo().performTextReplacement("洛杉矶")
        compose.onNodeWithText("生成并复制安装命令").assertDoesNotExist()
        compose.onNodeWithText("保存服务器").performScrollTo().performClick()
        compose.runOnIdle {assertNull(issuedFor)}
        compose.onNodeWithText("生成并复制安装命令").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(code,substring=true).assertDoesNotExist()
        compose.runOnIdle {
            val rows=config.value.obj("server_sources")
            assertEquals(rows.keys.single {it!="host"},issuedFor)
            assertEquals(setOf("name","provider","enabled"),rows.obj(issuedFor!!).keys)
            val clip=clipboard.primaryClip!!
            assertTrue(clip.description.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
            assertEquals("curl -fsS --proto '=https' 'https://desk.example.org:8443/api/agent/install.sh' | bash -s -- 'https://desk.example.org:8443' '$code'",clip.getItemAt(0).text.toString())
        }
    }

    @Test fun installCommandRejectsInvalidServerAndShellSyntax() {
        val code="a".repeat(43)
        for(server in listOf("http://example.org","https://u@example.org","https://example.org/path","https://example.org:70000","https://example.org'; pwd; '","https://example.org?x=1")) {
            assertThrows(IllegalArgumentException::class.java) {agentInstallCommand(server,code)}
        }
        for(bad in listOf("x","a".repeat(42)+"'","a".repeat(42)+"\n")) {
            assertThrows(IllegalArgumentException::class.java) {agentInstallCommand("https://example.org",bad)}
        }
    }

    @Test fun existingHostAddressCanBeCorrectedAndOldBackendsDoNotOfferTheAgent() {
        var saved: JsonObject?=null
        val legacy=buildJsonObject {put("capabilities",buildJsonObject {put("local_monitor",true)})}
        val config=mutableStateOf(legacy)
        compose.setContent {MaterialTheme {MultiServiceSettings(false,config.value,false,{value,_->saved=value},{})}}
        compose.onNodeWithText("添加服务器").performScrollTo().performClick()
        compose.onNodeWithText("MyDesk Agent").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回接入列表").performClick()
        compose.runOnIdle {config.value=settings}
        compose.onNodeWithText("北京").performClick()
        compose.onNode(hasText("IP 地址（选填）") and hasSetTextAction()).performScrollTo().performTextReplacement("192.0.2.6")
        compose.onNodeWithText("保存服务器").performScrollTo().performClick()
        compose.runOnIdle {assertEquals("192.0.2.6",saved!!.obj("server_sources").obj("host").text("ip"))}
    }

    @Test fun listAndDetailUseEachServersIpAndLastAgentReportAndKeepOfflineDataDistinct() {
        fun snapshot(state: String)=deskJson.parseToJsonElement("""{
            "configured":{"servers":true},"feeds":{"servers":{"data":{"items":[
                {"id":"host","provider":"local","name":"北京","ip":"192.0.2.4","status":"up"},
                {"id":"remote","provider":"agent","name":"洛杉矶","ip":"192.0.2.8","status":"$state",
                 "cpu":13,"ram":45,"disk":62,"uptime":93780,"load":[0.1,0.2,0.3],
                 "network":{"sent_bytes_per_second":1536,"received_bytes_per_second":4096,"sent_bytes":1572864,"received_bytes":2415919104},
                 "updated_at":"2099-01-01T00:00:00Z"}
            ]}}}
        }""").jsonObject
        val state=mutableStateOf(snapshot("up"))
        compose.setContent {MaterialTheme {ServerCard(state.value,"Asia/Shanghai")}}
        compose.onNodeWithText("192.0.2.4").assertExists()
        compose.onNodeWithText("192.0.2.8").assertExists()
        compose.onNodeWithText("13%").assertExists()
        compose.onNodeWithText("45%").assertExists()
        compose.onNodeWithText("62%").assertExists()
        compose.onNodeWithText("上传 1.50 KiB/s").assertDoesNotExist()
        compose.onNodeWithText("洛杉矶").performClick()
        compose.onAllNodesWithText("192.0.2.8").assertCountEquals(2)
        compose.onNodeWithText("MyDesk Agent").assertExists()
        for(label in listOf("13.00%","0.10 / 0.20 / 0.30","1.50 KiB/s","4.00 KiB/s","1.50 MiB","2.25 GiB","1 天 2 小时 3 分钟"))
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {state.value=snapshot("down")}
        compose.onAllNodesWithText("离线").assertCountEquals(2)
        compose.onNodeWithText("上次上报 01-01 08:00").assertExists()
        compose.onNodeWithText("上传 1.50 KiB/s").assertDoesNotExist()
        compose.onNodeWithText("13.00%").assertExists()
        compose.runOnIdle {state.value=snapshot("unknown")}
        compose.onAllNodesWithText("等待上报").assertCountEquals(2)
        compose.onNodeWithText("13.00%").assertExists()
        compose.runOnIdle {state.value=snapshot("up")}
        compose.onNodeWithText("13%").assertExists()
    }

    @Test fun beforeFirstReportThereIsNoCachedReadingOrFalseRetry() {
        val server=deskJson.parseToJsonElement("""{"id":"remote","provider":"agent","name":"洛杉矶","status":"unknown","retrying":true,"updated_at":null}""").jsonObject
        compose.setContent {MaterialTheme {ServerDetail(server) {}}}
        compose.onNodeWithText("等待首次上报").assertExists()
        compose.onNodeWithText("正在重试").assertDoesNotExist()
        compose.onNodeWithText("资源占用").assertDoesNotExist()
    }

    @Test fun networkCardLabelsEachNodeByItsProbeMethod() {
        val snapshot=deskJson.parseToJsonElement("""{"configured":{"network":true},"feeds":{"network":{"data":{
          "nodes":[{"name":"站点","method":"https","ping":45,"online":true},{"name":"路由","ping":6,"online":true}]
        }}}}""").jsonObject
        compose.setContent {MaterialTheme {NetworkCard(snapshot,"Asia/Shanghai")}}
        compose.onNodeWithText("站点 · 可达 · HTTPS 45 ms").assertExists()
        compose.onNodeWithText("路由 · 可达 · Ping 6 ms").assertExists()
    }
}
