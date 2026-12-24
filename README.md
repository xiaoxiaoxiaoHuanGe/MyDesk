<p align="center">
  <img src="assets/mydesk-logo.png" width="88" alt="MyDesk">
</p>

<h1 align="center">MyDesk</h1>

<p align="center">自托管的 Android 个人工作台，集中管理提醒、邮件、自动任务和服务器。</p>

<p align="center">
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/latest">下载 APK</a> ·
  <a href="docs/DEPLOY.md">部署指南</a> ·
  <a href="deploy/myagent/DSH.md">配置 MyAgent</a> ·
  <a href="LICENSE">MIT 许可</a>
</p>

> MyDesk 需要连接你自己的后端。Android 客户端支持 Android 8.0 及以上版本，MyAgent 可按需启用。

<a id="myagent"></a>
<a id="server-monitoring"></a>

## 主要功能

| 页面 | 可以做什么 |
| --- | --- |
| 工作台 | 查看待处理事项、邮件和通知，核对自动任务结果。 |
| 提醒 | 设置定时、倒计时和重复提醒，也可以每隔几分钟提醒一次，直到完成。 |
| MyAgent | 用文字或语音查询状态、安排提醒、排查故障。日常低风险操作可自动处理，重要变更需本人确认。 |
| 工具 | 管理 GitHub Actions、微信步数和服务接入，查看服务器负载、网站状态和网络延迟。 |

桌面小组件可以显示待办、最近消息和未读数，也可以直接进入 MyAgent 对话。

外观统一为暖白 Paper。在 **工具 → 左上角调色盘** 选择跟随系统、浅色或深色。

## 三角洲行动

打开 **工具 → 三角洲行动**，四宫格按技术中心、工作台、制药台、防具台排列。顶部合计四台各造一批的预计利润。默认全部 3 级，点卡片可单独改等级、查看小时利润。点当天的地图密码即可复制。

桌面提供 2×2、4×2、4×4 三种组件，大号组件包含每日密码。也可以问 MyAgent「四台各造什么，一共赚多少？」或「大坝密码是多少？」

数据来自[第三方推荐榜](https://g.aitags.cn/)，仅覆盖榜单推荐。页面分别显示行情和密码的来源更新时间。读取失败时保留缓存并标记旧数据，跨日旧密码无法直接复制。此功能不推送通知。

## 对话归档

在 **MyAgent → 历史对话** 长按一条对话，再点选其他对话或全选，点击 **归档**。在 **已归档** 中可查看和批量恢复。归档保留原消息。

## MyAgent 运维

MyAgent 可以在工作区编写和测试脚本。北京生产操作需要管理员权限，手机上会说明原因和风险，点 **允许** 或 **拒绝** 即可。相关检查、修复和验证尽量合并处理。每次允许只对本次提交的操作有效。

洛杉矶节点仍使用已授权的诊断和恢复操作。详见[运行环境与权限边界](deploy/myagent/DSH.md)。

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
- [MyAgent 运行环境](deploy/myagent/DSH.md) · [运维权限](deploy/myagent/OPERATIONS.md) · [应用内更新](docs/APP_UPDATES.md)
- [Android 构建](android/README.md) · [参与开发](CONTRIBUTING.md) · [安全说明](SECURITY.md)

模型和生图服务使用你配置的 API，可能产生费用。请将密钥、签名文件、数据库和备份保存在仓库之外或已忽略的私有目录中。
