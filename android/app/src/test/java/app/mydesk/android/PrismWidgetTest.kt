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
class PrismWidgetTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val now=Instant.parse("2030-08-09T10:10:00Z")
    private val sample=deskJson.parseToJsonElement("""{
        "daily_quote":{"text":"山海相望","author":"试读"},
        "attention":[{"kind":"server","id":"host","title":"检查通知"}],
        "inbox":{"recent":[{"id":"n","title":"验证码 415967","body":"private","source_name":"通知","received_at":"2030-08-09T10:00:00Z"}]},
        "feeds":{"mail":{"data":{"items":[{"uid":1,"subject":"文件更新","sender":"海港","unread":true}]}}}
    }""").jsonObject
    private val prism=HomeState(snapshot=sample,authenticated=true,ready=true,style=DeskStyle.PRISM,theme="dark",
        reminders=listOf(Reminder("id","备份文件","2030-08-09T11:30:00Z","pending","1")))
    private fun all(s:HomeState)=buildList {
        add(widgetViews(ctx,widgetSummary(s,now),WidgetIp("192.0.2.1",Instant.EPOCH)))
        CardWidgets.types.forEach { add(cardViews(ctx,it,desktopCards(s,now))) }
        ReminderWidgets.kinds.forEach {add(ReminderWidgets.views(ctx,it,s,now))}
        add(DeltaWidget.views(ctx,s,DeltaPocket::class.java,R.layout.delta_pocket))
        add(DeltaWidget.views(ctx,s,DeltaWide::class.java,R.layout.delta_wide))
        add(DeltaWidget.views(ctx,s,DeltaFull::class.java,R.layout.delta_full))
    }

    @Test fun everyWidgetFollowsPrismAndRedactsAfterLogout() {
        val updates=all(prism)
        assertEquals(12,updates.size)
        val views=updates.map {it.apply(ctx,FrameLayout(ctx))}
        val light=all(prism.copy(theme="light"))
        for((index,v) in views.withIndex()){
            val art=v.findViewById<ImageView>(R.id.harbor_emblem)
            assertNotNull(art)
            val old=art.drawable
            assertNotNull(old)
            light[index].reapply(ctx,v)
            assertNotSame(old,art.drawable)
        }
        assertTrue(views.first().findViewById<TextView>(R.id.widget_time) is TextClock)
        assertEquals(prismColors(false).onSurface.toArgb(),views.first().findViewById<TextView>(R.id.widget_quote).currentTextColor)
        assertEquals("验证消息 · 打开查看",views[4].findViewById<TextView>(R.id.card_title).text.toString())
        for((i,v) in all(prism.copy(authenticated=false)).withIndex()) v.reapply(ctx,views[i])
        assertEquals("请登录",views[4].findViewById<TextView>(R.id.card_title).text.toString())
        assertNull(views[7].findViewById<View>(R.id.rw_text))
    }
}
