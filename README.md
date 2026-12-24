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

打开 **工具 → 左上角调色盘** 切换外观。暖白、晴空、鸢尾可跟随系统或手动切换明暗。浮光、松间始终使用深色。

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
