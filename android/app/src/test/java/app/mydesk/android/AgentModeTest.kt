package app.mydesk.android
import org.junit.Test
import org.junit.Assert.assertEquals
class AgentModeTest {
    @Test fun riskModeLabel() {
        assertEquals("智能托管",modeTitle("managed"))
        assertEquals("手动",modeTitle("manual"))
        assertEquals("观察",modeTitle("unrecognized"))
    }
}
