package app.mydesk.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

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
    val colors=MaterialTheme.colorScheme
    val fieldShape=RoundedCornerShape(when {isPrism()->11.dp;isHarbor()->17.dp;else->8.dp})
    OutlinedTextField(value,onValueChange,modifier=modifier,enabled=enabled,label=label,
        placeholder=placeholder,suffix=suffix,trailingIcon=trailingIcon,supportingText=supportingText,isError=isError,
        visualTransformation=visualTransformation,keyboardOptions=keyboardOptions,
        singleLine=singleLine,maxLines=maxLines,minLines=minLines,shape=fieldShape,
        colors=OutlinedTextFieldDefaults.colors(
            focusedBorderColor=colors.primary,
            unfocusedBorderColor=colors.outlineVariant,
            focusedContainerColor=deskPanelColor(),
            unfocusedContainerColor=deskPanelColor()))
}

// Keep Paper's blue for small informational marks, use tea-brown only for filled actions.
@Composable internal fun deskActionColor() =
    if(LocalDeskStyle.current!=DeskStyle.PAPER) MaterialTheme.colorScheme.primary else paperStock().accent

@Composable internal fun deskOnActionColor() =
    if(LocalDeskStyle.current!=DeskStyle.PAPER) MaterialTheme.colorScheme.onPrimary else paperStock().let {if(it.night)it.desk else it.page}

@Composable internal fun DeskButton(onClick: ()->Unit,modifier: Modifier=Modifier,
    enabled: Boolean=true,content: @Composable RowScope.()->Unit) {
    val shape=deskActionShape()
    Button(onClick,modifier=modifier.heightIn(min=48.dp),enabled=enabled,
        shape=shape,colors=ButtonDefaults.buttonColors(containerColor=deskActionColor(),contentColor=deskOnActionColor()),
        contentPadding=PaddingValues(horizontal=20.dp,vertical=12.dp),content=content)
}

@Composable internal fun DeskOutlinedButton(onClick: ()->Unit,modifier: Modifier=Modifier,
    enabled: Boolean=true,content: @Composable RowScope.()->Unit) {
    val shape=deskActionShape()
    OutlinedButton(onClick,modifier=modifier.heightIn(min=48.dp),enabled=enabled,
        shape=shape,border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.65f)),
        contentPadding=PaddingValues(horizontal=18.dp,vertical=12.dp),content=content)
}

@Composable internal fun DeskSettingRow(title: String,subtitle: String,onClick: ()->Unit,enabled: Boolean=true,
    icon: androidx.compose.ui.graphics.vector.ImageVector?=null) {
    if(isPrism()) {
        PrismSetting(title,subtitle,prismSettingArt(icon) ?: prismSection(title),enabled=enabled,click=onClick)
        return
    }
    if (isHarbor()) {
        HarborSetting(title,subtitle,settingArt(icon),enabled=enabled,inset=true,click=onClick)
        return
    }
    PaperSetting(title,subtitle,paperSettingArt(icon),enabled=enabled,onClick=onClick)
}
