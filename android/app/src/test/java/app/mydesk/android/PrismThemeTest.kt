package app.mydesk.android

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w360dp-h790dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrismThemeTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy {
        PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("prism-${UUID.randomUUID()}.preferences_pb")
        }
    }
    private val graph by lazy { AppGraph(context, AppPrefs(context, store)) }

    @After fun cleanup() {
        graph.scope.cancel()
        graph.store.close()
        scope.cancel()
    }

    private fun selected(label: String) {
        compose.waitUntil(8000) {
            compose.onAllNodes(hasText(label) and isSelected()).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun prismStartsInDeepSpaceAndKeepsIndependentPreferences() {
        runBlocking {
            val prefs=AppPrefs(context,store)
            prefs.theme("light")
            prefs.style(DeskStyle.HARBOR)
            prefs.theme("system")
            withTimeout(15000) { graph.ready.await() }
        }
        compose.setContent {
            val state by graph.state.collectAsState()
            DeskAppTheme(state.theme == "dark",state.style) { DeskAppearanceSheet(graph,state) {} }
        }
        fun choose(label:String) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            selected(label)
        }
        choose("棱光 · Prism")
        selected("深空")
        choose("原光")
        choose("暖白 · Paper")
        selected("浅色")
        choose("灯港 · Harbor")
        selected("跟随系统")
        choose("棱光 · Prism")
        selected("原光")
        val saved=runBlocking { AppPrefs(context,store).flow.first() }
        assertEquals("prism", saved.style.key)
        assertEquals("light", saved.theme)
    }

    @Test fun prismRegisteredAsThirdStyle() {
        assertEquals(listOf("paper","harbor","prism"),DeskStyle.entries.map { it.key })
    }
    @Test fun prismMaintainsContrastOnBothSurfaces() {
        listOf(false, true).forEach { dark ->
            val c = styleColors(DeskStyle.PRISM,dark)
            assertNotEquals(deskColors(dark).background, c.background)
            listOf(c.surface,c.background).forEach { bg ->
                listOf(c.onSurface,c.onSurfaceVariant,c.primary,c.tertiary,c.error).forEach { ink ->
                    val a = bg.luminance()
                    val b = ink.luminance()
                    assertTrue((maxOf(a,b)+.05f)/(minOf(a,b)+.05f) >= 4.5f)
                }
            }
        }
    }

    @Test fun heroSupportsBothModesQuoteAndNotificationAndRevertsToPaper() {
        var dark by mutableStateOf(true)
        var style by mutableStateOf(DeskStyle.PRISM)
        var quotes = 0
        var notices = 0
        val line = "海上生明月，天涯共此时。"
        compose.setContent {
            DeskAppTheme(dark, style) {
                DeskHeader("MyDesk", line, quoteCredit="张九龄 · 望月怀远",
                    onQuoteClick={quotes++},onNotifications={notices++},notificationDot=true)
            }
        }
        compose.onNodeWithTag("prism-night",true).assertIsDisplayed()
        compose.onNodeWithText(line).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("通知").performClick()
        assertEquals(1,quotes)
        assertEquals(1,notices)
        compose.runOnIdle {dark=false}
        compose.onNodeWithTag("prism-day",true).assertIsDisplayed()
        compose.runOnIdle {style=DeskStyle.PAPER}
        compose.onNodeWithTag("prism-day",true).assertDoesNotExist()
        compose.onNodeWithText(line).assertIsDisplayed()
    }

    @Test fun initialAgentHasNoSyntheticRun() {
        val model=AssistantModel {_,_->error("no request when drawing")}
        compose.setContent {
            DeskAppTheme(true,DeskStyle.PRISM) {
                AssistantConversation(model,false,{},{},androidx.compose.ui.Modifier)
            }
        }
        compose.onNodeWithTag("prism-core-idle",true).assertIsDisplayed()
        compose.onNodeWithTag("prism-core-executing",true).assertDoesNotExist()
    }
}
