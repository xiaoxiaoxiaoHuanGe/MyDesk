package app.mydesk.android

import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb

// Both layered themes use the same layout slots. Explicitly reset every changed image
// on Harbor reapply because the launcher can reuse a RemoteViews tree across themes.
internal fun RemoteViews.layeredArt(style:DeskStyle,dark:Boolean,harbor:Int,mark:PrismArt,background:PrismArt) {
    val prism=style==DeskStyle.PRISM
    if(prism) {
        setImageViewResource(R.id.harbor_water,background.resource(dark))
        setInt(R.id.harbor_water,"setImageAlpha",if(dark)53 else 43)
        setImageViewResource(R.id.harbor_emblem,mark.resource(dark))
        if(layoutId!=R.layout.harbor_widget_overview)
            setInt(R.id.harbor_rule,"setBackgroundColor",prismColors(dark).outlineVariant.toArgb())
    } else harborArtwork(dark,harbor)
    fun assign(id:Int, art:PrismArt, fallback:Int) {
        setImageViewResource(id,if(prism)art.resource(dark) else fallback)
    }
    when(layoutId) {
        R.layout.harbor_widget_overview -> {
            assign(R.id.widget_world,PrismArt.IP,R.drawable.harbor_ip)
            assign(R.id.widget_refresh,PrismArt.REFRESH,R.drawable.harbor_refresh)
        }
        R.layout.harbor_widget_agent -> assign(R.id.agent_speak,PrismArt.MIC,R.drawable.harbor_mic)
        R.layout.harbor_widget_reminder -> assign(R.id.rw_add,PrismArt.ADD,R.drawable.harbor_add)
        R.layout.harbor_widget_delta -> assign(R.id.df_refresh,PrismArt.REFRESH,R.drawable.harbor_refresh)
    }
}

private val icons=intArrayOf(R.id.harbor_station_0,R.id.harbor_station_1,R.id.harbor_station_2,R.id.harbor_station_3)
private val amounts=intArrayOf(R.id.harbor_profit_0,R.id.harbor_profit_1,R.id.harbor_profit_2,R.id.harbor_profit_3)

internal fun RemoteViews.prismStationStyle(index:Int,label:Int,item:DeltaItem?,dark:Boolean) {
    val c=prismColors(dark)
    setImageViewResource(icons[index],prismStation(stations[index]).resource(dark))
    setTextColor(label,c.onSurface.toArgb())
    setTextColor(amounts[index],if(item!=null && item.total<0)c.error.toArgb() else c.primary.toArgb())
}
