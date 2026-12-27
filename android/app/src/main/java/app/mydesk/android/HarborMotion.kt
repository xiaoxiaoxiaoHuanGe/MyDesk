package app.mydesk.android

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// All motion uses Compose's duration scale. No extra jobs in a launcher, service or ViewModel.
@Composable
internal fun HarborSelectionMark(selected:Boolean, width:Dp) {
    val fraction by animateFloatAsState(if(selected)1f else 0f,tween(175),label="selection")
    Spacer(Modifier.size(width,3.dp).graphicsLayer {
        scaleX=fraction
        alpha=fraction
    }.background(MaterialTheme.colorScheme.primary,CircleShape))
}

@Composable
internal fun Modifier.harborDisclosure(expanded: Boolean):Modifier {
    val angle by animateFloatAsState(if(expanded)90f else 0f,tween(160),label="disclosure")
    return rotate(angle)
}

@Composable
internal fun Modifier.harborResize():Modifier {
    if (!isHarbor()) return this
    return animateContentSize(animationSpec=tween(190))
}

@Composable
internal fun Modifier.harborSelection(active:Boolean):Modifier {
    val scale by animateFloatAsState(if(active)1.03f else .95f,
        spring(dampingRatio=.78f,stiffness=580f),label="navScale")
    return graphicsLayer {scaleX=scale;scaleY=scale}
}

// Change the opacity of the current value only. No second copy of a message or click target.
@Composable
internal fun Modifier.harborReveal(value:String):Modifier {
    val progress = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if(previous != value) {
            previous=value
            progress.snapTo(.48f)
            progress.animateTo(1f,tween(200))
        }
    }
    return graphicsLayer {alpha=progress.value}
}

@Composable
internal fun Modifier.harborBeacon():Modifier {
    val light = rememberInfiniteTransition(label="lamp")
    val brightness by light.animateFloat(.72f,1f,
        infiniteRepeatable(tween(1100, easing=FastOutSlowInEasing),RepeatMode.Reverse),label="light")
    return graphicsLayer {alpha=brightness}
}
