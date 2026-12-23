package app.mydesk.android

import org.junit.Test
import org.junit.Assert.*
import java.time.Instant

class AgentFourTest {
    private val start=Instant.parse("2025-01-01T01:30:00Z")
    private val r=Reminder("x","测试",start.toString(),"pending","v1",nagMinutes=5)
    @Test fun fiveMinuteSlotsSurviveOfflineAndStopOnCompletion() {
        assertEquals(start,r.nextAlert(null,start.minusSeconds(1)))
        assertEquals("v1",r.alertKey(start))
        assertEquals(start.plusSeconds(300),r.nextAlert("v1",start.plusSeconds(299)))
        val second=r.alertKey(start.plusSeconds(300))
        assertNotEquals("v1",second)
        assertEquals(start.plusSeconds(600),r.nextAlert(second,start.plusSeconds(301)))
        assertEquals(start.plusSeconds(900),r.nextAlert(second,start.plusSeconds(975)))
        val done=ReminderPolicy.project(r,PendingAction("op",r.id,r.revision,"complete",10,start.plusSeconds(330).toString()))
        assertNull(done.nextAlert(second,start.plusSeconds(600)))
        assertNull(r.copy(nagMinutes=0).nextAlert("v1",start.plusSeconds(600)))
    }
    @Test fun feeNeverRoundsTinyChargeToZero(){
        assertEquals("<$0.0001",shortUsd(0.00002))
        assertEquals("$0.0059",shortUsd(0.00591))
    }
}
