package app.mydesk.android

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun imageData(resolver: ContentResolver, uri: Uri): ByteArray {
    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,bounds) }
    require(bounds.outWidth>0 && bounds.outHeight>0 && bounds.outWidth.toLong()*bounds.outHeight<=110_000_000) {
        "图片过大或格式不受支持"
    }
    var sample=1
    while (maxOf(bounds.outWidth,bounds.outHeight)/sample > 1750) sample *= 2
    val options=BitmapFactory.Options().apply { inSampleSize=sample }
    val source=resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,options) }
        ?: throw IllegalArgumentException("无法读取图片")
    val orientation=runCatching { resolver.openInputStream(uri)?.use {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
    } }.getOrNull()
    val angle=when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val image=if (angle==0f) source else Bitmap.createBitmap(source,0,0,source.width,source.height,Matrix().apply { postRotate(angle) },true)
    try {
        val bytes=ByteArrayOutputStream()
        for (q in listOf(90,78,64,49,35)) {
            bytes.reset()
            if (image.compress(Bitmap.CompressFormat.JPEG,q,bytes) && bytes.size()<=520*1024) return bytes.toByteArray()
        }
        throw IllegalArgumentException("请裁剪图片后重试")
    } finally {
        if (image !== source) image.recycle()
        source.recycle()
    }
}

internal fun attachmentName(input: String): String {
    val cleaned=input.replace(Regex("""[^\p{L}\p{N} ._()-]"""),"_")
        .replace(Regex("""\.{2,}"""),".").trim(' ','.','-','(',')').take(90)
    return cleaned.ifBlank { "附件.txt" }
}

private fun readAttachment(resolver: ContentResolver, uri: Uri, photo: Boolean): JsonObject {
    require(uri.scheme=="content") { "请选择系统文件" }
    val filename=resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if(it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    val bytes=if(photo) imageData(resolver,uri) else {
        val output=ByteArrayOutputStream()
        resolver.openInputStream(uri)?.use { stream ->
            val buffer=ByteArray(8192)
            while(true) {
                val n=stream.read(buffer)
                if(n<=0) break
                require(output.size()+n<=48000) { "请选择 48 KB 以内的文本" }
                output.write(buffer,0,n)
            }
        }
        output.toByteArray().also {
            require(it.isNotEmpty() && !it.contains(0) && !it.toString(Charsets.UTF_8).contains('\uFFFD')) { "请选择 UTF-8 纯文本" }
        }
    }
    return buildJsonObject {
        put("name",attachmentName(filename.ifBlank { if(photo) "图片.jpg" else "附件.txt" }))
        put("mime",if(photo) "image/jpeg" else "text/plain")
        put("data",Base64.getEncoder().encodeToString(bytes))
    }
}

@Composable
internal fun AgentDocument(title: String, body: String, close: ()->Unit) {
    val resolver=LocalContext.current.contentResolver
    val scope=rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    val saver=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if(uri!=null) scope.launch {
            message=try {
                withContext(Dispatchers.IO) { requireNotNull(resolver.openOutputStream(uri)).use { it.write(body.toByteArray()) } }
                "已保存到手机"
            } catch(e:CancellationException){throw e}
              catch(_:Exception){"保存失败，请重试"}
        }
    }
    AlertDialog(onDismissRequest=close,title={Text(title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SelectionContainer { Text(body) }
        }
    },dismissButton={ TextButton(close){Text("关闭")} },
    confirmButton={TextButton({ saver.launch(title) }) { Text(message.ifBlank { "另存为" }) }})
}

@Composable
internal fun DshAttachments(model: AssistantModel, enabled: Boolean) {
    var menu by remember { mutableStateOf(false) }
    var document by remember { mutableStateOf<Pair<String,String>?>(null) }
    var files by remember { mutableStateOf<List<JsonObject>?>(null) }
    val resolver=LocalContext.current.contentResolver
    val scope=rememberCoroutineScope()
    fun choose(uri:Uri?, image:Boolean) {
        if(uri==null) return
        scope.launch {
            try {
                model.attachment=withContext(Dispatchers.IO){ readAttachment(resolver,uri,image) }
                model.error=""
            } catch(e:CancellationException){ throw e }
              catch(e:Exception){ model.error=if(e is IllegalArgumentException) e.message.orEmpty() else "无法读取附件" }
        }
    }
    val photos=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ choose(it,true) }
    val documents=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ choose(it,false) }
    Box {
        IconButton(onClick={menu=true},enabled=enabled) {
            if(isPrism()) PrismIcon(PrismArt.ADD,21.dp,"新对话与附件")
            else if(isHarbor()) Icon(androidx.compose.ui.res.painterResource(R.drawable.harbor_add),"新对话与附件",Modifier.size(21.dp))
            else Icon(androidx.compose.ui.res.painterResource(R.drawable.paper_add),"新对话与附件",Modifier.size(21.dp))
        }
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
            DropdownMenuItem(text={Text("新对话")},onClick={menu=false;model.clear()})
            DropdownMenuItem(text={Text("附加图片")},enabled=model.engine.text("provider")=="openai",
                onClick={menu=false;photos.launch(arrayOf("image/*"))})
            DropdownMenuItem(text={Text("附加文本文件")},onClick={
                menu=false; documents.launch(arrayOf("text/*","application/json","application/xml"))
            })
            DropdownMenuItem(text={Text("对话文件")},enabled=model.hasSession,onClick={
                menu=false
                scope.launch {
                    try {files=model.files().rows("files")}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){model.error=assistantError(e)}
                }
            })
        }
    }
    files?.let { rows ->
        AlertDialog(onDismissRequest={files=null},title={Text("对话文件")},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if(rows.isEmpty()) Text("本次对话还没有生成文件")
                rows.forEach { row ->
                    val name=row.text("name")
                    DeskSettingRow(name,row.text("size")+" 字",{
                        files=null
                        scope.launch {
                            try {document=name to model.files(name).text("content")}
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){model.error=assistantError(e)}
                        }
                    })
                }
            }
        },confirmButton={TextButton({files=null}){Text("关闭")}})
    }
    document?.let{AgentDocument(it.first,it.second){document=null}}
}
