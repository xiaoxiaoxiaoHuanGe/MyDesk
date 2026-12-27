package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
@Config(sdk=[32], application=Application::class, qualifiers="w361dp-h794dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HarborStageThreeTest {
    @get:Rule val compose = createComposeRule()
    private val due = Reminder("one","检查交接记录","2030-10-28T11:21:00Z","pending","1",nagMinutes=5)
    private val clock = Instant.parse("2030-10-28T11:30:00Z")

    @Test fun timelineKeepsEditDetailsAndOneTapCompletionSeparate() {
        var edit: Boolean?=null
        var opened=0
        val actions=mutableListOf<String>()
        compose.setContent {
            DeskAppTheme(true,DeskStyle.HARBOR) {
                Column {
                    ReminderCard(due,"Asia/Shanghai",false,detail={opened++},edit={edit=it},now=clock) {a,_->actions.add(a)}
                }
            }
        }
        compose.onNodeWithText("已到时间").assertIsDisplayed()
        compose.onNodeWithText("每 5 分钟提醒至完成",substring=true).assertIsDisplayed()
        compose.onNodeWithText("19:21").performClick()
        assertEquals(false,edit)
        compose.onNodeWithText(due.title).performTouchInput {longClick()}
        assertEquals(true,edit)
        compose.onNodeWithText(due.title).performClick()
        assertEquals(1,opened)
        compose.onNodeWithContentDescription("完成提醒").assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(listOf("complete"),actions)
    }

    @Test fun harborComposerPreservesDraftAndVoiceActions() {
        var voice=0
        var sent=0
        var recording by mutableStateOf(false)
        compose.setContent {
            DeskAppTheme(false,DeskStyle.HARBOR) {
                Column { AssistantComposer("查看待办",{}, {sent++}, false,
                    if(recording) "再点发送 · 2s" else null,{voice++;recording=!recording}) }
            }
        }
        compose.onNodeWithTag("harbor-composer",true).assertIsDisplayed()
        compose.onNodeWithContentDescription("语音输入").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("结束录音").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithText("查看待办").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(2,voice)
        assertEquals(1,sent)
    }

    private fun market(old:Boolean=false):JsonObject {
        val now=Instant.now().toString()
        val selected=stations.mapIndexed {i,station-> buildJsonObject {
            put("place",station); put("name","物品$i"); put("level",i%3+1)
            put("total",if(i==1) -3000 else 10000);put("hour",123)
        }}
        val data=buildJsonObject {
            put("market",buildJsonObject {put("at",now);put("stale",old)})
            put("selected",JsonArray(selected))
            put("passwords", buildJsonObject {
                put("at",now); put("stale",old)
                put("rows",JsonArray(listOf(buildJsonObject {put("name","大坝");put("code","0012")})))
            })
        }
        return buildJsonObject {put("feeds",buildJsonObject {put("delta",buildJsonObject {put("data",data)})})}
    }

    @Test fun workshopTotalsAndStationControlsUseRealData() {
        val snapshot=market()
        val calls=mutableListOf<String>()
        compose.setContent { DeskAppTheme(true,DeskStyle.HARBOR) {
            DeltaPage(snapshot,false) {action,body->calls.add(action+body.text("place","")+body.text("level",""))}
        }}
        compose.onNodeWithTag("harbor-workshop",true).assertIsDisplayed()
        compose.onNodeWithText("27,000").assertIsDisplayed()
        compose.onNodeWithText("-3,000").assertIsDisplayed()
        compose.onNodeWithText("小时利润",substring=true).assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新行情与密码").performClick()
        compose.onNodeWithText("物品1").performClick()
        compose.onNodeWithText("小时利润  123 哈夫币 / 小时").assertIsDisplayed()
        compose.onNode(hasText("3级") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("delta/refresh","delta/level工作台3"),calls)
    }

    @Test fun nextMarkerSkipsPastAndPausedAndTracksEdits() {
        val paused=due.copy(id="paused",status="paused",remindAt=clock.plusSeconds(10).toString())
        val later=due.copy(id="later",remindAt=clock.plusSeconds(120).toString())
        val next=due.copy(id="next",status="snoozed",remindAt=clock.plusSeconds(60).toString())
        val ordered=timelineRows(listOf(later,paused,next,due))
        assertEquals(listOf("one","next","later","paused"),ordered.map{it.id})
        assertEquals("next",nextReminderId(ordered,clock))
        assertEquals("later",nextReminderId(ordered,clock.plusSeconds(60)))
        assertNull(nextReminderId(ordered,clock.plusSeconds(121)))
    }

    @Test @Config(fontScale=1.65f,qualifiers="w320dp-h780dp")
    fun largeTimelineRestoresPausedWithoutCompleting() {
        var action=""
        compose.setContent { DeskAppTheme(false,DeskStyle.HARBOR) {
            Column {
                ReminderCard(due.copy(status="paused",title="检查周末的会议时间安排"),
                    "Asia/Shanghai",false,detail={},edit={},now=clock) { a,_-> action=a }
            }
        }}
        compose.onNodeWithText("已暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("修改提醒时间").assertIsDisplayed()
        compose.onNodeWithContentDescription("完成提醒").assertDoesNotExist()
        compose.onNodeWithContentDescription("恢复重复提醒").assertIsDisplayed().performClick()
        assertEquals("resume",action)
    }

    @Test fun cachedMarketRemainsReadableAndExpiredPasswordsCannotBeCopied() {
        val data=market(true)
        compose.setContent {DeskAppTheme(false,DeskStyle.HARBOR) {
            DeltaPage(data,false,offline=true) {_,_->fail("read-only preview")}
        }}
        compose.onNodeWithText("27,000").assertIsDisplayed()
        compose.onAllNodesWithText("旧数据",substring=true).assertCountEquals(2)
        compose.onNodeWithText("0012").performScrollTo().assertIsNotEnabled()
    }

    @Test @Config(fontScale=1.6f,qualifiers="w320dp-h780dp")
    fun largeWorkshopStacksStationsAndRetainsAllFour() {
        val data=market()
        compose.setContent {DeskAppTheme(true,DeskStyle.HARBOR) { DeltaPage(data,false) {_,_->} }}
        val first=compose.onNodeWithTag("station-技术中心").getUnclippedBoundsInRoot()
        val second=compose.onNodeWithTag("station-工作台").getUnclippedBoundsInRoot()
        assertTrue(first.bottom<=second.top)
        compose.onNodeWithText("物品3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0012").performScrollTo().assertIsEnabled()
    }

    @Test fun chatWelcomeGivesWayToAReceiptWithCopyAndEvidence() {
        val model=AssistantModel { action,_ ->
            assertEquals("history",action)
            deskJson.parseToJsonElement("""{"session_id":"one","messages":[
                {"role":"user","text":"查看今天的提醒"},
                {"role":"assistant","text":"今天有两条提醒","model":"gpt-6.2-sol","effort":"high","elapsed_ms":12345,
                "usage":{"calls":1,"usd":0.0125},"evidence":"读取提醒列表\n筛选今天的日程"}]}""").jsonObject
        }
        compose.setContent {DeskAppTheme(true,DeskStyle.HARBOR) {
            AssistantConversation(model,false,{}, {},Modifier.fillMaxSize())
        }}
        compose.onNodeWithTag("harbor-agent-welcome").assertIsDisplayed()
        compose.runOnIdle {model.open("one")}
        compose.onNodeWithTag("harbor-agent-welcome").assertDoesNotExist()
        compose.onNodeWithText("今天有两条提醒").assertIsDisplayed()
        compose.onNodeWithText("0.0125",substring=true).assertIsDisplayed()
        compose.onNodeWithContentDescription("复制正文").assertIsDisplayed().performClick()
        compose.onNodeWithText("执行记录").performClick()
        compose.onNodeWithText("筛选今天的日程").assertIsDisplayed()
        compose.onNodeWithText("12秒").assertIsDisplayed()
        compose.runOnIdle {model.clear()}
        compose.onNodeWithTag("harbor-agent-welcome").assertIsDisplayed()
    }

    @Test fun approvalAndRunningControlsReflectOnlyTheLiveTask() {
        var state by mutableStateOf("running")
        val controls=mutableListOf<String>()
        compose.setContent { DeskAppTheme(false,DeskStyle.HARBOR) {
            Column {
                DshRunControls(buildJsonObject {
                    put("state",state);put("progress","检查中");put("reply","是否继续？")
                    put("request_id","test");put("approval_id","single")
                },false) { action,allow,id-> controls.add("$action/$allow/$id") }
            }
        }}
        compose.onNodeWithContentDescription("任务进行中").assertIsDisplayed()
        compose.onNodeWithText("停止").assertIsDisplayed()
        compose.onNodeWithText("允许").assertDoesNotExist()
        compose.runOnIdle { state="approval" }
        compose.onNodeWithText("等待批准").assertIsDisplayed()
        compose.onNodeWithText("拒绝").assertIsEnabled()
        assertTrue(controls.isEmpty())
        compose.onNodeWithText("允许").performClick()
        assertEquals(listOf("decision/true/single"),controls)
    }
}
