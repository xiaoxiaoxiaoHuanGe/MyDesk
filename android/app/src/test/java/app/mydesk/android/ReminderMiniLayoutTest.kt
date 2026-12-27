package app.mydesk.android

import android.app.Application
import android.view.View
import android.widget.*
import java.time.Instant
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class,qualifiers="w361dp-h790dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReminderMiniLayoutTest {
    private val now=Instant.parse("2026-12-27T05:00:00Z")
    private val rows=listOf(
        Reminder("a","晚上取包裹","2026-12-27T11:30:00Z","pending","v1"),
        Reminder("b","午间整理资料","2026-12-28T04:30:00Z","pending","v1"))
    @Test fun twoDays()=verify()
    @Test @Config(fontScale=1.5f) fun largeTextAndNarrowCell()=verify()
    private fun verify(){
        val ctx=RuntimeEnvironment.getApplication()
        fun exact(dp:Int)=View.MeasureSpec.makeMeasureSpec((dp*ctx.resources.displayMetrics.density).toInt(),View.MeasureSpec.EXACTLY)
        for(style in DeskStyle.entries) for(theme in listOf("light","dark")){
            for((w,h) in listOf(110 to 118,150 to 146,168 to 176)){
                val s=HomeState(authenticated=true,ready=true,style=style,theme=theme,reminders=rows,
                    snapshot=buildJsonObject{put("timezone","Asia/Shanghai")})
                val root=ReminderWidgets.views(ctx,ReminderMini::class.java,s,now).apply(ctx,FrameLayout(ctx))
                root.measure(exact(w),exact(h));root.layout(0,0,root.measuredWidth,root.measuredHeight)
                val heading=root.findViewById<TextView>(R.id.rw_title)
                assertEquals("The title 提醒 must remain readable",0,heading.layout.getEllipsisCount(0))
                val container=root.findViewById<LinearLayout>(R.id.rw_rows)
                assertEquals(2,container.childCount)
                assertTrue(root.findViewById<View>(R.id.rw_add).hasOnClickListeners())
                listOf("19:30" to "今天","12:30" to "明天").forEachIndexed {i,(time,date)->
                    val row=container.getChildAt(i)
                    val clock=row.findViewById<TextView>(R.id.rw_time)
                    val label=row.findViewById<TextView>(R.id.rw_day)
                    val title=row.findViewById<TextView>(R.id.rw_text)
                    assertEquals(time,clock.text.toString())
                    assertNotNull("Relative date must have its own view",label)
                    assertEquals(date,label.text.toString())
                    assertEquals(rows[i].title,title.text.toString())
                    assertTrue(clock.hasOnClickListeners() && title.hasOnClickListeners())
                    for(v in listOf(clock,label,title)){
                        assertEquals(1,v.layout.lineCount)
                        assertTrue("text must fit vertically",v.layout.height<=v.height+2)
                        if(v!=title||w>=150)assertEquals(0,v.layout.getEllipsisCount(0))
                    }
                    assertTrue(row.bottom<=container.height+1)
                }
            }
        }
    }
}
