package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

@Composable internal fun ImageDefaults(data:JsonObject,busy:Boolean,request:(JsonObject)->Unit) {
    val image=data.obj("image_config")
    val settings=listOf("model" to listOf("flare","sunburst"),"size" to listOf("auto","1024x1024","2560x1440","1440x2560"),
        "quality" to listOf("auto","low","medium","high"),"n" to listOf("1","2","4"))
    val labels=mapOf("flare" to "Flare","sunburst" to "Sunburst","auto" to "自动","1024x1024" to "1:1",
        "2560x1440" to "16:9","1440x2560" to "9:16","low" to "低","medium" to "中","high" to "高")
    val fieldNames=mapOf("model" to "生图模型","size" to "图片比例","quality" to "图片质量","n" to "生成数量")
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        for((key,values) in settings){
            Text(fieldNames.getValue(key),style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for(value in values)FilterChip(image.text(key,values.first())==value,{
                    request(buildJsonObject {
                        put("op","image_config")
                        for((k,vs) in settings){
                            val v=if(key==k)value else image.text(k,vs.first()).takeIf{it in vs}?:vs.first()
                            if(k=="n")put(k,v.toInt()) else put(k,v)
                        }
                    })
                },label={ Text(labels[value] ?: (value+" 张")) },enabled=!busy)
            }
        }
        Text("高清或多张图片会先请你确认。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
