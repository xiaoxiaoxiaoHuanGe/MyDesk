package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable internal fun deskPanelShape():RoundedCornerShape=RoundedCornerShape(
    when(LocalDeskStyle.current) {DeskStyle.PRISM->14.dp;DeskStyle.HARBOR->19.dp;DeskStyle.PAPER->9.dp})

@Composable internal fun deskActionShape():androidx.compose.ui.graphics.Shape = when(LocalDeskStyle.current) {
    DeskStyle.PRISM->RoundedCornerShape(10.dp)
    DeskStyle.PAPER->paperTab
    DeskStyle.HARBOR->RoundedCornerShape(18.dp)
}

@Composable internal fun deskPanelColor():Color {
    val c=MaterialTheme.colorScheme
    return c.surface
}

@Composable internal fun deskPanelBorder():BorderStroke {
    val c=MaterialTheme.colorScheme
    if(isPrism()) return BorderStroke(1.dp,c.outlineVariant)
    if(isHarbor()) return BorderStroke(1.dp,c.outlineVariant.copy(alpha=.58f))
    return BorderStroke(.8.dp,paperStock().rule)
}

@Composable internal fun deskPanelElevation():Float=0f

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
    val shape=deskActionShape()
    val container=when { !selected->colors.surfaceVariant;LocalDeskStyle.current!=DeskStyle.PAPER->colors.primary;else->paperStock().slip }
    val foreground=when { !selected->colors.onSurface;LocalDeskStyle.current!=DeskStyle.PAPER->colors.onPrimary;else->paperStock().accent }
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
