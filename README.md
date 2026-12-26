<p align="center">
  <img src="assets/mydesk-logo.png" width="88" alt="MyDesk">
</p>

<h1 align="center">MyDesk</h1>

<p align="center">自托管的 Android 个人工作台，集中管理提醒、邮件、自动任务和服务器。</p>

<p align="center">
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/latest">下载 APK</a> ·
  <a href="docs/DEPLOY.md">部署指南</a> ·
  <a href="#codex">MyAgent 运行环境</a> ·
  <a href="LICENSE">MIT 许可</a>
</p>

> MyDesk 需要连接你自己的后端。Android 客户端支持 Android 8.0 及以上版本，MyAgent 可按需启用。

已安装 MyDesk？在 **工具 → 右上角设置 → 应用更新** 点「检查更新」。自托管用户需先在服务器[发布更新包](docs/APP_UPDATES.md)。

<a id="myagent"></a>
<a id="server-monitoring"></a>

## 主要功能

| 页面 | 可以做什么 |
| --- | --- |
| 工作台 | 查看待处理事项、邮件和通知，核对自动任务结果。 |
| 提醒 | 设置定时、倒计时和重复提醒，也可以每隔几分钟提醒一次，直到完成。 |
| MyAgent | 用文字或语音查询状态、安排提醒、排查故障。日常低风险操作可自动处理，重要变更需本人确认。 |
| 工具 | 管理 GitHub Actions、微信步数和服务接入，查看服务器负载、网站状态和网络延迟。 |

## 我的提醒

在提醒列表点时间改期，点标题看详情，长按标题编辑。右侧圆圈可直接完成。重复提醒默认只改本次，选择「本次及以后」可以修改后续时间。

在手机桌面长按空白处，打开小组件列表，搜索 **MyDesk → 我的提醒**。2×2 显示最近三条，4×2 可直接完成，4×4 按日期分组。点时间改期，点右上角加号新建。[提醒同步和离线使用](docs/REMINDERS.md)

外观统一为暖白 Paper。在 **工具 → 左上角调色盘** 选择跟随系统、浅色或深色。

## 三角洲行动

打开 **工具 → 三角洲行动**，四宫格按技术中心、工作台、制药台、防具台排列。顶部合计四台各造一批的预计利润。默认全部 3 级，点卡片可单独改等级、查看小时利润。点当天的地图密码即可复制。

在行情页点底部 **MyAgent** 可继续查看正在运行的任务，关闭对话后回到行情页。也可以问「四台各造什么，一共赚多少？」或「大坝密码是多少？」

桌面提供 2×2、4×2、4×4 三种组件，大号组件包含每日密码。

数据来自[第三方推荐榜](https://g.aitags.cn/)，仅覆盖榜单推荐。页面分别显示行情和密码的来源更新时间。读取失败时保留缓存并标记旧数据，跨日旧密码无法直接复制。此功能不推送通知。

## MyAgent 语音

**长按麦克风，松开发送。也可以轻点一次开始录音，再点一次发送。** 两种方式都由 MyAgent 直接理解语音，保留输入框里的文字草稿。每条最长 60 秒，录音不足 1 秒会静默取消。

按住时向上滑动 90 dp，出现「松开取消」后松手即可取消，滑回可继续录音。点按录音时可点右侧 × 取消。录音音柱随音量变化，回放时可暂停或左右拖动波形调整进度。点气泡查看或收起任务内容。旧语音没有音量采样，回放时显示进度条。

例如「明天八点，改成九点半，提醒我检查 Docker，只检查，不要重启」。MyAgent 会结合当前对话理解改口和否定，关键参数听不清时会追问。当前助手负责执行并用文字回复，高风险操作仍需确认。

自托管请同步升级 MyAgent 服务。长按发送的录音会交给 OpenAI 的 `gpt-6.3-astra` 理解，需开通音频输入权限，另计模型用量。即使选用 DeepSeek，录音也会发送给 OpenAI，此时不附带历史对话。原录音在自托管服务器加密保存，随对话长期保留，归档后仍可回放。

## 对话归档

在 **MyAgent → 历史对话** 长按一条对话，再点选其他对话或全选，点击 **归档**。在 **已归档** 中可查看和批量恢复。归档保留原消息。

<a id="codex"></a>

## MyAgent 运维

在 **MyAgent → 顶部模型名 → 设置 → 运行环境** 查看当前引擎。OpenAI 线路使用宿主机常驻的 [Codex App Server](deploy/myagent/CODEX.md)，通过本机 Unix 套接字接入 MyDesk。模型选择、代理、密钥和费用统计由 MyAgent 管理。手动选择 DeepSeek 模型时使用其聊天接口和业务工具。

原对话、归档和附件仍保存在 MyDesk。首次续聊旧对话会加载最近的消息，之后复用 Codex 线程。普通会话有持久工作目录。附件、观察模式和后台分析使用临时线程，不继承普通会话的生产执行权限。

Codex 使用独立非特权账号，在隔离环境中搜索项目副本、编写脚本和跑测试。工作区里的改动不会自动发布。涉及北京生产主机的脚本会在手机上显示目标与风险，点 **允许** 或 **拒绝** 即可。批准仅对该份脚本有效，脚本可获得管理员权限。后续变更仍需重新批准。

远程节点仍使用已授权的诊断和恢复操作。运维执行器和离线计算服务独立运行。旧版客户端可能收到兼容协议标记，实际引擎以新版运行环境和执行记录为准。

每个对话任务最多调用模型 120 次，单个推理阶段最多 64 次。收到生产操作回执后可以进入下一阶段，任务总数继续累计。每日额度由所有任务共享，可在 **MyAgent 管理 → 偏好** 中调整。任一上限先达到，都会限制后续调用。

<a id="quick-start"></a>

## 快速开始

1. 从[最新发行版](https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/latest)下载 APK 和源码包。将源码解压到装有 Docker 和 Docker Compose 的 Linux 服务器。
2. 在项目根目录执行以下命令，查看健康状态和初始登录信息。

   ```sh
   mkdir -p data app-updates
   sudo chown 10001:10001 data
   sudo chmod 700 data
   docker compose -f deploy/compose.server.yaml up -d --build
   curl --fail --retry 5 --retry-connrefused http://127.0.0.1:8787/health
   sudo cat data/LOCAL_ACCESS.md
   ```

3. 后端默认只监听本机。按[部署指南](docs/DEPLOY.md)配置 HTTPS 和 WebSocket 反向代理。
4. 安装 APK，填写自己的 HTTPS 地址并登录。修改初始密码后，在「工具 → 设置」中添加需要的服务。

## 常用文档

- [服务接入](docs/SERVICES.md) · [DNSPod 与 HTTPS](deploy/myagent/DNSPOD.md)
- [提醒设置](docs/REMINDERS.md) · [后台接收](docs/BACKGROUND_RECEIVING.md) · [手机通知](docs/NOTIFICATIONS.md)
- [MyAgent 运行环境](#codex) · [运维权限](deploy/myagent/OPERATIONS.md) · [应用内更新](docs/APP_UPDATES.md)
- [Android 构建](android/README.md) · [参与开发](CONTRIBUTING.md) · [安全说明](SECURITY.md)

模型和生图服务使用你配置的 API，可能产生费用。请将密钥、签名文件、数据库和备份保存在仓库之外或已忽略的私有目录中。
