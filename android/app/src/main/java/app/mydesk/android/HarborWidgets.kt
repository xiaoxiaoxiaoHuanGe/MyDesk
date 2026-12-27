package app.mydesk.android

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

internal fun Context.widgetNight(mode: String) = mode == "dark" ||
    (mode == "system" && resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES)

// Resource IDs allow the launcher to decode the art locally. No bitmaps in widget IPC.
internal fun RemoteViews.harborArtwork(dark: Boolean, emblem: Int) {
    setImageViewResource(R.id.harbor_water, if (dark) R.drawable.harbor_coast_night else R.drawable.harbor_coast_dawn)
    setInt(R.id.harbor_water,"setImageAlpha",if(dark) 66 else 78)
    setImageViewResource(R.id.harbor_emblem,emblem)
    if(layoutId != R.layout.harbor_widget_overview)
        setInt(R.id.harbor_rule,"setBackgroundColor",harborColors(dark).outlineVariant.toArgb())
}

internal fun RemoteViews.compactHarborPadding(context:Context, id:Int) {
    val density=context.resources.displayMetrics.density
    val h=(6*density).roundToInt()
    val v=(4*density).roundToInt()
    setViewPadding(id,h,v,h,v)
}

private val stationIcons=intArrayOf(R.id.harbor_station_0,R.id.harbor_station_1,R.id.harbor_station_2,R.id.harbor_station_3)
private val profits=intArrayOf(R.id.harbor_profit_0,R.id.harbor_profit_1,R.id.harbor_profit_2,R.id.harbor_profit_3)

internal fun RemoteViews.harborStation(index:Int, label:Int, item:DeltaItem?, small:Boolean, large:Boolean, dark:Boolean) {
    val colors=harborColors(dark)
    val station=stations[index]
    setImageViewResource(stationIcons[index],stationArt(station))
    val caption=when {
        item==null -> station+"  —"
        small -> item.name
        else -> "${item.place} ${item.level}级  ${item.name}"
    }
    setTextViewText(label,caption)
    setTextColor(label,colors.onSurface.toArgb())
    setContentDescription(label,if (item==null) station else "${item.place} ${item.level}级 ${item.name}")
    val size=when {small->10f;large->13f;else->12f}
    setTextViewTextSize(label,android.util.TypedValue.COMPLEX_UNIT_SP,size)
    setViewVisibility(profits[index],if(small || item==null) View.GONE else View.VISIBLE)
    setTextViewText(profits[index],item?.let {coins(it.total)}.orEmpty())
    setTextColor(profits[index],if(item!=null && item.total<0) colors.error.toArgb() else colors.primary.toArgb())
}
