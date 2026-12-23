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

@Composable internal fun deskPanelShape(skin:String=LocalDeskSkin.current):RoundedCornerShape=when(skin) {
    "air" -> RoundedCornerShape(23.dp)
    "iris" -> RoundedCornerShape(topStart=24.dp,topEnd=24.dp,bottomEnd=9.dp,bottomStart=24.dp)
    "glass" -> RoundedCornerShape(17.dp)
    "ink" -> RoundedCornerShape(14.dp)
    else -> RoundedCornerShape(19.dp)
}

@Composable internal fun deskPanelColor(skin:String=LocalDeskSkin.current):Color {
    val c=MaterialTheme.colorScheme
    return when(skin) {
        "air" -> c.surface
        "iris" -> c.surfaceContainerLow
        "glass" -> c.surface.copy(alpha=.78f)
        "ink" -> c.surface.copy(alpha=.94f)
        else -> c.surface
    }
}

@Composable internal fun deskPanelBorder(skin:String=LocalDeskSkin.current):BorderStroke {
    val c=MaterialTheme.colorScheme
    val color=when(skin) {
        "air" -> c.primary.copy(alpha=.12f)
        "iris" -> c.secondary.copy(alpha=.2f)
        "glass" -> Color(0xFF59DFFF).copy(alpha=.56f)
        "ink" -> Color(0xFF8AC8A5).copy(alpha=.26f)
        else -> Color(0xFFB99A78).copy(alpha=.22f)
    }
    return BorderStroke(if(skin=="glass") 1.dp else .8.dp,color)
}

@Composable internal fun deskPanelElevation(skin:String=LocalDeskSkin.current):Float=when(skin) {
    "paper" -> 2f
    "air" -> 1f
    "iris" -> 2f
    "glass" -> 8f
    else -> 1f
}

@Composable internal fun DeskThemePanel(
    modifier:Modifier=Modifier,
    contentPadding:PaddingValues=PaddingValues(15.dp),
    content:@Composable ColumnScope.()->Unit
) {
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val shape=deskPanelShape(skin)
    Surface(
        modifier=modifier.fillMaxWidth().then(if(skin=="glass") Modifier.shadow(7.dp,shape) else Modifier),
        shape=shape,
        color=deskPanelColor(skin),
        border=deskPanelBorder(skin),
        shadowElevation=deskPanelElevation(skin).dp
    ) {
        Column(
            Modifier.fillMaxWidth().drawBehind {
                when(skin) {
                    "iris" -> drawLine(
                        Brush.verticalGradient(listOf(Color(0xFFB58BEA),Color(0xFFE7B9D9))),
                        Offset(0f,0f),Offset(0f,size.height),3.dp.toPx()
                    )
                    "ink" -> drawLine(
                        Brush.verticalGradient(listOf(Color(0xFF79B69A),Color(0xFFB5C58A))),
                        Offset(0f,0f),Offset(0f,size.height),3.dp.toPx()
                    )
                    "glass" -> drawLine(
                        Color(0xFF91E9FF).copy(alpha=.65f),Offset(0f,0f),
                        Offset(size.width*.46f,0f),1.dp.toPx()
                    )
                }
            }.padding(contentPadding),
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
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val shape=when(skin) {
        "air" -> RoundedCornerShape(18.dp)
        "iris" -> RoundedCornerShape(topStart=14.dp,topEnd=14.dp,bottomEnd=5.dp,bottomStart=14.dp)
        "glass" -> RoundedCornerShape(12.dp)
        "ink" -> RoundedCornerShape(10.dp)
        else -> RoundedCornerShape(18.dp)
    }
    val container=when(skin) {
        "paper" -> if(selected) Color(0xFF67452F) else Color(0xFFF1E8DB)
        "air" -> if(selected) Color(0xFF1677D2) else Color(0xFFE4F1FC)
        "iris" -> if(selected) Color(0xFF7547BD) else Color(0xFFECE4F8)
        "glass" -> if(selected) Color(0xFF05BDEB) else Color(0xFF173B61).copy(alpha=.84f)
        else -> if(selected) Color(0xFF319A6B) else Color(0xFF1C3C35)
    }
    val foreground=when(skin) {
        "glass" -> if(selected) Color(0xFF05233A) else Color(0xFFE2F8FF)
        "ink" -> Color(0xFFF0F7F1)
        else -> if(selected) Color.White else colors.onSurface
    }
    val outline=when {
        skin=="glass" -> BorderStroke(1.dp,Color(0xFF6BE7FF).copy(alpha=if(selected) .9f else .25f))
        skin=="ink" && !selected -> BorderStroke(1.dp,Color(0xFF8AC8A5).copy(alpha=.16f))
        else -> null
    }
    Surface(
        onClick=onClick,
        enabled=enabled,
        modifier=modifier.heightIn(min=34.dp).then(if(skin=="glass" && selected) Modifier.shadow(5.dp,shape) else Modifier),
        shape=shape,color=container,border=outline,
        shadowElevation=if(skin=="paper" && selected) 1.dp else 0.dp
    ) {
        Box(Modifier.padding(horizontal=11.dp,vertical=8.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
            Text(label,color=foreground,style=MaterialTheme.typography.labelMedium,
                fontWeight=if(selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                maxLines=1)
        }
    }
}

@Composable internal fun DeskThemeMark(modifier:Modifier=Modifier) {
    val skin=LocalDeskSkin.current
    val tint=when(skin) {
        "paper" -> Color(0xFF704A31)
        "air" -> Color(0xFF1675D2)
        "iris" -> Color(0xFF7047B7)
        else -> Color.White
    }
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

@Composable internal fun DeskThemeBackground(skin:String,dark:Boolean,modifier:Modifier=Modifier) {
    Canvas(modifier) {
        val w=size.width
        val h=size.height
        when(skin) {
            "air" -> {
                drawRect(Brush.verticalGradient(if(dark) listOf(Color(0xFF142B41),Color(0xFF0E1D2D)) else listOf(Color(0xFFEAF5FF),Color(0xFFF9FCFF)),0f,h))
                val cloud=Color.White.copy(alpha=if(dark) .035f else .44f)
                drawOval(cloud,Offset(w*.62f,-h*.07f),Size(w*.55f,h*.17f))
                drawOval(cloud,Offset(-w*.18f,h*.34f),Size(w*.52f,h*.15f))
            }
            "iris" -> {
                drawRect(Brush.verticalGradient(if(dark) listOf(Color(0xFF272137),Color(0xFF1C1928)) else listOf(Color(0xFFF7F3FD),Color(0xFFF0ECF7)),0f,h))
                drawCircle(Color(0xFFB99BE8).copy(alpha=if(dark) .035f else .075f),h*.38f,Offset(w*.96f,h*.22f))
                drawCircle(Color(0xFFE8C8E7).copy(alpha=if(dark) .025f else .07f),h*.26f,Offset(w*.06f,h*.7f))
            }
            "glass" -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF07172A),Color(0xFF102A47),Color(0xFF081A2D)),0f,h))
                drawCircle(Color(0xFF126C9D).copy(alpha=.13f),h*.55f,Offset(w*.92f,h*.14f))
                drawCircle(Color(0xFF3A6DA4).copy(alpha=.08f),h*.38f,Offset(w*.08f,h*.48f))
                val line=Path().apply {moveTo(-w*.1f,h*.26f);cubicTo(w*.35f,h*.12f,w*.6f,h*.52f,w*1.08f,h*.18f)}
                drawPath(line,Color(0xFF4CCFF4).copy(alpha=.08f),style=Stroke(width=14.dp.toPx(),cap=StrokeCap.Round))
                drawPath(line,Color(0xFF65DFFF).copy(alpha=.18f),style=Stroke(width=1.dp.toPx(),cap=StrokeCap.Round))
            }
            "ink" -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF0C211B),Color(0xFF102D25)),0f,h))
                drawCircle(Color(0xFFE8D8A6).copy(alpha=.08f),h*.13f,Offset(w*.82f,h*.13f))
                val ridge=Path().apply {moveTo(0f,h*.78f);lineTo(w*.2f,h*.68f);lineTo(w*.43f,h*.76f);lineTo(w*.66f,h*.61f);lineTo(w,h*.72f);lineTo(w,h);lineTo(0f,h);close()}
                drawPath(ridge,Color(0xFF1B4033).copy(alpha=.58f))
                for(i in 0..24) {
                    val x=w*(i/24f)
                    val base=h*(.84f+(i%3)*.025f)
                    val ht=h*(.09f+(i%4)*.022f)
                    val pine=Path().apply {
                        moveTo(x,base-ht);lineTo(x-ht*.28f,base-ht*.54f);lineTo(x-ht*.12f,base-ht*.54f)
                        lineTo(x-ht*.36f,base-ht*.2f);lineTo(x-ht*.12f,base-ht*.2f);lineTo(x,base)
                        lineTo(x+ht*.12f,base-ht*.2f);lineTo(x+ht*.36f,base-ht*.2f)
                        lineTo(x+ht*.12f,base-ht*.54f);lineTo(x+ht*.28f,base-ht*.54f);close()
                    }
                    drawPath(pine,Color(0xFF071A15).copy(alpha=.32f))
                }
            }
        }
    }
}

@Composable internal fun DeskThemeHeaderArt(
    skin:String=LocalDeskSkin.current,
    dark:Boolean=false,
    modifier:Modifier=Modifier
) {
    Canvas(modifier) {
        val w=size.width
        val h=size.height
        when(skin) {
            "air" -> {
                drawRect(Brush.verticalGradient(if(dark) listOf(Color(0xFF19364F),Color(0xFF10263B)) else listOf(Color(0xFF78C5F6),Color(0xFFEAF7FF)),0f,h))
                val cloud=Color.White.copy(alpha=if(dark) .13f else .64f)
                drawOval(cloud,Offset(w*.52f,-h*.2f),Size(w*.56f,h*.64f))
                drawOval(cloud.copy(alpha=if(dark) .17f else .72f),Offset(w*.68f,-h*.08f),Size(w*.34f,h*.48f))
                drawOval(Color(0xFFD8F0FF).copy(alpha=if(dark) .08f else .7f),Offset(-w*.14f,h*.52f),Size(w*.7f,h*.55f))
                drawOval(cloud.copy(alpha=if(dark) .11f else .58f),Offset(w*.12f,h*.55f),Size(w*.45f,h*.38f))
                drawOval(Color(0xFFB8E2FF).copy(alpha=if(dark) .06f else .22f),Offset(w*.77f,h*.4f),Size(w*.36f,h*.5f))
            }
            "iris" -> {
                drawRect(Brush.verticalGradient(if(dark) listOf(Color(0xFF322941),Color(0xFF211B2C)) else listOf(Color(0xFFD9CFF0),Color(0xFFF8F3FF)),0f,h))
                drawCircle(Color.White.copy(alpha=if(dark) .06f else .35f),h*.72f,Offset(w*.87f,h*.1f))
                drawCircle(Color(0xFFB99BE8).copy(alpha=if(dark) .08f else .16f),h*.58f,Offset(w*.98f,h*.55f))
                val centers=listOf(Offset(w*.83f,h*.28f),Offset(w*.93f,h*.48f),Offset(w*.71f,h*.58f))
                centers.forEachIndexed {index,center->
                    val radius=h*(.19f-index*.025f)
                    drawLine(Color(0xFF8D79A9).copy(alpha=.42f),Offset(center.x,center.y+radius*.35f),
                        Offset(center.x-w*.035f,h*1.08f),2.dp.toPx())
                    for(petal in 0..5) {
                        val a=petal*Math.PI/3.0
                        val cx=center.x+cos(a).toFloat()*radius*.45f
                        val cy=center.y+sin(a).toFloat()*radius*.45f
                        drawOval(
                            Brush.verticalGradient(if(dark) listOf(Color(0xFF8E70B7).copy(alpha=.5f),Color(0xFFB18DC8).copy(alpha=.32f)) else listOf(Color(0xFFB68CE0).copy(alpha=.78f),Color(0xFFE9C9F1).copy(alpha=.62f))),
                            Offset(cx-radius*.24f,cy-radius*.46f),Size(radius*.48f,radius*.92f)
                        )
                    }
                    drawCircle(Color(0xFFE8C78A),radius*.18f,center)
                }
            }
            "glass" -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF07182E),Color(0xFF17395F),Color(0xFF0B213A)),0f,h))
                drawCircle(Color(0xFF2A8FC5).copy(alpha=.2f),h*.72f,Offset(w*.9f,h*.3f))
                val trails=listOf(
                    Path().apply {moveTo(-w*.08f,h*.82f);cubicTo(w*.25f,h*.15f,w*.52f,h*1.12f,w*1.08f,h*.28f)},
                    Path().apply {moveTo(-w*.05f,h*.58f);cubicTo(w*.28f,h*.95f,w*.55f,h*.04f,w*1.04f,h*.66f)},
                    Path().apply {moveTo(w*.2f,h*1.12f);cubicTo(w*.46f,h*.32f,w*.74f,h*.8f,w*1.08f,h*.12f)}
                )
                trails.forEachIndexed {index,path->
                    drawPath(path,Color(0xFF25C7F3).copy(alpha=.11f),style=Stroke(width=(12-index*2).dp.toPx(),cap=StrokeCap.Round))
                    drawPath(path,Color(0xFF68E5FF).copy(alpha=.54f-index*.1f),style=Stroke(width=(1.8-index*.25).dp.toPx(),cap=StrokeCap.Round))
                }
                drawCircle(Color(0xFF72E9FF).copy(alpha=.32f),h*.045f,Offset(w*.8f,h*.29f))
            }
            "ink" -> {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF173E35),Color(0xFF0A211D)),0f,h))
                drawCircle(Color(0xFFE9D8A8).copy(alpha=.2f),h*.12f,Offset(w*.76f,h*.28f))
                val far=Path().apply {moveTo(0f,h*.72f);lineTo(w*.24f,h*.34f);lineTo(w*.43f,h*.62f);lineTo(w*.66f,h*.25f);lineTo(w,h*.7f);lineTo(w,h);lineTo(0f,h);close()}
                val near=Path().apply {moveTo(0f,h*.82f);lineTo(w*.2f,h*.58f);lineTo(w*.4f,h*.76f);lineTo(w*.67f,h*.47f);lineTo(w,h*.78f);lineTo(w,h);lineTo(0f,h);close()}
                drawPath(far,Color(0xFF527C69).copy(alpha=.48f))
                drawPath(near,Color(0xFF0B2D25).copy(alpha=.88f))
                for(i in 0..18) {
                    val x=w*(i/18f)
                    val base=h*(.78f+(i%4)*.035f)
                    val height=h*(.19f+(i%3)*.035f)
                    val tree=Path().apply {
                        moveTo(x,base-height);lineTo(x-height*.23f,base-height*.56f)
                        lineTo(x-height*.12f,base-height*.56f);lineTo(x-height*.31f,base-height*.22f)
                        lineTo(x-height*.13f,base-height*.22f);lineTo(x,base)
                        lineTo(x+height*.13f,base-height*.22f);lineTo(x+height*.31f,base-height*.22f)
                        lineTo(x+height*.12f,base-height*.56f);lineTo(x+height*.23f,base-height*.56f);close()
                    }
                    drawPath(tree,Color(0xFF071E19).copy(alpha=.86f))
                }
            }
            else -> {
                drawRect(Brush.verticalGradient(if(dark) listOf(Color(0xFF38332E),Color(0xFF272521)) else listOf(Color(0xFFF8EBDD),Color(0xFFF2E7D9)),0f,h))
            }
        }
    }
}
