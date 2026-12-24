package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

@Composable internal fun deskPanelShape():RoundedCornerShape=RoundedCornerShape(19.dp)

@Composable internal fun deskPanelColor():Color {
    val c=MaterialTheme.colorScheme
    return c.surface
}

@Composable internal fun deskPanelBorder():BorderStroke {
    val c=MaterialTheme.colorScheme
    val color=Color(0xFFB99A78).copy(alpha=.22f)
    return BorderStroke(.8.dp,color)
}

@Composable internal fun deskPanelElevation():Float=2f

@Composable internal fun DeskThemePanel(
    modifier:Modifier=Modifier,
    contentPadding:PaddingValues=PaddingValues(15.dp),
    content:@Composable ColumnScope.()->Unit
) {
    val colors=MaterialTheme.colorScheme
    val shape=deskPanelShape()
    Surface(
        modifier=modifier.fillMaxWidth(),
        shape=shape,
        color=deskPanelColor(),
        border=deskPanelBorder(),
        shadowElevation=deskPanelElevation().dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(contentPadding),
            content=content
        )
    }
}

@Composable internal fun DeskThemeChip(
    label:String,
    selected:Boolean,
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    enabled:Boolean=true
) {
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(18.dp)
    val container=if(selected) Color(0xFF67452F) else colors.surfaceVariant
    val foreground=if(selected) Color.White else colors.onSurface
    Surface(
        onClick=onClick,
        enabled=enabled,
        modifier=modifier.heightIn(min=34.dp),
        shape=shape,color=container,border=null,
        shadowElevation=if(selected) 1.dp else 0.dp
    ) {
        Box(Modifier.padding(horizontal=11.dp,vertical=8.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
            Text(label,color=foreground,style=MaterialTheme.typography.labelMedium,
                fontWeight=if(selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                maxLines=1)
        }
    }
}

@Composable internal fun DeskThemeMark(modifier:Modifier=Modifier) {
    val tint=MaterialTheme.colorScheme.tertiary
    Column(modifier.size(29.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(12.dp).background(tint,RoundedCornerShape(4.dp)))
            Box(Modifier.size(12.dp).background(tint,RoundedCornerShape(4.dp)))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(12.dp).background(tint,RoundedCornerShape(4.dp)))
            Box(Modifier.size(12.dp).background(tint,RoundedCornerShape(4.dp)))
        }
    }
}
