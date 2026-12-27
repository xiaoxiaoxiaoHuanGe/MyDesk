package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** Printed titles and dates remain accessible text. Keep the right-hand illustration clear of type. */
@Composable
internal fun PaperFrontispiece(dawn:Int, night:Int, label:String, modifier:Modifier=Modifier,
                               height:Dp=104.dp, wide:Boolean=LocalDensity.current.fontScale>1.22f,
                               content:@Composable BoxScope.()->Unit) {
    val stock=paperStock()
    val sheet=if(stock.night) Color(0xFF211D1B) else Color(0xFFFFF8EA)
    val wash=remember(sheet,wide) {
        // The binding and press have highlights near the text edge, especially on narrow screens.
        if(wide) Brush.horizontalGradient(
            0f to sheet.copy(alpha=.97f),.83f to sheet.copy(alpha=.86f),1f to sheet.copy(alpha=0f))
        else Brush.horizontalGradient(
            0f to sheet.copy(alpha=.48f),.45f to sheet.copy(alpha=.50f),
            .56f to sheet.copy(alpha=.66f),.65f to sheet.copy(alpha=.70f),.78f to sheet.copy(alpha=0f))
    }
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(sheet)
        .heightIn(min=height).testTag(label)) {
        Image(painterResource(if(stock.night)night else dawn),null,Modifier.matchParentSize(),
            alignment=BiasAlignment(1f,0f),contentScale=ContentScale.Crop)
        Spacer(Modifier.matchParentSize().background(wash))
        CompositionLocalProvider(LocalContentColor provides stock.ink) {content()}
    }
}

@Composable
internal fun PaperSectionTitle(title:String, side:String, modifier:Modifier=Modifier) {
    val stock=paperStock()
    Row(modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(title,Modifier.semantics {heading()},color=stock.ink,style=MaterialTheme.typography.titleMedium,
            fontFamily=FontFamily.Serif,fontWeight=FontWeight.Bold)
        HorizontalDivider(Modifier.weight(1f),color=stock.rule)
        Text(side,style=MaterialTheme.typography.labelMedium,color=stock.muted)
    }
}

/** Clipped fore-edge shared by index tabs and primary paper actions. */
internal val paperTab=CutCornerShape(topEnd=8.dp)
