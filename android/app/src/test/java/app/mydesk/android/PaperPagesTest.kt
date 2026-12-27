package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h794dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperPagesTest {
    @get:Rule val compose=createComposeRule()
    private val now=Instant.parse("2030-10-28T11:20:00Z")
    private val note=Reminder("today","核对稿件","2030-10-28T11:21:00Z","snoozed","3",nagMinutes=5)

    @Test fun handoffBetweenUpcomingAndDuePreservesGesturesAndOneTapCompletion() {
        var clock by mutableStateOf(now)
        var open=0
        var edit:Boolean?=null
        val ops=mutableListOf<String>()
        compose.setContent {
            DeskAppTheme(true) {
                Column {
                    ReminderCard(note,"Asia/Shanghai",false,detail={open++},edit={edit=it},
                        now=clock,next=true) {act,_->ops.add(act)}
                }
            }
        }
        compose.onNodeWithTag("paper-event-today",true).assertIsDisplayed()
        compose.onNodeWithText("下一条 · 已延后").assertIsDisplayed()
        compose.onNodeWithText("每 5 分钟提醒至完成",substring=true).assertIsDisplayed()
        compose.onNodeWithText("19:21").performClick()
        assertEquals(false,edit)
        compose.onNodeWithText(note.title).performTouchInput {longClick()}
        assertEquals(true,edit)
        compose.onNodeWithText(note.title).performClick()
        compose.runOnIdle {clock=now.plusSeconds(60)}
        compose.onNodeWithText("已到时间").assertIsDisplayed()
        compose.onNodeWithText("下一条",substring=true).assertDoesNotExist()
        compose.onNodeWithContentDescription("完成提醒").assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(listOf("complete"),ops)
        assertEquals(1,open)
    }

    @Test @Config(fontScale=1.7f,qualifiers="w320dp-h750dp")
    fun largePendingAndPausedEventsKeepDistinctTargets() {
        var paused=false
        compose.setContent {DeskAppTheme(false) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ReminderCard(note.copy(status="paused",title="一张标题较长的私人日程便笺"),
                    "Asia/Shanghai",false,edit={},detail={},now=now) {a,_->paused=a=="resume"}
            }
        }}
        compose.onNodeWithText("已暂停").assertIsDisplayed()
        val title=compose.onNodeWithContentDescription("查看提醒详情").getUnclippedBoundsInRoot()
        val time=compose.onNodeWithContentDescription("修改提醒时间").getUnclippedBoundsInRoot()
        assertTrue(time.bottom<=title.top)
        compose.onNodeWithContentDescription("完成提醒").assertDoesNotExist()
        compose.onNodeWithContentDescription("恢复重复提醒").performClick()
        assertTrue(paused)
    }

    @Test fun pendingAndApprovalPicturesRequireLiveStateAndADecisionId() {
        var phase by mutableStateOf("running")
        var decision by mutableStateOf("")
        val responses=mutableListOf<String>()
        compose.setContent {DeskAppTheme(true) {
            Column {
                DshRunControls(buildJsonObject {
                    put("state",phase);put("approval_id",decision)
                    put("request_id","test");put("reply","允许继续检查吗？")
                },false){act,yes,id->responses.add("$act $yes $id")}
            }
        }}
        compose.onNodeWithTag("paper-flight",true).assertIsDisplayed()
        compose.onNodeWithText("停止").assertIsDisplayed()
        compose.onNodeWithText("允许").assertDoesNotExist()
        compose.runOnIdle {phase="approval"}
        compose.onNodeWithTag("paper-flight",true).assertDoesNotExist()
        compose.onNodeWithTag("paper-review",true).assertIsDisplayed()
        compose.onNodeWithText("允许").assertIsNotEnabled()
        compose.runOnIdle {decision="approval-1"}
        assertTrue(responses.isEmpty())
        compose.onNodeWithText("允许").performClick()
        assertEquals(listOf("decision true approval-1"),responses)
    }

    @Test fun paperComposerKeepsTheDraftAndCancelAndSendSeparate() {
        var status by mutableStateOf<String?>(null)
        var cancelled=0
        var sent=0
        compose.setContent {DeskAppTheme(false) {
            Column {
                AssistantComposer("查看备忘",{}, {sent++},false,status,
                    {status="再点发送 · 3s"},onCancel={cancelled++;status=null})
            }
        }}
        compose.onNodeWithTag("paper-composer",true).assertIsDisplayed()
        compose.onNodeWithContentDescription("语音输入").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("取消录音").performClick()
        compose.onNodeWithText("查看备忘").assertIsDisplayed()
        assertEquals(1,cancelled)
        assertEquals(0,sent)
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(1,sent)
    }

    @Test fun changingStyleKeepsTheOpenConversationAndImageStateSeparate() {
        val model=AssistantModel {action,_->
            assertEquals("history",action)
            deskJson.parseToJsonElement("""{"session_id":"sample","messages":[
                {"role":"user","text":"今天的安排"},
                {"role":"assistant","text":"检查文稿","model":"gpt-6.2-sol","effort":"high","elapsed_ms":7245,
                 "usage":{"calls":1,"usd":0.0123},"evidence":"查询提醒列表\n查看未完成的日程"}]}""").jsonObject
        }
        var dark by mutableStateOf(false)
        var theme by mutableStateOf(DeskStyle.PAPER)
        compose.setContent {DeskAppTheme(dark,theme) {
            AssistantConversation(model,false,{}, {},Modifier.fillMaxSize())
        }}
        compose.onNodeWithTag("paper-agent-dawn",true).assertIsDisplayed()
        compose.runOnIdle {dark=true}
        compose.onNodeWithTag("paper-agent-night",true).assertIsDisplayed()
        compose.runOnIdle {model.open("sample")}
        compose.onNodeWithTag("paper-agent-night",true).assertDoesNotExist()
        compose.onNodeWithTag("paper-reply",true).assertIsDisplayed()
        compose.onNodeWithText("0.0123",substring=true).assertIsDisplayed()
        compose.onNodeWithContentDescription("复制正文").performClick()
        compose.onNodeWithText("执行记录").performClick()
        compose.onNodeWithText("查看未完成的日程").assertIsDisplayed()
        compose.onNodeWithText("7秒").assertIsDisplayed()
        compose.runOnIdle {theme=DeskStyle.HARBOR}
        compose.onNodeWithTag("harbor-reply",true).assertIsDisplayed()
        compose.onNodeWithText("检查文稿").assertIsDisplayed()
        compose.onNodeWithTag("paper-reply",true).assertDoesNotExist()
    }

    private fun sampleBoard():JsonObject {
        val timestamp=Instant.now().toString()
        val rows=stations.mapIndexed{i,station->buildJsonObject {
            put("place",station);put("name","材料$i");put("level",i%3+1)
            put("total",if(i==1)-540 else 11000);put("hour",123)
        }}
        return buildJsonObject {put("feeds",buildJsonObject {put("delta",buildJsonObject {
            put("data",buildJsonObject {
                put("market",buildJsonObject{put("at",timestamp);put("stale",false)})
                put("selected",JsonArray(rows))
                put("passwords",buildJsonObject {put("at",timestamp);put("stale",false)
                    put("rows",JsonArray(listOf(buildJsonObject{put("name","大坝");put("code","0021")})))
                })
            })
        })})}
    }

    @Test fun fourSamplesShowOnlyBatchProfitsAndRetainPerStationChanges() {
        val board=sampleBoard()
        val sent=mutableListOf<String>()
        compose.setContent {DeskAppTheme(true) { DeltaPage(board,false){act,body->
            sent.add(act+body.text("place","")+body.text("level",""))
        }}}
        compose.onNodeWithTag("paper-workshop",true).assertIsDisplayed()
        compose.onNodeWithText("32,460").assertIsDisplayed()
        compose.onNodeWithText("-540").assertIsDisplayed()
        compose.onNodeWithText("小时利润",substring=true).assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新行情与密码").performClick()
        val first=compose.onNodeWithTag("paper-station-技术中心").getUnclippedBoundsInRoot()
        val second=compose.onNodeWithTag("paper-station-工作台").getUnclippedBoundsInRoot()
        assertTrue(first.top==second.top && first.right<=second.left)
        compose.onNodeWithText("材料1").performClick()
        compose.onNodeWithText("小时利润  123 哈夫币 / 小时").assertIsDisplayed()
        compose.onNode(hasText("3级") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("delta/refresh","delta/level工作台3"),sent)
    }

    @Test @Config(fontScale=1.6f,qualifiers="w320dp-h800dp")
    fun offlineSamplesStackAndStaleCodesCannotBeCopied() {
        val board=sampleBoard()
        compose.setContent {DeskAppTheme(false){DeltaPage(board,false,offline=true){_,_->fail()}}}
        val a=compose.onNodeWithTag("paper-station-技术中心").getUnclippedBoundsInRoot()
        val b=compose.onNodeWithTag("paper-station-工作台").getUnclippedBoundsInRoot()
        assertTrue(a.bottom<=b.top)
        compose.onAllNodesWithText("旧数据",substring=true).assertCountEquals(2)
        compose.onNodeWithText("材料3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0021").performScrollTo().assertIsNotEnabled()
    }
}
