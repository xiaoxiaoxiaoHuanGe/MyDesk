package app.mydesk.android

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.*
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.drawToBitmap
import java.time.Instant
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperWidgetTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val time=Instant.parse("2032-03-23T01:15:30Z")
    private val state=HomeState(authenticated=true,ready=true,theme="light",style=DeskStyle.PAPER,
        reminders=listOf(Reminder("task","交接版样","2032-03-23T01:20:00Z","pending","3")),
        snapshot=deskJson.parseToJsonElement("""{
            "daily_quote":{"text":"晓看红湿处","author":"杜甫"},
            "timezone":"Asia/Shanghai",
            "inbox":{"recent":[{"title":"验证码 835764","source_name":"通知","id":"message",
                "received_at":"2032-03-23T01:10:00Z"}]},
            "attention":[{"kind":"server","title":"查看排程","id":"host"}],
            "feeds":{"delta":{"data":{"market":{"at":"2032-03-23T01:15:30Z","stale":true},
                "selected":[{"place":"技术中心","level":3,"name":"芯片组","total":900,"hour":3},
                {"place":"工作台","level":3,"name":"零件","total":400,"hour":2},
                {"place":"制药台","level":2,"name":"纱布","total":60,"hour":5},
                {"place":"防具台","level":1,"name":"护具","total":-100,"hour":1}]}}}
        }""").jsonObject)

    private fun widgets(s:HomeState)=buildList {
        add(widgetViews(ctx,widgetSummary(s,time),WidgetIp("192.0.2.8",time)))
        CardWidgets.types.forEach {add(cardViews(ctx,it,desktopCards(s,time)))}
        ReminderWidgets.kinds.forEach {add(ReminderWidgets.views(ctx,it,s,time))}
        add(DeltaWidget.views(ctx,s,DeltaPocket::class.java,R.layout.delta_pocket))
        add(DeltaWidget.views(ctx,s,DeltaWide::class.java,R.layout.delta_wide))
        add(DeltaWidget.views(ctx,s,DeltaFull::class.java,R.layout.delta_full))
    }

    private fun render(s:HomeState)=widgets(s).map{it.apply(ctx,FrameLayout(ctx))}
    private fun mark(view:View,name:String):ImageView {
        val id=ctx.resources.getIdentifier(name,"id",ctx.packageName)
        return requireNotNull(view.findViewById<ImageView>(id)) {"Missing $name"}
    }
    private fun title(v:View,id:Int)=v.findViewById<TextView>(id).text.toString()

    @Test fun everySizeHasItsOwnStampAndChangingModeRebindsThePaper() {
        val all=render(state)
        assertEquals(12,all.size)
        val marks=all.map {(mark(it,"paper_stamp").drawable as BitmapDrawable).bitmap}
        marks.forEachIndexed {index,bitmap->
            assertFalse("Repeated illustration $index",marks.take(index).any {it.sameAs(bitmap)})
        }
        val oldPaper=(mark(all.first(),"paper_fiber").drawable as BitmapDrawable).bitmap
        val dark=state.copy(theme="dark")
        widgets(dark).forEachIndexed {i,update->update.reapply(ctx,all[i])}
        assertTrue(all.none {mark(it,"paper_fiber").drawable==null})
        assertFalse(oldPaper.sameAs((mark(all.first(),"paper_fiber").drawable as BitmapDrawable).bitmap))
        assertEquals(paperStock(true).ink.toArgb(),all[0].findViewById<TextView>(R.id.widget_quote).currentTextColor)
        assertEquals(paperStock(true).ink.toArgb(),all[3].findViewById<TextView>(R.id.card_title).currentTextColor)
        assertTrue(all.first().findViewById<View>(R.id.widget_time) is TextClock)
        assertTrue(all[3].findViewById<View>(R.id.cards_clock) is TextClock)
        assertTrue(all[5].findViewById<View>(R.id.agent_write).hasOnClickListeners())
        assertTrue(all[5].findViewById<View>(R.id.agent_speak).hasOnClickListeners())
    }

    @Test fun titleRedactionAndTargetsSurviveChangeOfThemeAndSignOut() {
        val views=render(state)
        assertEquals("验证消息 · 打开查看",title(views[3],R.id.card_title))
        assertEquals("交接版样",title(views[7],R.id.rw_text))
        for(id in listOf(R.id.rw_add,R.id.rw_time,R.id.rw_text,R.id.rw_done))
            assertTrue(views[7].findViewById<View>(id).hasOnClickListeners())
        assertEquals(View.GONE,views[6].findViewById<View>(R.id.rw_done).visibility)
        for(v in views.takeLast(3)) {
            assertTrue(title(v,R.id.df_title).contains("1,260"))
            assertTrue(title(v,R.id.df_time).contains("旧数据"))
            assertTrue(title(v,R.id.df_3).contains("护具"))
        }
        val logout=state.copy(theme="dark",authenticated=false)
        widgets(logout).forEachIndexed {index,rv->rv.reapply(ctx,views[index])}
        assertEquals("—",title(views[0],R.id.widget_ip))
        assertTrue(title(views[0],R.id.widget_quote).contains("登录"))
        assertEquals("请登录",title(views[3],R.id.card_title))
        assertNull(views[7].findViewById<View>(R.id.rw_text))
        assertEquals("请登录",title(views.last(),R.id.df_title))
        assertFalse(title(views.last(),R.id.df_3).contains("护具"))
    }

    @Test fun narrowLauncherCellsKeepHeadingTimeAndPaperCornersClear() {
        val size=listOf(250 to 150,250 to 120,250 to 190,250 to 120,250 to 190,130 to 52,
            110 to 118,250 to 118,250 to 258,110 to 110,250 to 110,250 to 250)
        val density=ctx.resources.displayMetrics.density
        fun exact(dp:Int)=View.MeasureSpec.makeMeasureSpec((dp*density).toInt(),View.MeasureSpec.EXACTLY)
        val views=render(state.copy(theme="dark"))
        views.forEachIndexed {idx,view->
            view.measure(exact(size[idx].first),exact(size[idx].second))
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            val image=view.drawToBitmap()
            assertEquals("Texture extends beyond the rounded corner on widget $idx",0,Color.alpha(image.getPixel(0,0)))
            image.recycle()
        }
        val mini=views[6]
        val title=mini.findViewById<TextView>(R.id.rw_title)
        assertEquals(0,title.layout.getEllipsisCount(0))
        assertTrue(title.text.contains("提醒"))
        assertEquals("09:20",mini.findViewById<TextView>(R.id.rw_time).text.toString())
        assertEquals(0,views[9].findViewById<TextView>(R.id.df_title).layout.getEllipsisCount(0))
        assertEquals(0,views[5].findViewById<TextView>(R.id.agent_write).layout.getEllipsisCount(0))
    }
}
