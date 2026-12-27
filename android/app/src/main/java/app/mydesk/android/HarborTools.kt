package app.mydesk.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// Remove the low-opacity rectangular haze around the network nodes on the night surface.
internal val networkCutout = ColorFilter.colorMatrix(ColorMatrix().apply {
    this[3, 3] = 1.2f
    this[3, 4] = -51f
})

@Composable
internal fun HarborToolTitle(appearance: () -> Unit, settings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
        IconButton(appearance) { Image(painterResource(R.drawable.harbor_palette),"外观主题",Modifier.size(31.dp)) }
        Text("工具", Modifier.weight(1f).semantics { heading() }, textAlign=TextAlign.Center,
            style=MaterialTheme.typography.headlineSmall)
        IconButton(onClick=settings) {
            Image(painterResource(R.drawable.harbor_settings), "设置", Modifier.size(31.dp))
        }
    }
}

@Composable
internal fun HarborFeaturedTools(stepCaption: String, board: DeltaBoard, steps: ()->Unit, delta: ()->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 306.dp || LocalDensity.current.fontScale > 1.25f
        val caption = if (board.items.isEmpty()) "暂无制造行情"
            else (if(board.stale) "旧数据 · " else "") + "总利润\n" + coins(board.total) + " 哈夫币"
        @Composable fun stepTile(modifier: Modifier) {
            FeaturedTool("微信步数", stepCaption, R.drawable.harbor_steps, false, stacked, modifier, steps)
        }
        @Composable fun deltaTile(modifier: Modifier) {
            FeaturedTool(DeltaTitle, caption, R.drawable.harbor_delta, board.stale && board.items.isNotEmpty(),
                stacked, modifier, delta)
        }
        if (stacked) {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                stepTile(Modifier.fillMaxWidth())
                deltaTile(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                stepTile(Modifier.weight(1f).fillMaxHeight())
                deltaTile(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun FeaturedTool(title: String, caption: String, art: Int, stale: Boolean,
                         stacked: Boolean, modifier: Modifier, onClick: ()->Unit) {
    val c = MaterialTheme.colorScheme
    val steps = art == R.drawable.harbor_steps
    val tint = if (steps) c.primary else c.tertiary
    val tile = if (steps) "harbor-steps" else "harbor-delta"
    Surface(onClick=onClick,modifier=modifier.testTag(tile),shape=RoundedCornerShape(22.dp),color=c.surface) {
        val panel=Modifier.background(Brush.verticalGradient(listOf(tint.copy(alpha=.11f),c.surface)))
            .padding(horizontal=11.dp,vertical=13.dp)
        val illustration: @Composable () -> Unit = {
            Image(painterResource(art),null,Modifier.size(if (stacked) 78.dp else 94.dp))
        }
        val label: @Composable (Modifier) -> Unit = { labelModifier ->
            Column(labelModifier, horizontalAlignment=if (stacked) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text(caption,style=MaterialTheme.typography.bodySmall,
                    textAlign=if(stacked) TextAlign.Start else TextAlign.Center,
                    color=if(stale) c.tertiary else c.onSurfaceVariant)
            }
        }
        if (stacked) {
            Row(panel,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                illustration()
                label(Modifier.weight(1f))
            }
        } else {
            Column(panel,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(7.dp)) {
                illustration()
                label(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun HarborUtilities(content: @Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surface) {
        Column(content=content)
    }
}

@Composable
internal fun HarborUtility(art: Int, title: String, detail: String, warning: Boolean=false,
                           last: Boolean=false, onClick: ()->Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).heightIn(min=68.dp)
        .padding(horizontal=15.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(13.dp)) {
        Image(painterResource(art), null, Modifier.size(37.dp),
            colorFilter=if (art == R.drawable.harbor_network) networkCutout else null)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
            Text(title, style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            Text(detail, style=MaterialTheme.typography.bodySmall,
                color=if(warning) c.tertiary else c.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.harbor_chevron),null,Modifier.size(14.dp),tint=c.onSurfaceVariant)
    }
    if (!last) HorizontalDivider(Modifier.padding(start=64.dp,end=15.dp),color=c.outlineVariant.copy(alpha=.6f))
}
