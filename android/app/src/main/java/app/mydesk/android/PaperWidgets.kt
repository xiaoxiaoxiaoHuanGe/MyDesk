package app.mydesk.android

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

/** Only IDs cross the launcher boundary. The paper and stamps decode at the widget host. */
internal fun RemoteViews.paperArtwork(dark:Boolean,art:Int) {
    val stock=paperStock(dark)
    setImageViewResource(R.id.paper_fiber,if(dark)R.drawable.paper_fiber_night else R.drawable.paper_fiber_dawn)
    setImageViewResource(R.id.paper_stamp,art)
    setInt(R.id.paper_binding,"setBackgroundColor",stock.accent.toArgb())
    if(layoutId!=R.layout.desk_widget) setInt(R.id.paper_rule,"setBackgroundColor",stock.rule.toArgb())
}

internal fun RemoteViews.paperReminderMargins(context:Context) {
    val scale=context.resources.displayMetrics.density
    setViewPadding(R.id.paper_reminder_body,(12*scale).roundToInt(),(4*scale).roundToInt(),
        (10*scale).roundToInt(),(6*scale).roundToInt())
}

private val sampleNames=intArrayOf(R.id.df_0,R.id.df_1,R.id.df_2,R.id.df_3)
private val sampleProfits=intArrayOf(R.id.paper_profit_0,R.id.paper_profit_1,R.id.paper_profit_2,R.id.paper_profit_3)

internal fun RemoteViews.paperStation(index:Int,item:DeltaItem?,small:Boolean,large:Boolean,dark:Boolean) {
    val stock=paperStock(dark)
    val station=stations[index]
    val textId=sampleNames[index]
    val label=when {
        item==null -> station+"  —"
        small -> item.name
        else -> "${item.place} ${item.level}级   ${item.name}"
    }
    setTextViewText(textId,label)
    setTextColor(textId,stock.ink.toArgb())
    setTextViewTextSize(textId,TypedValue.COMPLEX_UNIT_SP,if(small)10f else if(large)13f else 12f)
    setContentDescription(textId,if(item==null) station else "${item.place} ${item.level}级 ${item.name}")
    val amount=sampleProfits[index]
    setViewVisibility(amount,if(small || item==null) View.GONE else View.VISIBLE)
    setTextViewText(amount,item?.let {coins(it.total)}.orEmpty())
    setTextColor(amount,(if(item!=null && item.total<0) stock.warning else stock.blue).toArgb())
}
