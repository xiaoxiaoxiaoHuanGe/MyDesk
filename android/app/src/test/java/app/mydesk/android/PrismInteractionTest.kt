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
class PrismInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val due = Reminder("one","检查交接记录","2030-10-28T11:21:00Z","pending","1",nagMinutes=5)
    private val clock = Instant.parse("2030-10-28T11:30:00Z")

    @Test fun timelineKeepsEditDetailsAndOneTapCompletionSeparate() {
        var edit: Boolean?=null
        var opened=0
        val actions=mutableListOf<String>()
        compose.setContent {
            DeskAppTheme(true,DeskStyle.PRISM) {
                Column {
                    ReminderCard(due,"Asia/Shanghai",false,detail={opened++},edit={edit=it},now=clock) {a,_->actions.add(a)}
                }
            }
        }
        compose.onNodeWithTag("prism-event-one",true).assertIsDisplayed()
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
        compose.setContent { DeskAppTheme(true,DeskStyle.PRISM) {
            DeltaPage(snapshot,false) {action,body->calls.add(action+body.text("place","")+body.text("level",""))}
        }}
        compose.onNodeWithTag("prism-workshop",true).assertIsDisplayed()
        compose.onNodeWithText("27,000").assertIsDisplayed()
        compose.onNodeWithText("-3,000").assertIsDisplayed()
        compose.onNodeWithText("小时利润",substring=true).assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新行情与密码").performClick()
        compose.onNodeWithText("物品1").performClick()
        compose.onNodeWithText("小时利润  123 哈夫币 / 小时").assertIsDisplayed()
        compose.onNode(hasText("3级") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("delta/refresh","delta/level工作台3"),calls)
    }

    @Test @Config(fontScale=1.6f,qualifiers="w320dp-h780dp")
    fun largeWorkshopStacksStationsAndRetainsAllFour() {
        val data=market()
        compose.setContent {DeskAppTheme(true,DeskStyle.PRISM) { DeltaPage(data,false) {_,_->} }}
        val first=compose.onNodeWithTag("station-技术中心").getUnclippedBoundsInRoot()
        val second=compose.onNodeWithTag("station-工作台").getUnclippedBoundsInRoot()
        assertTrue(first.bottom<=second.top)
        compose.onNodeWithText("物品3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0012").performScrollTo().assertIsEnabled()
    }


    @Test fun controlsIndicateActivityWithoutTriggeringActions() {
        var state by mutableStateOf("queued")
        compose.setContent { DeskAppTheme(true,DeskStyle.PRISM) {
            Column {
                DshRunControls(buildJsonObject {
                    put("state",state)
                    if(state=="approval") {put("approval_id","draft");put("reply","修改配置？")}
                    put("progress","检查")
                },false) {_,_,_->fail("显示状态不得发出操作")}
            }
        }}
        compose.onNodeWithTag("prism-core-gathering",true).assertIsDisplayed()
        compose.runOnIdle {state="running"}
        compose.onNodeWithTag("prism-core-executing",true).assertIsDisplayed()
        compose.runOnIdle {state="approval"}
        compose.onNodeWithTag("prism-core-approval",true).assertIsDisplayed()
        compose.onNodeWithText("允许").assertIsDisplayed()
    }
}
