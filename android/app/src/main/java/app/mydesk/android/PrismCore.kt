package app.mydesk.android

import android.animation.ValueAnimator
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlin.math.*
import kotlinx.serialization.json.JsonObject

/** Activity describes only a real turn. Reading models, costs and history never counts as a turn. */
internal enum class PrismPhase(val label:String, val focus:Float, val speed:Int) {
    Idle("待机",.07f,1),
    Listening("聆听",.29f,2),
    Gathering("汇聚",.93f,3),
    Executing("执行",.74f,5),
    Approval("等待批准",.36f,0),
    Complete("完成",.11f,2),
    Interrupted("已中止",.1f,0),
    Disconnected("连接中断",.08f,0),
    Failed("未完成",.1f,0);

    val transient get() = this==Complete || this==Interrupted || this==Failed
}

internal fun JsonObject.turnPhase():PrismPhase = when(text("state","")) {
    "approval" -> PrismPhase.Approval
    "queued" -> PrismPhase.Gathering
    "running" -> when {
        text("approval_id","").isNotBlank() -> PrismPhase.Approval
        rows("timeline").any { it.text("kind")=="tool" && it.text("status")=="running" } -> PrismPhase.Executing
        text("draft_seq","").isNotEmpty() || text("reply","").isNotEmpty() -> PrismPhase.Gathering
        else -> PrismPhase.Executing
    }
    "done" -> when {
        text("confirm_id","").isNotBlank() -> PrismPhase.Approval
        text("outcome","") in setOf("waiting","silent") -> PrismPhase.Idle
        text("outcome","") in setOf("failed","blocked","rejected","needs_review") -> PrismPhase.Failed
        else -> PrismPhase.Complete
    }
    "cancelled","interrupted","stopped" -> PrismPhase.Interrupted
    else -> PrismPhase.Failed
}

@Composable internal fun PrismCore(phase:PrismPhase, diameter:Dp, level:()->Int={0}) {
    val dark=prismDark()
    val c=MaterialTheme.colorScheme
    val lifecycle=LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active=lifecycle.value.isAtLeast(Lifecycle.State.STARTED) && ValueAnimator.areAnimatorsEnabled()
    val target=Modifier.size(diameter).testTag("prism-core-"+phase.name.lowercase())
        .semantics { stateDescription=phase.label }
    if(phase.speed==0 || !active) {
        val art=when(phase) {
            PrismPhase.Approval->PrismArt.GUARD
            PrismPhase.Listening->PrismArt.MIC
            PrismPhase.Gathering,PrismPhase.Executing->PrismArt.ACTIVE
            PrismPhase.Complete->PrismArt.ATTENTION
            else->PrismArt.CORE
        }
        val tint=when(phase) {
            PrismPhase.Approval -> if(dark)Color(0xFFFFBE62) else Color(0xFF985200)
            PrismPhase.Failed -> c.error
            PrismPhase.Disconnected,PrismPhase.Interrupted -> c.outline
            else -> null
        }
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(art.resource(dark)),
            null,target,colorFilter=tint?.let { ColorFilter.tint(it) })
        return
    }
    // Only read animation state in draw. One cached field per visible moving core.
    val compact=diameter.value<72
    val field=remember(compact,dark) { FiberField(compact,dark) }
    val time=rememberInfiniteTransition(label="fiberClock").animateFloat(
        0f,(2*PI).toFloat(),infiniteRepeatable(tween(18000,easing=LinearEasing)),label="orbit")
    // Limit costly field redraws on high refresh displays. Read state inside Canvas only.
    val frame by remember(time) { derivedStateOf { (time.value*540f/(2*PI).toFloat()).toInt() } }
    val convergence=animateFloatAsState(phase.focus,tween(540),label="convergence")
    val pulse=remember(phase){Animatable(0f)}
    LaunchedEffect(phase) { if(phase==PrismPhase.Complete) pulse.animateTo(1f,tween(980)) }
    Canvas(target) {
        val sound=if(phase==PrismPhase.Listening) sqrt(level().coerceIn(0,24000)/24000f) else 0f
        field.draw(this,frame*(2*PI/540).toFloat(),convergence.value,phase,sound,pulse.value)
    }
}

/** Curves on a unit sphere. Their projected positions, depth and signal peaks are updated together. */
private class FiberField(private val compact:Boolean, dark:Boolean) {
    private val count=if(compact) 24 else 72
    private val steps=if(compact) 40 else 84
    private val path=Path()
    private val line=Stroke(if(compact)1.9f else 1.28f)
    private val blue=if(dark)Color(0xFF319FFF) else Color(0xFF0064CB)
    private val ice=if(dark)Color(0xFF9ADAFF) else Color(0xFF168DE8)
    private val blend=if(dark) BlendMode.Plus else BlendMode.SrcOver
    private val s=FloatArray(steps+1){ sin(2*PI*it/steps).toFloat() }
    private val x=FloatArray(steps+1){ cos(2*PI*it/steps).toFloat() }
    private val bend=FloatArray(steps+1){ 2*x[it]*s[it] }
    private val waist=FloatArray(steps+1){ s[it].pow(6) }
    private val tilt=floatArrayOf(-.39f,.69f,-1.08f,.16f)
    private val latitude=floatArrayOf(.29f,-.49f,.77f,1.43f)
    private val offsets=FloatArray(count){ sin(it*17.137).toFloat()*.5f }
    private val signal=FloatArray(count){ (it*.618034f)%1f }
    private val phaseCos=FloatArray(count){cos(it*1.23f)}
    private val phaseSin=FloatArray(count){sin(it*1.23f)}

    fun draw(canvas:DrawScope,time:Float,focus:Float,state:PrismPhase,voice:Float,wave:Float)=with(canvas) {
        val radius=size.minDimension*(.412f+.011f*sin(2*time)+voice*.065f+.024f*(1-focus))
        val origin=center+Offset(radius*.07f,-radius*.06f)*(1-focus)
        val energy=if(state==PrismPhase.Listening)voice else focus
        val w=sin(time*2)
        val v=cos(time*2)
        for (i in 0 until count) {
            val family=i%4
            val f=offsets[i]
            val angle=tilt[family]+f*.16f+.09f*w
            val ca=cos(angle); val sa=sin(angle)
            val sag=latitude[family]+.25f*f+.112f*(phaseCos[i]*w+phaseSin[i]*v)
            val pinch=when(family){0->.77f+.215f*focus;3->0f;else->.96f*focus}
            val traveler=(((time*state.speed/(2*PI).toFloat()+signal[i])%1f)*steps).toInt()
            val scale=radius*(.981f+.034f*f)
            var point=Offset.Zero
            path.rewind()
            for (j in 0..steps) {
                val lat=(sag+(.26f+.11f*f)*bend[j]+.22f*(1-2*s[j]*s[j])*v)*(1-waist[j]*pinch)
                val y=s[j]*sin(lat)
                val depth=s[j]*cos(lat)
                val r=scale*(1+.028f*depth)
                val px=center.x+r*(x[j]*ca-y*sa)+depth*depth*(origin.x-center.x)
                val py=center.y+r*(x[j]*sa+y*ca)+depth*depth*(origin.y-center.y)
                if(j==0)path.moveTo(px,py) else path.lineTo(px,py)
                if(j==traveler)point=Offset(px,py)
            }
            val alpha=(if(compact).32f else .181f)*(1+f)*(if(family==0)1.65f else 1f)
            drawPath(path,if(i%5==0)ice else blue,alpha=(alpha*(1+.3f*energy)).coerceAtMost(.9f),style=line,blendMode=blend)
            if(i%7==0){
                drawCircle(blue,radius*.036f,point,.28f,blendMode=blend)
                drawCircle(ice,maxOf(.8f,radius*.012f),point,.92f,blendMode=blend)
            }
        }
        for(i in 1..8) drawCircle(blue,radius*(.011f*i)*(1+energy),origin,.1f,blendMode=blend)
        drawCircle(ice,radius*(.014f+.012f*energy),origin,.98f,blendMode=blend)
        if(state==PrismPhase.Complete && wave in .001f..1f) {
            drawCircle(ice,radius*wave,center,(1-wave)*.85f,style=line)
        }
    }
}
