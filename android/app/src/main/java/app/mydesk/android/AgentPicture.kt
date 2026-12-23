package app.mydesk.android

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.*

@Composable internal fun AgentPicture(id:String,model:AssistantModel) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var raw by remember(id){mutableStateOf<ByteArray?>(null)}
    var preview by remember(id){mutableStateOf<android.graphics.Bitmap?>(null)}
    var info by remember(id){mutableStateOf("")}
    var full by remember(id){mutableStateOf(false)}
    var retry by remember(id){mutableIntStateOf(0)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")){uri->
        val bytes=raw
        if(uri!=null && bytes!=null)scope.launch {
            info=try{withContext(Dispatchers.IO){requireNotNull(ctx.contentResolver.openOutputStream(uri)).use{it.write(bytes)}};"已保存"}
            catch(_:Exception){"保存未完成"}
        }
    }
    LaunchedEffect(id,retry) {
        try {
            info=""
            val bytes=model.picture(id)
            preview=withContext(Dispatchers.Default){requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))}
            raw=bytes
        }catch(c:CancellationException){throw c}
        catch(_:Exception){info="图片加载失败，点此重试"}
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=10.dp)) {
        val bitmap=preview
        if(bitmap==null && info.isEmpty())LinearProgressIndicator(Modifier.fillMaxWidth())
        if(bitmap!=null) {
            val ratio=bitmap.width.toFloat()/bitmap.height
            Image(bitmap.asImageBitmap(),"生成图片",Modifier.fillMaxWidth().aspectRatio(ratio).clickable{full=true})
            if(full) Dialog(onDismissRequest={full=false}) {
                Column(Modifier.verticalScroll(rememberScrollState())){
                    Image(bitmap.asImageBitmap(),"原图",Modifier.fillMaxWidth().aspectRatio(ratio).clickable{full=false})
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                AgentIcon(R.drawable.agent_save,"保存"){save.launch("MyAgent-$id.png")}
                AgentIcon(R.drawable.agent_share,"分享"){
                    scope.launch {
                        try {
                            val uri=withContext(Dispatchers.IO){
                                require(id.matches(Regex("[a-f0-9]{32}")))
                                val f=File(ctx.cacheDir,"image-shares/$id.png")
                                f.parentFile?.mkdirs()
                                f.writeBytes(requireNotNull(raw))
                                FileProvider.getUriForFile(ctx,ctx.packageName+".updates",f)
                            }
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"分享图片"))
                        }catch(_:Exception){ info="分享未完成" }
                    }
                }
                AgentIcon(R.drawable.agent_edit,"继续修改",!model.busy && model.draft.isBlank()){model.draft="修改图片 #"+id.take(8)+"，"}
                IconButton({model.draft="重新生成图片 #"+id.take(8);model.send("")},enabled=!model.busy && model.draft.isBlank()){
                    Icon(Icons.Default.Refresh,"重新生成")
                }
            }
        }
        if(info.isNotBlank())Text(info,Modifier.clickable {retry++},style=MaterialTheme.typography.bodySmall)
    }
}
