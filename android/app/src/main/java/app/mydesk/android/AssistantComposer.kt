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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
    voiceModifier: Modifier = Modifier,
    levels: List<Int> = emptyList(),
    cancelling: Boolean = false,
    onCancel: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val recording = recordingStatus != null
    val canSend = !busy && !recording && value.isNotBlank()
    val inputState = remember { MutableInteractionSource() }
    val focused by inputState.collectIsFocusedAsState()
    val border = when {
        cancelling -> colors.error
        recording -> colors.primary
        focused -> colors.primary
        else -> colors.outlineVariant
    }
    val shellShape=RoundedCornerShape(27.dp)
    val shellColor=MaterialTheme.colorScheme.surface
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = shellColor,
        shape = shellShape,
        border = BorderStroke(1.dp,border),
        shadowElevation=2.dp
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
                    else onClick(if (recording) "发送语音" else "开始录音") {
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
                        if (cancelling) colors.errorContainer else Color(0xFFEADBC7),
                        CircleShape
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    if (recording) {
                        Box(Modifier.size(15.dp).background(if (cancelling) colors.error else Color(0xFF765137), RoundedCornerShape(3.dp)))
                    } else {
                        Icon(
                            painterResource(R.drawable.shortcut_voice), contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = Color(0xFF765137).copy(alpha = if (busy) .38f else 1f)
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
                Row(center, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val ink = if (cancelling) colors.error else colors.primary
                    LiveBars(levels, ink, Modifier.weight(1f).height(32.dp))
                    Text(recordingStatus, color = ink, style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center)
                }
            }
            if (recording && onCancel != null) {
                IconButton(onClick = onCancel) {
                    Icon(Icons.Default.Close, "取消录音")
                }
            } else IconButton(onClick = onSend, enabled = canSend, modifier = Modifier.size(48.dp)) {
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
