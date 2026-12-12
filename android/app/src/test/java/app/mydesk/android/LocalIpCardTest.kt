package app.mydesk.android

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalIpCardTest {
    @get:Rule val compose=createComposeRule()

    @Test @Config(fontScale=2f)
    fun summaryPrefersGoogleThenDomesticThenForeignRegardlessOfCompletionOrder() {
        val exits=localIpEndpoints.map {IpExitResult(it,IpExitStatus.SUCCESS,"203.0.113.42",it.label)}
        val state=mutableStateOf(LocalIpState(exits))
        compose.setContent { MaterialTheme {IpSummary(state.value,{},{})} }
        compose.onNodeWithText("Google 出口").assertIsDisplayed()
        state.value=LocalIpState(exits.map {if(it.endpoint.id=="google") it.copy(status=IpExitStatus.TIMEOUT) else it})
        compose.onNodeWithText("国内出口").assertIsDisplayed()
        state.value=LocalIpState(exits.map {if(it.endpoint.id=="foreign") it else it.copy(status=IpExitStatus.FAILED)})
        compose.onNodeWithText("国外出口").assertIsDisplayed()
        state.value=LocalIpState(busy=true)
        compose.onNodeWithText("正在检测出口 IP…").assertIsDisplayed()
        compose.onNodeWithContentDescription("重新检测出口 IP").assertIsNotEnabled()
    }

    @Test
    fun compactSummaryKeepsSeparateTouchTargetsForRefreshAndDetails() {
        var refreshes=0
        var details=0
        val state=LocalIpState(listOf(IpExitResult(localIpEndpoints.first {it.id=="foreign"},
            IpExitStatus.SUCCESS,"203.0.113.42","美国 洛杉矶")))
        compose.setContent {
            MaterialTheme(typography=deskTypography) {
                Column(Modifier.width(320.dp)) { IpSummary(state,{refreshes++},{details++}) }
            }
        }
        val refresh=compose.onNodeWithContentDescription("重新检测出口 IP")
        val address=compose.onNodeWithText("203.0.113.42")
        refresh.assertHeightIsEqualTo(40.dp)
        refresh.assertTouchHeightIsEqualTo(48.dp).performClick()
        address.assertTouchHeightIsEqualTo(48.dp).performClick()
        assertEquals(1,refreshes)
        assertEquals(1,details)
    }

    @Test @Config(fontScale=2f)
    fun threeExitRowsKeepSuccessAndTimeoutVisibleWithLargeText() {
        val exits=localIpEndpoints.mapIndexed {index,endpoint->
            when(index) {
                0->IpExitResult(endpoint,IpExitStatus.SUCCESS,"203.0.113.42","中国 广东 深圳")
                1->IpExitResult(endpoint,IpExitStatus.TIMEOUT)
                else->IpExitResult(endpoint,IpExitStatus.FAILED)
            }
        }
        compose.setContent {
            MaterialTheme(colorScheme=deskColors(false),shapes=deskShapes,typography=deskTypography) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {LocalIpCard(LocalIpState(exits=exits),"Asia/Shanghai",{})}
            }
        }
        compose.onNodeWithText("本机 IP").assertExists()
        compose.onNodeWithText("国内出口").assertExists()
        compose.onNodeWithText("203.0.113.42").assertExists()
        compose.onNodeWithText("中国 广东 深圳").assertExists()
        compose.onNodeWithText("国外出口").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("超时").assertExists()
        compose.onNodeWithText("Google 出口").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("查询失败").assertExists()
    }
}
