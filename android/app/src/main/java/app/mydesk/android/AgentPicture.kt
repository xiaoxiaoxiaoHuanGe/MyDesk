package app.mydesk.android

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    var image by remember(model,id){mutableStateOf(model.pictures.cached(id))}
    var info by remember(id){mutableStateOf("")}
    var full by remember(id){mutableStateOf(false)}
    var retry by remember(id){mutableIntStateOf(0)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")){uri->
        if(uri!=null)scope.launch {
            info=try{
                val bytes=(image ?: model.pictures.load(id)).png
                withContext(Dispatchers.IO){requireNotNull(ctx.contentResolver.openOutputStream(uri)).use{it.write(bytes)}}
                "已保存"
            }
            catch(c:CancellationException){throw c}
            catch(_:Exception){"保存未完成"}
        }
    }
    LaunchedEffect(model,id,retry) {
        if(image!=null) return@LaunchedEffect
        try {
            info=""
            image=model.pictures.load(id)
        }catch(c:CancellationException){throw c}
        catch(_:Exception){info="图片加载失败，点此重试"}
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=10.dp)) {
        val loaded=image
        if(loaded==null) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f),contentAlignment=androidx.compose.ui.Alignment.Center) {
                if(info.isEmpty()) CircularProgressIndicator()
                else TextButton(onClick={retry++}) { Text(info) }
            }
        } else {
            val bitmap=loaded.preview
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
                                require(pictureId.matches(id))
                                val f=File(ctx.cacheDir,"image-shares/$id.png")
                                f.parentFile?.mkdirs()
                                f.writeBytes(loaded.png)
                                FileProvider.getUriForFile(ctx,ctx.packageName+".updates",f)
                            }
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"分享图片"))
                        }catch(c:CancellationException){throw c}
                        catch(_:Exception){ info="分享未完成" }
                    }
                }
                val canUsePicture=!model.busy && model.draft.isBlank() && model.attachment==null
                AgentIcon(R.drawable.agent_edit,"继续修改",canUsePicture){model.draft="修改图片 #"+id.take(8)+"，"}
                IconButton({model.draft="重新生成图片 #"+id.take(8);model.send("")},enabled=canUsePicture){
                    if(isPrism())PrismIcon(PrismArt.REFRESH,20.dp,"重新生成")
                    else if(isHarbor()) Icon(androidx.compose.ui.res.painterResource(R.drawable.harbor_refresh),"重新生成",Modifier.size(20.dp))
                    else Icon(androidx.compose.ui.res.painterResource(R.drawable.paper_refresh),"重新生成",Modifier.size(20.dp))
                }
            }
        }
        if(loaded!=null && info.isNotBlank())Text(info,style=MaterialTheme.typography.bodySmall)
    }
}
