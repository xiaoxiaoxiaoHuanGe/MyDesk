package app.mydesk.android

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentPictureTest {
    @get:Rule val compose=createComposeRule()
    private val a="a".repeat(32)
    private val b="b".repeat(32)
    private fun png(color:Int=android.graphics.Color.RED):JsonObject {
        val out=ByteArrayOutputStream()
        Bitmap.createBitmap(40,24,Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
            compress(Bitmap.CompressFormat.PNG,100,out)
        }
        return buildJsonObject { put("data",Base64.getEncoder().encodeToString(out.toByteArray())) }
    }
    private fun visible() {
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("生成图片").fetchSemanticsNodes().size==1 }
    }

    @Test fun scrollingAwayAndBackKeepsDistinctPreviewsAndOriginalBytes() {
        val red=png()
        val blue=png(android.graphics.Color.BLUE)
        val calls=mutableListOf<String>()
        val model=AssistantModel { _,body ->
            val id=body.text("media")
            calls+=id
            if(id==a) red else blue
        }
        compose.setContent {
            LazyColumn(Modifier.size(280.dp,180.dp).testTag("pictures")) {
                item { AgentPicture(a,model) }
                item { Spacer(Modifier.height(600.dp)) }
                item { AgentPicture(b,model) }
            }
        }
        visible()
        for(index in listOf(2,0,2,0)) {
            compose.onNodeWithTag("pictures").performScrollToIndex(index)
            visible()
        }
        compose.runOnIdle {
            assertEquals(listOf(a,b),calls)
            assertEquals(android.graphics.Color.RED,model.pictures.cached(a)!!.preview.getPixel(0,0))
            assertEquals(android.graphics.Color.BLUE,model.pictures.cached(b)!!.preview.getPixel(0,0))
            assertArrayEquals(Base64.getDecoder().decode(blue.text("data")),model.pictures.cached(b)!!.png)
        }
    }

    @Test fun loadingContinuesWhenRowsLeaveAndReturnDuringDownload() {
        val result=CompletableDeferred<JsonObject>()
        val calls=mutableListOf<String>()
        val model=AssistantModel { _,body ->
            calls+=body.text("media")
            result.await()
        }
        var id by mutableStateOf(a)
        compose.setContent { key(id) { AgentPicture(id,model) } }
        for(next in listOf(b,a,b,a)) {
            compose.runOnIdle { id=next }
            compose.waitForIdle()
        }
        result.complete(png())
        visible()
        compose.runOnIdle { assertEquals(listOf(a,b),calls) }
    }

    @Test fun badImageCanRetryAndPreviewWithoutGeneratingAnotherImage() {
        var attempts=0
        val data=png()
        val model=AssistantModel { action,_ ->
            assertEquals("files",action)
            if(++attempts==1) buildJsonObject { put("data","broken") } else data
        }
        compose.setContent { AgentPicture(a,model) }
        val retry="图片加载失败，点此重试"
        compose.waitUntil(10000) {compose.onAllNodesWithText(retry).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText(retry).performClick()
        visible()
        compose.onNodeWithContentDescription("生成图片").performClick()
        compose.onNodeWithContentDescription("原图").assertExists().performClick()
        compose.onNodeWithContentDescription("原图").assertDoesNotExist()
        compose.onNodeWithContentDescription("继续修改").performClick()
        compose.runOnIdle { assertEquals("修改图片 #aaaaaaaa，",model.draft);assertEquals(2,attempts) }
    }

    @Test fun clearDropsCachedPictureAndPendingAttachmentBlocksRegeneration() {
        var attempts=0
        val data=png()
        val model=AssistantModel { _,_ -> attempts++;data }
        var show by mutableStateOf(true)
        compose.setContent { if(show) AgentPicture(a,model) }
        visible()
        compose.runOnIdle { model.attachment=buildJsonObject { put("name","input.png") } }
        compose.onNodeWithContentDescription("重新生成").assertIsNotEnabled()
        compose.runOnIdle { show=false }
        compose.runOnIdle { model.clear(); show=true }
        compose.waitForIdle()
        visible()
        compose.runOnIdle { assertEquals(2,attempts) }
    }

    @Test fun twoPicturesSurviveDisposalAndReentry() {
        val calls=mutableListOf<String>()
        val data=png()
        val model=AssistantModel { action,body ->
            assertEquals("files",action)
            calls+=body.text("media")
            data
        }
        var id by mutableStateOf(a)
        compose.setContent { key(id) { AgentPicture(id,model) } }
        visible()
        for(next in listOf(b,a,b,a)) {
            compose.runOnIdle { id=next }
            compose.waitForIdle()
            visible()
        }
        compose.runOnIdle { assertEquals(listOf(a,b),calls) }
    }
}
