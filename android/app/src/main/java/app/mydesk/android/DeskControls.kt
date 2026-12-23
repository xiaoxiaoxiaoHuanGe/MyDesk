package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight

/** Shared form controls keep the same appearance in pages, sheets, and account dialogs. */
@Composable internal fun DeskTextField(
    value: String,onValueChange: (String)->Unit,modifier: Modifier=Modifier,
    enabled: Boolean=true,label: (@Composable ()->Unit)?=null,
    placeholder: (@Composable ()->Unit)?=null,suffix: (@Composable ()->Unit)?=null,trailingIcon: (@Composable ()->Unit)?=null,
    supportingText: (@Composable ()->Unit)?=null,isError: Boolean=false,
    visualTransformation: VisualTransformation=VisualTransformation.None,
    keyboardOptions: KeyboardOptions=KeyboardOptions.Default,
    singleLine: Boolean=false,maxLines: Int=if(singleLine) 1 else Int.MAX_VALUE,minLines: Int=1
) {
    val skin=LocalDeskSkin.current
    val colors=MaterialTheme.colorScheme
    val fieldShape=when(skin) {
        "air" -> RoundedCornerShape(22.dp)
        "iris" -> RoundedCornerShape(topStart=20.dp,topEnd=20.dp,bottomEnd=8.dp,bottomStart=20.dp)
        "glass" -> RoundedCornerShape(13.dp)
        "ink" -> RoundedCornerShape(11.dp)
        else -> RoundedCornerShape(17.dp)
    }
    OutlinedTextField(value,onValueChange,modifier=modifier,enabled=enabled,label=label,
        placeholder=placeholder,suffix=suffix,trailingIcon=trailingIcon,supportingText=supportingText,isError=isError,
        visualTransformation=visualTransformation,keyboardOptions=keyboardOptions,
        singleLine=singleLine,maxLines=maxLines,minLines=minLines,shape=fieldShape,
        colors=OutlinedTextFieldDefaults.colors(
            focusedBorderColor=colors.primary,
            unfocusedBorderColor=if(skin=="glass") Color(0xFF4CCDEB).copy(alpha=.5f) else colors.outlineVariant,
            focusedContainerColor=deskPanelColor(skin),
            unfocusedContainerColor=deskPanelColor(skin)))
}

@Composable internal fun DeskButton(onClick: ()->Unit,modifier: Modifier=Modifier,
    enabled: Boolean=true,content: @Composable RowScope.()->Unit) {
    val skin=LocalDeskSkin.current
    val shape=when(skin) {
        "air" -> RoundedCornerShape(22.dp)
        "iris" -> RoundedCornerShape(topStart=18.dp,topEnd=18.dp,bottomEnd=7.dp,bottomStart=18.dp)
        "glass" -> RoundedCornerShape(13.dp)
        "ink" -> RoundedCornerShape(11.dp)
        else -> RoundedCornerShape(18.dp)
    }
    Button(onClick,modifier=modifier.heightIn(min=48.dp),enabled=enabled,
        shape=shape,colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.primary,
            contentColor=MaterialTheme.colorScheme.onPrimary),
        contentPadding=PaddingValues(horizontal=20.dp,vertical=12.dp),content=content)
}

@Composable internal fun DeskOutlinedButton(onClick: ()->Unit,modifier: Modifier=Modifier,
    enabled: Boolean=true,content: @Composable RowScope.()->Unit) {
    val skin=LocalDeskSkin.current
    val shape=when(skin) {
        "air" -> RoundedCornerShape(22.dp)
        "iris" -> RoundedCornerShape(topStart=18.dp,topEnd=18.dp,bottomEnd=7.dp,bottomStart=18.dp)
        "glass" -> RoundedCornerShape(13.dp)
        "ink" -> RoundedCornerShape(11.dp)
        else -> RoundedCornerShape(18.dp)
    }
    OutlinedButton(onClick,modifier=modifier.heightIn(min=48.dp),enabled=enabled,
        shape=shape,border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.65f)),
        contentPadding=PaddingValues(horizontal=18.dp,vertical=12.dp),content=content)
}

@Composable internal fun DeskSettingRow(title: String,subtitle: String,onClick: ()->Unit,enabled: Boolean=true,
    icon: androidx.compose.ui.graphics.vector.ImageVector?=null) {
    val skin=LocalDeskSkin.current
    val shape=deskPanelShape(skin)
    Surface(onClick=onClick,enabled=enabled,shape=shape,color=deskPanelColor(skin),
        border=deskPanelBorder(skin),shadowElevation=deskPanelElevation(skin).dp,
        modifier=Modifier.fillMaxWidth().heightIn(min=64.dp)) {
        Row(Modifier.padding(horizontal=if(icon==null) 16.dp else 0.dp,vertical=10.dp),
            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(icon!=null) {
                val palette=MaterialTheme.colorScheme
                val skin=LocalDeskSkin.current
                val tile=when(skin) {
                    "glass" -> Color(0xFF1B648A)
                    "ink" -> Color(0xFF285F49)
                    "air" -> palette.primaryContainer
                    "iris" -> Color(0xFFE5D8F4)
                    "paper" -> Color(0xFFE9D9C6)
                    else -> null
                }
                val tint=when(skin) {
                    "glass","ink" -> Color(0xFFBCEFFF)
                    "air" -> palette.onPrimaryContainer
                    "iris" -> Color(0xFF7547BD)
                    "paper" -> Color(0xFF765137)
                    else -> palette.onSurfaceVariant
                }
                val style=if(tile==null) Modifier.size(24.dp)
                    else Modifier.size(36.dp).background(tile,MaterialTheme.shapes.small).padding(8.dp)
                Icon(icon,null,modifier=style,tint=tint)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,style=MaterialTheme.typography.titleSmall)
                if(subtitle.isNotEmpty()) Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(icon!=null) Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight,null,
                tint=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.size(24.dp))
        }
    }
}
