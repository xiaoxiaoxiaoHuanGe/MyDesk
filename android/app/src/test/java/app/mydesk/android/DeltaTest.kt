package app.mydesk.android

import android.app.Application
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeltaTest {
    @get:Rule val compose=createComposeRule()
    @Test fun longPressArchivesTwoConversationsAndRestoresThem() {
        val archived=mutableSetOf<String>()
        val model=AssistantModel {action,body ->
            val flag=body.text("archived")=="true"
            if(action=="archive") {
                val ids=body["ids"]!!.jsonArray.map {it.jsonPrimitive.content}
                if(flag) archived.addAll(ids) else archived.removeAll(ids.toSet())
            }
            buildJsonObject {put("sessions",JsonArray(listOf("first","second").filter {(it in archived)==flag}.map {
                buildJsonObject {put("title",it);put("id",it)}
            }))}
        }
        compose.setContent { MaterialTheme { androidx.compose.foundation.layout.Column {
            AssistantHistory(model,androidx.compose.ui.Modifier.weight(1f))
        } } }
        compose.runOnIdle {model.toggleHistory()}
        compose.onNodeWithText("first").performTouchInput {longClick()}
        compose.onNodeWithText("second").performClick()
        compose.onNodeWithText("归档").performClick()
        compose.onNodeWithText("已归档").performClick()
        compose.onNodeWithText("first").performTouchInput {longClick()}
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("恢复").performClick()
        compose.onNodeWithText("最近").performClick()
        compose.onNodeWithText("second").assertIsDisplayed()
        compose.runOnIdle {assertTrue(archived.isEmpty())}
    }
    private fun snapshot(old:Boolean=false):JsonObject {
        val at=Instant.now().toString()
        val rows=stations.mapIndexed { i,s ->buildJsonObject {
            put("place",s);put("level",i%3+1);put("name","物品$i");put("total",100+i);put("hour",5)
        }}
        val data=buildJsonObject {
            put("market",buildJsonObject {put("at",at);put("stale",old)})
            put("passwords",buildJsonObject {
                put("at",at);put("stale",false)
                put("rows",JsonArray(listOf(buildJsonObject {put("name","大坝");put("code","0012")})))
            })
            put("selected",JsonArray(rows))
        }
        return buildJsonObject {put("feeds",buildJsonObject {put("delta",buildJsonObject {put("data",data)})})}
    }

    @Test fun rendersFourLevelsAndSelectsOne() {
        val s=snapshot()
        var choice=""
        compose.setContent { MaterialTheme {DeltaPage(s,false) { action,p ->choice=action+p.text("place")+p.text("level") }} }
        compose.onNodeWithText("406").assertIsDisplayed()
        for(i in 0..3)compose.onNodeWithText("物品$i").assertIsDisplayed()
        assertEquals(listOf(1,2,3,1),deltaBoard(s).items.map {it.level})
        compose.onNodeWithText("物品0").performClick()
        compose.onNodeWithText("小时利润",substring=true).assertIsDisplayed()
        compose.onAllNodesWithText("3级").onLast().performClick()
        compose.waitUntil(3000){choice.isNotEmpty()}
        assertEquals("delta/level技术中心3",choice)
    }

    @Test fun failedSourceKeepsValuesAndMarksOld() {
        val s=snapshot(true)
        compose.setContent {MaterialTheme {DeltaPage(s,false){_,_->}}}
        compose.onNodeWithText("旧数据",substring=true).assertIsDisplayed()
        compose.onNodeWithText("406").assertIsDisplayed()
        assertEquals("0012",deltaBoard(s).codes.first().second)
        assertTrue(deltaBoard(snapshot(),Instant.now().plusSeconds(3700)).stale)
        assertTrue(deltaBoard(null).items.isEmpty())
    }

    @Test fun allWidgetsRenderCachedData() {
        val ctx=RuntimeEnvironment.getApplication()
        val state=HomeState(authenticated=true,snapshot=snapshot(true))
        for((kind,layout) in listOf(DeltaPocket::class.java to R.layout.delta_pocket,
            DeltaWide::class.java to R.layout.delta_wide,DeltaFull::class.java to R.layout.delta_full)) {
            val view=DeltaWidget.views(ctx,state,kind,layout).apply(ctx,FrameLayout(ctx))
            assertTrue(view.findViewById<TextView>(R.id.df_time).text.contains("旧数据"))
            assertTrue(view.findViewById<TextView>(R.id.df_title).text.contains("406"))
            assertTrue(view.findViewById<TextView>(R.id.df_3).text.contains("物品3"))
        }
    }
}
