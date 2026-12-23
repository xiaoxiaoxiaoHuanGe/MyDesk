package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun AssistantComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    busy: Boolean,
    recordingStatus: String?,
    onVoiceClick: () -> Unit,
    voiceModifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val skin=LocalDeskSkin.current
    val recording = recordingStatus != null
    val canSend = !busy && !recording && value.isNotBlank()
    val inputState = remember { MutableInteractionSource() }
    val focused by inputState.collectIsFocusedAsState()
    val border = when {
        recording -> colors.error
        focused -> colors.primary
        else -> colors.outlineVariant
    }
    val shellShape=when(skin) {
        "air" -> RoundedCornerShape(28.dp)
        "iris" -> RoundedCornerShape(topStart=25.dp,topEnd=25.dp,bottomEnd=10.dp,bottomStart=25.dp)
        "glass" -> RoundedCornerShape(16.dp)
        "ink" -> RoundedCornerShape(14.dp)
        else -> RoundedCornerShape(27.dp)
    }
    val shellColor=when(skin) {
        "glass" -> Color(0xFF102B48).copy(alpha=.96f)
        "ink" -> Color(0xFF15382F)
        "iris" -> Color(0xFFF4EFFB)
        "air" -> Color(0xFFF5FAFF)
        else -> Color(0xFFFFFCF6)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = shellColor,
        shape = shellShape,
        border = BorderStroke(if(skin=="glass") 1.2.dp else 1.dp,if(recording) colors.error else if(focused) colors.primary else border),
        shadowElevation=if(skin=="glass") 7.dp else if(skin=="paper"||skin=="air") 2.dp else 0.dp
    ) {
        Row(
            Modifier.fillMaxWidth().padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                modifier = Modifier.size(48.dp).semantics {
                    role = Role.Button
                    contentDescription = if (recording) "结束录音" else "语音输入"
                    if (busy) disabled()
                    else onClick(if (recording) "转写语音" else "开始录音") {
                        onVoiceClick()
                        true
                    }
                }.onKeyEvent { event ->
                    val activate = event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter
                    if (!busy && activate && event.type == KeyEventType.KeyUp) {
                        onVoiceClick()
                        true
                    } else false
                }.focusable(enabled = !busy).then(voiceModifier),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(44.dp).background(
                        if (recording) colors.errorContainer else when(skin) {
                            "paper" -> Color(0xFFEADBC7)
                            "air" -> Color(0xFFD8EDFF)
                            "iris" -> Color(0xFFE4D8F5)
                            "glass" -> Color(0xFF1C6089)
                            else -> Color(0xFF285F4B)
                        },
                        CircleShape
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    if (recording) {
                        Box(Modifier.size(15.dp).background(colors.onErrorContainer, RoundedCornerShape(3.dp)))
                    } else {
                        Icon(
                            painterResource(R.drawable.shortcut_voice), contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = when(skin) {
                                "glass","ink" -> Color(0xFFBDEEFF)
                                "paper" -> Color(0xFF765137)
                                "air" -> Color(0xFF1677D2)
                                "iris" -> Color(0xFF7547BD)
                                else -> colors.onSecondaryContainer
                            }.copy(alpha = if (busy) .38f else 1f)
                        )
                    }
                }
            }
            val center = Modifier.weight(1f).align(Alignment.CenterVertically).heightIn(min = 48.dp)
            if (recordingStatus == null) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = center.testTag("assistant-draft").semantics { contentDescription = "发给 MyAgent 的指令" },
                    enabled = !busy,
                    interactionSource = inputState,
                    maxLines = if (LocalConfiguration.current.screenHeightDp < 550) 2 else 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 7.dp), contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty()) Text("输入指令…", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge)
                            field()
                        }
                    }
                )
            } else {
                Box(center, contentAlignment = Alignment.Center) {
                    Text(recordingStatus, color = colors.error, style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center)
                }
            }
            IconButton(onClick = onSend, enabled = canSend, modifier = Modifier.size(48.dp)) {
                Box(
                    modifier = Modifier.size(44.dp).background(
                        if (canSend) colors.primary else colors.onSurface.copy(alpha = .10f), CircleShape
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(R.drawable.assistant_send), contentDescription = "发送",
                        modifier = Modifier.size(23.dp),
                        tint = if (canSend) colors.onPrimary else colors.onSurface.copy(alpha = .38f)
                    )
                }
            }
        }
    }
}
