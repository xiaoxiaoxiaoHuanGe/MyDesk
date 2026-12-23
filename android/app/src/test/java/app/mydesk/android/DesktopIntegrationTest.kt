package app.mydesk.android

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.graphics.luminance
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32], application=Application::class)
class DesktopIntegrationTest {
    private val sample=deskJson.parseToJsonElement("""
        {"daily_quote":{"text":"坐看云起时","author":"王维"},
         "attention":[{"kind":"reminder","id":"done"},{"kind":"task","id":"failed"}],
         "feeds":{"mail":{"data":{"unread":8,"unread_complete":false,
             "accounts":[{"items":[{"uid":1,"subject":"private","account_id":"primary","unread":true}]}]}}},
         "inbox":{"unread":3}}
    """).jsonObject

    @Test fun dashboardCardsHideSensitiveContentAndSignOut() {
        val state=HomeState(ready=true,authenticated=true,snapshot=deskJson.parseToJsonElement("""
        {"inbox":{"recent":[{"id":"abc","title":"登录验证码 389012","body":"private","source_name":"通知"}]},
        "attention":[{"title":"备份失败","kind":"server","id":"host"}]}
        """).jsonObject)
        val cards=desktopCards(state,Instant.now())
        assertTrue(cards.pending.single().title.contains("备份失败"))
        assertFalse(cards.messages.toString().contains("389012"))
        assertFalse(cards.messages.toString().contains("private"))
        assertTrue(desktopCards(state.copy(authenticated=false),Instant.now()).messages.isEmpty())
        val ctx=RuntimeEnvironment.getApplication()
        listOf(PendingSmall::class.java,PendingLarge::class.java,MessagesSmall::class.java,MessagesLarge::class.java,AgentWidget::class.java).forEach {
            assertNotNull(cardViews(ctx,it,cards).apply(ctx,FrameLayout(ctx)))
        }
    }

    @Test fun widgetUsesSystemClockInsteadOfIpTimestamp() {
        val context=RuntimeEnvironment.getApplication()
        val model=widgetSummary(HomeState(snapshot=sample,authenticated=true,ready=true),Instant.now())
        val view=widgetViews(context,model,WidgetIp("example",Instant.EPOCH)).apply(context,FrameLayout(context))
        val clock=view.findViewById<TextView>(R.id.widget_time)
        assertTrue(clock is android.widget.TextClock)
        assertEquals("HH:mm",(clock as android.widget.TextClock).format24Hour.toString())
        assertEquals("h:mm",clock.format12Hour.toString())
    }

    @Test fun widgetTracksLocalReceiptsAndHidesItsContentsAtLogout() {
        val mail=sample.obj("feeds").obj("mail").obj("data").rows("accounts").first().rows("items").first()
        val state=HomeState(snapshot=sample,authenticated=true,ready=true,seenMessages=setOf(mailSeenKey(mail)))
        val model=widgetSummary(state,Instant.now())
        assertEquals("1",model.pending)
        assertEquals("0+",model.mail)
        assertEquals("1+",widgetSummary(state.copy(seenMessages=emptySet()),Instant.now()).mail)
        assertEquals("3",model.notices)
        assertEquals("坐看云起时",model.quote)
        assertFalse(model.toString().contains("private"))
        val loggedOut=widgetSummary(state.copy(authenticated=false),Instant.now())
        assertEquals("—",loggedOut.pending)
        assertEquals("—",loggedOut.mail)
        assertFalse(loggedOut.quote.contains("坐看云起时"))
        val context=RuntimeEnvironment.getApplication()
        val view=widgetViews(context,loggedOut,null).apply(context,FrameLayout(context))
        assertEquals("—",view.findViewById<TextView>(R.id.widget_unread).text.toString())
        assertTrue(view.findViewById<TextView>(R.id.widget_quote).text.contains("登录"))
    }

    @Test fun widgetMailCountOnlyIncludesTheVisibleInbox() {
        fun count(value:String):String {
            val snapshot=deskJson.parseToJsonElement("""{"feeds":{"mail":{"data":$value}}}""").jsonObject
            return widgetSummary(HomeState(snapshot=snapshot,authenticated=true,ready=true),Instant.now()).mail
        }
        assertEquals("0",count("""{"unread":200,"items":[]}"""))
        assertEquals("—",count("""{"error":"offline"}"""))
        assertEquals("—",count("""{}"""))
        assertEquals("1",count("""{"items":[{"id":"msg","unread":true},{"id":"msg","unread":true}]}"""))
    }

    @Test fun shortcutsAreAllowlistedAndCannotSubmitACommand() {
        for(action in listOf("home","voice","new_reminder","steps","ip","pending","mail","notice")) {
            assertEquals(action,desktopAction(Intent("app.mydesk.android.desktop.$action")))
        }
        assertNull(desktopAction(Intent("app.mydesk.android.desktop.wxstep/submit")))
        assertNull(desktopAction(Intent(Intent.ACTION_MAIN)))
    }

    @Test fun exportedActivityCannotBeTrickedIntoStartingTheMicrophone() {
        val context=RuntimeEnvironment.getApplication()
        val forged=Intent("app.mydesk.android.desktop.voice")
        assertFalse(isTrustedVoiceShortcut(context,forged))
        installVoiceShortcut(context)
        installVoiceShortcut(context)
        val manager=context.getSystemService(ShortcutManager::class.java)!!
        val voice=manager.dynamicShortcuts.single {it.id=="assistant_voice"}.intent!!
        assertEquals("voice",desktopAction(voice))
        assertTrue(isTrustedVoiceShortcut(context,voice))
        assertFalse(isTrustedVoiceShortcut(context,forged))
        assertFalse(isTrustedVoiceShortcut(context,Intent(voice).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertFalse(isTrustedVoiceShortcut(context,Intent(voice).setAction("app.mydesk.android.desktop.steps")))
    }

    @Test fun allPalettesSupportDayNightAndLegacyPhones() {
        val names=listOf("paper","air","iris","glass","ink")
        assertEquals("暖白",deskSkinTitle("unknown"))
        assertEquals("paper",PhonePrefs().skin)
        for (dark in listOf(false,true)) {
            val palettes=names.map {deskColors(dark,it)}
            assertEquals(5,palettes.map {it.primary}.distinct().size)
            for(scheme in palettes) {
                val foreground=scheme.onSurface.luminance()+0.05f
                val background=scheme.surface.luminance()+0.05f
                assertTrue(maxOf(foreground,background)/minOf(foreground,background)>=4.5f)
            }
        }
    }
}
