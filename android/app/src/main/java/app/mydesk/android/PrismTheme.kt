package app.mydesk.android

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The two variants follow the app's own preference, independently of Android night mode. */
internal enum class PrismArt(@param:DrawableRes val night:Int, @param:DrawableRes val day:Int) {
    HOME(R.drawable.prism_home_night, R.drawable.prism_home_day),
    REMINDER(R.drawable.prism_reminder_night, R.drawable.prism_reminder_day),
    AGENT(R.drawable.prism_agent_night, R.drawable.prism_agent_day),
    TOOLS(R.drawable.prism_tools_night, R.drawable.prism_tools_day),
    PALETTE(R.drawable.prism_palette_night, R.drawable.prism_palette_day),
    SETTINGS(R.drawable.prism_settings_night, R.drawable.prism_settings_day),
    BELL(R.drawable.prism_bell_night, R.drawable.prism_bell_day),
    TASKS(R.drawable.prism_tasks_night, R.drawable.prism_tasks_day),
    NETWORK(R.drawable.prism_network_night, R.drawable.prism_network_day),
    IP(R.drawable.prism_ip_night, R.drawable.prism_ip_day),
    MAIL(R.drawable.prism_mail_night, R.drawable.prism_mail_day),
    ACCOUNT(R.drawable.prism_account_night, R.drawable.prism_account_day),
    INFO(R.drawable.prism_info_night, R.drawable.prism_info_day),
    LINK(R.drawable.prism_link_night, R.drawable.prism_link_day),
    CUBE(R.drawable.prism_cube_night, R.drawable.prism_cube_day),
    MEMORY(R.drawable.prism_memory_night, R.drawable.prism_memory_day),
    GUARD(R.drawable.prism_guard_night, R.drawable.prism_guard_day),
    EDIT(R.drawable.prism_edit_night, R.drawable.prism_edit_day),
    HISTORY(R.drawable.prism_history_night, R.drawable.prism_history_day),
    EXPAND(R.drawable.prism_expand_night, R.drawable.prism_expand_day),
    CLOSE(R.drawable.prism_close_night, R.drawable.prism_close_day),
    MIC(R.drawable.prism_mic_night, R.drawable.prism_mic_day),
    SEND(R.drawable.prism_send_night, R.drawable.prism_send_day),
    ADD(R.drawable.prism_add_night, R.drawable.prism_add_day),
    ATTENTION(R.drawable.prism_attention_night, R.drawable.prism_attention_day),
    REFRESH(R.drawable.prism_refresh_night, R.drawable.prism_refresh_day),
    TECH(R.drawable.prism_tech_night, R.drawable.prism_tech_day),
    BENCH(R.drawable.prism_bench_night, R.drawable.prism_bench_day),
    MED(R.drawable.prism_med_night, R.drawable.prism_med_day),
    ARMOR(R.drawable.prism_armor_night, R.drawable.prism_armor_day),
    SERVER(R.drawable.prism_server_night, R.drawable.prism_server_day),
    CALENDAR(R.drawable.prism_calendar_night, R.drawable.prism_calendar_day),
    PASSWORD(R.drawable.prism_password_night, R.drawable.prism_password_day),
    BACKUP(R.drawable.prism_backup_night, R.drawable.prism_backup_day),
    PHONE(R.drawable.prism_phone_night, R.drawable.prism_phone_day),
    CORE(R.drawable.prism_core_night, R.drawable.prism_core_day),
    ACTIVE(R.drawable.prism_active_night, R.drawable.prism_active_day),
    BANNER(R.drawable.prism_banner_night, R.drawable.prism_banner_day),
    TIME(R.drawable.prism_time_night, R.drawable.prism_time_day),
    CHAT(R.drawable.prism_chat_night, R.drawable.prism_chat_day),
    SETTING(R.drawable.prism_setting_night, R.drawable.prism_setting_day),
    STEPS(R.drawable.prism_steps_night, R.drawable.prism_steps_day),
    WORKSHOP(R.drawable.prism_workshop_night, R.drawable.prism_workshop_day);

    @DrawableRes fun resource(dark:Boolean) = if(dark) night else day
}

@Composable internal fun isPrism() = LocalDeskStyle.current == DeskStyle.PRISM
@Composable internal fun prismDark() = MaterialTheme.colorScheme.background.luminance() < .3f
@Composable internal fun PrismIcon(art:PrismArt,size:Dp=24.dp,description:String?=null,
    modifier:Modifier=Modifier,alpha:Float=1f) {
    Image(painterResource(art.resource(prismDark())), description, modifier.size(size), alpha=alpha)
}

internal fun styleColors(style:DeskStyle,dark:Boolean):ColorScheme = when(style) {
    DeskStyle.PAPER -> deskColors(dark)
    DeskStyle.HARBOR -> harborColors(dark)
    DeskStyle.PRISM -> prismColors(dark)
}

internal fun prismColors(dark:Boolean):ColorScheme {
    val base=if(dark)darkColorScheme() else lightColorScheme()
    fun tone(night:Long,day:Long)=Color(if(dark)night else day)
    val bg=tone(0xFF040B13,0xFFEEF5FB)
    val card=tone(0xFF0C1825,0xFFFFFFFF)
    val ink=tone(0xFFEDF6FF,0xFF0A2036)
    val dim=tone(0xFFA4BAD0,0xFF49637B)
    val blue=tone(0xFF84CBFF,0xFF0062BC)
    val onBlue=tone(0xFF022440,0xFFFFFFFF)
    val soft=tone(0xFF113455,0xFFD9EDFF)
    val onSoft=tone(0xFFB5DFFF,0xFF004C91)
    val inset=tone(0xFF102338,0xFFE5F1FB)
    return base.copy(
        primary=blue,onPrimary=onBlue,primaryContainer=soft,onPrimaryContainer=onSoft,
        secondary=blue,onSecondary=onBlue,secondaryContainer=soft,onSecondaryContainer=onSoft,
        tertiary=blue,onTertiary=onBlue,tertiaryContainer=soft,onTertiaryContainer=onSoft,
        background=bg,onBackground=ink,surface=card,onSurface=ink,
        surfaceVariant=inset,onSurfaceVariant=dim,surfaceTint=blue,
        surfaceContainerLowest=bg,surfaceContainerLow=card,surfaceContainer=card,
        surfaceContainerHigh=inset,surfaceContainerHighest=tone(0xFF1A3147,0xFFDCEBF9),
        surfaceDim=bg,surfaceBright=tone(0xFF203349,0xFFFFFFFF),
        outline=tone(0xFF7898B8,0xFF5B7692),outlineVariant=tone(0xFF24394E,0xFFD4E3F0),
        inverseSurface=ink,inverseOnSurface=bg,inversePrimary=onBlue,
        error=tone(0xFFFF959A,0xFFAF2435))
}
