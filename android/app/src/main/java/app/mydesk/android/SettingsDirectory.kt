package app.mydesk.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

internal const val CONNECTIONS="模型厂商与代理"
internal const val DEFAULTS="默认模型"
internal const val MEMORY="长期记忆"
internal const val CONTROL="安全控制"
internal const val POLICIES="授权管理"
internal const val OP_DETAIL="操作详情"
internal const val NOTIFY_SETTINGS="通知与提醒"
internal const val ACCOUNT="账号与数据"
internal const val ABOUT="关于 MyDesk"

internal fun sectionParent(section:String)=if(section==SERVICE_PAGE)SERVER_PAGE else ""

private data class Option(val title:String,val subtitle:String,val paper:Int,val harbor:Int)
@Composable private fun Group(options:List<Option>,navigate:(String)->Unit) {
    val rows:@Composable ColumnScope.()->Unit={
        options.forEachIndexed{i,o->
            val last=i==options.lastIndex
            if(isPrism())PrismSetting(o.title,o.subtitle,last=last){navigate(o.title)}
            else if(isHarbor())HarborSetting(o.title,o.subtitle,o.harbor,last=last){navigate(o.title)}
            else PaperSetting(o.title,o.subtitle,o.paper,last=last){navigate(o.title)}
        }
    }
    if(isPrism())PrismGroup(rows)
    else if(isHarbor())HarborSettingsGroup(rows) else PaperToolsIndex(rows)
}

internal fun LazyListScope.settingsHome(state:HomeState,navigate:(String)->Unit) {
    item {Group(listOf(
        Option("外观主题",state.style.title,R.drawable.paper_palette,R.drawable.harbor_palette),
        Option(NOTIFY_SETTINGS,"手机通知与后台实时接收",R.drawable.paper_bell,R.drawable.harbor_bell)
    ),navigate)}
    item {Group(listOf(
        Option(ACCOUNT,"本机设备、密码与备份",R.drawable.paper_device,R.drawable.harbor_device),
        Option(ABOUT,"版本 "+BuildConfig.VERSION_NAME+" · 检查更新",R.drawable.paper_update,R.drawable.harbor_update)
    ),navigate)}
}

@Composable internal fun AgentQuickLinks(navigate:(String)->Unit) {
    Group(listOf(
        Option(CONNECTIONS,"",R.drawable.paper_link,R.drawable.harbor_link),
        Option(DEFAULTS,"",R.drawable.paper_pref_runtime,R.drawable.harbor_pref_runtime),
        Option(MEMORY,"",R.drawable.paper_pref_memory,R.drawable.harbor_pref_memory)
    ),navigate)
}

@Composable internal fun EditEntry(label:String,edit:()->Unit) {
    IconButton(edit,modifier=Modifier.size(48.dp)) {
        Icon(painterResource(if(isHarbor())R.drawable.harbor_edit else R.drawable.paper_edit),
            label,Modifier.size(22.dp),tint=MaterialTheme.colorScheme.primary)
    }
}

@Composable internal fun MailAccess(accounts:List<JsonObject>,current:String,select:(String)->Unit,edit:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(start=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            when(accounts.size) {
                0->TextButton(edit){Text("添加邮箱")}
                1->Text(accounts.first().text("name","Gmail 邮件"),style=MaterialTheme.typography.titleSmall)
                else->MailboxPicker(accounts,current,select)
            }
        }
        EditEntry("管理邮箱",edit)
    }
}

// Release notes are bundled with the app and available offline. Dates are local builds.
private val releases=listOf(
    Triple("5.2.0","2026-12-27","新增棱光主题，含深空与原光。光核跟随 MyAgent 任务和录音状态，桌面组件同步切换。"),
    Triple("5.1.0","2026-12-27","接入配置回到常用页面。通知自动归档，邮件正文预取。MyAgent 新增用量图表、模型厂商和自动记忆。"),
    Triple("5.0.0","2026-12-27","精简工具首页，按任务查看执行历史。MyAgent 调用工具时保留已输出的进展。"),
    Triple("4.11.0","2026-12-27","暖白 Paper 2.0 覆盖提醒、对话、制造工坊、设置与桌面组件。"),
    Triple("4.10.0","2026-12-27","纸燕与新纸张设计进入工作台、工具和底部导航。"),
    Triple("4.9.0","2026-12-26","灯港桌面组件和设置页面上线，支持静默核验与服务例外。"),
    Triple("4.8.0","2026-12-26","灯港适配提醒时间线、MyAgent 对话和制造工坊。"),
    Triple("4.7.0","2026-12-26","新增灯港主题，保留暖白主题。"),
    Triple("4.6.2","2026-12-26","修复在三角洲行动页面打开执行中的 MyAgent 时窗口闪退。"),
    Triple("4.6.1","2026-12-26","优化长按录音与语音波形，轻点录音也能直接交给助手处理。"),
    Triple("4.6.0","2026-12-25","MyAgent 支持理解语音、回放录音和追问关键参数。"),
    Triple("4.5.0","2026-12-25","新增提醒组件，支持修改提醒时间和重复规则。"),
    Triple("4.4.0","2026-12-25","MyAgent 接入 Codex，保留已有对话和手机审批。"),
    Triple("4.3.0","2026-12-25","新增三角洲行动制造推荐、桌面组件和对话批量归档。"),
    Triple("4.2.1","2026-12-24","精简手机审批内容，突出操作目的和风险。"),
    Triple("4.2.0","2026-12-24","支持通用脚本审批、执行回执和结果复查。"),
    Triple("4.1.3","2026-12-24","优化主题切换和深色模式。"),
    Triple("4.1.2","2026-12-24","修复聊天图片滚出屏幕后重复加载的问题。"),
    Triple("4.1.1","2026-12-23","新增主题推荐明暗模式。")
)

internal fun LazyListScope.updateHistory() {
    item {Text("更新历史",Modifier.padding(start=4.dp,top=6.dp),style=MaterialTheme.typography.titleMedium)}
    items(releases.size,key={releases[it].first}) {i->
        val (version,date,summary)=releases[i]
        DeskThemePanel {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("v"+version,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,
                    color=if(i==0)deskActionColor() else MaterialTheme.colorScheme.onSurface)
                Text(date,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Text(summary,style=MaterialTheme.typography.bodyMedium)
        }
    }
}
