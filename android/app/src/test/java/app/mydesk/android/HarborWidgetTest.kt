package app.mydesk.android

import android.app.Application
import android.view.View
import android.widget.*
import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class)
class HarborWidgetTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val now=Instant.parse("2030-08-09T10:10:00Z")
    private val sample=deskJson.parseToJsonElement("""{
        "daily_quote":{"text":"山海相望","author":"试读"},
        "attention":[{"kind":"server","id":"host","title":"检查通知"}],
        "inbox":{"recent":[{"id":"n","title":"验证码 415967","body":"private","source_name":"通知","received_at":"2030-08-09T10:00:00Z"}]},
        "feeds":{"mail":{"data":{"items":[{"uid":1,"subject":"文件更新","sender":"海港","unread":true}]}}}
    }""").jsonObject
    private val harbor=HomeState(snapshot=sample,authenticated=true,ready=true,style=DeskStyle.HARBOR,theme="dark",
        reminders=listOf(Reminder("id","备份文件","2030-08-09T11:30:00Z","pending","1")))
    private fun all(s:HomeState)=buildList {
        add(widgetViews(ctx,widgetSummary(s,now),WidgetIp("192.0.2.1",Instant.EPOCH)))
        CardWidgets.types.forEach { add(cardViews(ctx,it,desktopCards(s,now))) }
        ReminderWidgets.kinds.forEach {add(ReminderWidgets.views(ctx,it,s,now))}
        add(DeltaWidget.views(ctx,s,DeltaPocket::class.java,R.layout.delta_pocket))
        add(DeltaWidget.views(ctx,s,DeltaWide::class.java,R.layout.delta_wide))
        add(DeltaWidget.views(ctx,s,DeltaFull::class.java,R.layout.delta_full))
    }

    @Test fun styleOnlyChangeReachesExistingWidgetObservers() {
        val paper=harbor.copy(style=DeskStyle.PAPER)
        assertNotEquals(widgetSummary(paper,now),widgetSummary(harbor,now))
        assertNotEquals(desktopCards(paper,now),desktopCards(harbor,now))
        assertNotEquals(desktopCards(harbor.copy(theme="light"),now),desktopCards(harbor,now))
    }

    @Test fun allTwelveHaveSeparateHarborLayoutsAndKeepPaper() {
        val paper=all(harbor.copy(style=DeskStyle.PAPER))
        val views=all(harbor)
        assertEquals(12,views.size)
        for((p,h) in paper.zip(views)){
            assertNotEquals("Harbor must not change the existing Paper layout",p.layoutId,h.layoutId)
            assertNotNull(h.apply(ctx,FrameLayout(ctx)))
        }
        assertEquals(R.layout.desk_widget,paper.first().layoutId)
        assertEquals(R.layout.delta_full,paper.last().layoutId)
    }

    @Test fun liveClocksRedactionAndSignOutSurviveTheSwitch() {
        val views=all(harbor).map {it.apply(ctx,FrameLayout(ctx))}
        assertTrue(views.first().findViewById<TextView>(R.id.widget_time) is TextClock)
        assertEquals(harborColors(true).onSurface.toArgb(),views.first().findViewById<TextView>(R.id.widget_quote).currentTextColor)
        val messages=views[4]
        assertTrue(messages.findViewById<TextView>(R.id.cards_clock) is TextClock)
        assertEquals("验证消息 · 打开查看",messages.findViewById<TextView>(R.id.card_title).text.toString())
        val loggedOut=all(harbor.copy(authenticated=false))
        for((i,update) in loggedOut.withIndex())update.reapply(ctx,views[i])
        assertEquals("—",views.first().findViewById<TextView>(R.id.widget_ip).text.toString())
        assertEquals("请登录",messages.findViewById<TextView>(R.id.card_title).text.toString())
        assertNull(views[7].findViewById<View>(R.id.rw_text))
    }
}
