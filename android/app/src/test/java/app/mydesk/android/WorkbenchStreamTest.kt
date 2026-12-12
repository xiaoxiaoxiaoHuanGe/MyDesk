package app.mydesk.android

import kotlinx.serialization.json.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class WorkbenchStreamTest {
    @Test fun allMailAccountsTaskGroupingAndAcknowledgement() {
        val snapshot=deskJson.parseToJsonElement("""
            {"timezone":"Asia/Shanghai","feeds":{"mail":{"data":{"items":[{"id":"a:2"}],"accounts":[
              {"items":[{"id":"a:2","received_at":"2026-11-12T03:11:00Z","unread":true}]},
              {"items":[{"id":"b:1","received_at":"2026-11-12T00:04:00Z","unread":true}]}]}}},
              "tasks":[{"task_id":"github.a","task_name":"签到 A","status":"success","timestamp":"2026-11-12T03:00:00Z"},
              {"task_id":"github.b","task_name":"签到 B","status":"success","timestamp":"2026-11-12T02:00:00Z"},
              {"task_id":"c","status":"failed","timestamp":"2026-11-12T01:00:00Z"}],
              "inbox":{"recent":[{"id":"i","received_at":"2026-11-12T02:30:00Z","read_at":null}]},
              "attention":[{"id":"c","kind":"task"}]}
        """).jsonObject
        val feed=workbenchFeed(snapshot)
        assertEquals(listOf("邮件","自动任务","通知","邮件"),feed.map {it.category})
        assertEquals(2,feed[1].rows.size)
        val acknowledged=JsonObject(snapshot-"attention")
        assertEquals(5,workbenchFeed(acknowledged).size)
        val mail=feed.first().rows.single()
        assertNotEquals(mailSeenKey(mail),mailSeenKey(JsonObject(mail+("uidvalidity" to JsonPrimitive("new")))))
    }

    @Test fun lastDayOfShortMonthAndNextOccurrence() {
        val rule=deskJson.parseToJsonElement("""{"day_of_month":31,"hour":8,"minute":0,"days":[],"timezone":"Asia/Shanghai"}""")
        val repeat=deskJson.decodeFromJsonElement(ReminderRepeat.serializer(),rule)
        val feb=Instant.parse("2026-02-28T00:00:00Z")
        assertEquals(feb,repeat.next(Instant.parse("2026-01-31T00:00:00Z")))
        assertEquals(Instant.parse("2026-03-31T00:00:00Z"),repeat.next(feb))
    }
}
