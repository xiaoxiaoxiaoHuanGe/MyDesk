<a name="readme-top"></a>
<p align="center">
  <img src="assets/mydesk-logo.png" width="104" alt="MyDesk logo">
</p>

<h1 align="center">MyDesk</h1>

<p align="center">自托管的 Android 个人工作台，集中处理提醒、邮件、自动任务和服务器告警。</p>

<p align="center">
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/xiaoxiaoxiaoHuanGe/MyDesk?style=flat-square"></a>
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-526273?style=flat-square">
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/badge/License-MIT-526273?style=flat-square"></a>
</p>

<p align="center">
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/download/v2.1.2/MyDesk-2.1.2-release.apk"><strong>下载 Android 版 v2.1.2</strong></a> ·
  <a href="#quick-start">快速开始</a> ·
  <a href="#server-monitoring">服务器监控</a> ·
  <a href="https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/latest">最新发行版</a>
</p>

> [!NOTE]
> MyDesk 需要连接你自己的 Python 后端。首次使用请先[部署服务](docs/DEPLOY.md)，再用 Android 8.0 或更高版本的手机登录。项目不提供公共账号或服务器。

<a name="quick-start"></a>

## 快速开始

**升级现有实例**　请先备份数据并升级至 v2.1.2 后端，再更新 Android 客户端。已配置更新渠道的用户可在 **工具 → 右上角设置 → 应用更新 → 检查更新** 中升级，也可以下载同签名的正式 APK 覆盖安装。

**首次部署**　在安装了 Git、Docker 和 Docker Compose 的 Linux 服务器上运行以下命令。

```sh
git clone --branch v2.1.2 https://github.com/xiaoxiaoxiaoHuanGe/MyDesk.git
cd MyDesk
mkdir -p data app-updates
sudo chown 10001:10001 data
sudo chmod 700 data
docker compose -f deploy/compose.server.yaml up -d --build
curl --fail --retry 5 --retry-connrefused http://127.0.0.1:8787/health
sudo cat data/LOCAL_ACCESS.md
```

1. 服务默认只监听 `127.0.0.1:8787`。按照[反向代理示例](docs/DEPLOY.md)配置受信任的 HTTPS 证书、WebSocket 转发和 `X-Forwarded-Proto`。
2. 安装 [Android 正式版](https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases/download/v2.1.2/MyDesk-2.1.2-release.apk)，填写 HTTPS 服务地址，使用上一步生成的账号和随机密码登录。首次登录后修改密码，并按需授予通知和准时提醒权限。
3. 进入 **工具 → 右上角设置 → 服务接入**，按需添加 Gmail、GitHub 任务和服务器。各项服务均可独立配置，详见[服务接入指南](docs/SERVICES.md)。

## 四个页面

| 页面 | 常用操作 |
| --- | --- |
| 工作台 | 优先处理置顶事项，按时间查看邮件、自动任务和通知，或按类别筛选。点击一言可随机换一句诗词。 |
| 提醒 | 点右下角「＋」新建定时、倒计时或重复提醒。在列表中完成或延后提醒。 |
| MyAgent | 用文字或语音查询邮件、任务和服务器状态，创建提醒或安排微信步数计划。 |
| 工具 | 查看微信步数、自动任务、服务器、网络监控和本机 IP。顶部可切换五套主题或进入设置。 |

**工作台的 IP** 由手机直接检测，优先显示 Google 出口，其次显示国内出口，最后显示国外出口。点地址可查看各条线路的结果，右侧按钮可单独刷新。服务器的 IP 在「工具 → 服务器」中查看。

**桌面小组件** 显示每日一言、出口 IP、待处理和未读数量。长按应用图标可以打开语音输入、新建提醒或进入微信步数。

## MyAgent 对话

| 你问 | MyAgent 会查什么 |
| --- | --- |
| 我今天要做什么？ | 按工作台时区列出今天尚未完成的提醒，按时间排序，标出已到时间的事项 |
| 今天有什么提醒？ | 同一份清单，包括今天到期的重复和延后提醒 |
| 今天的自动签到任务怎么样了？ | 自动任务的运行记录 |

点发送后，你的消息会立即出现在对话中，输入框随即清空。发送失败时原文会回到输入框。直接点「重试」沿用同一次请求，修改内容后再发送则视为新指令。

### 语音输入

在 **工具 → 设置 → MyAgent** 中配置 API 地址、密钥、模型和可选的服务器代理。语音输入需要麦克风权限和支持转写的 API。

默认按简体中文转写，保留夹杂的英文名称、缩写和数字。例如「帮我看一下 GitHub 的任务，还有 VPS 的 IP」。系统检测到其他语言时会提示重说，避免截取部分文字当作指令。

- **长按说话，松开发送**。说完就松手，MyAgent 会将转写结果作为指令发送。
- **轻点录音，再点一次转文字**。文字会留在输入框里，可以先核对时间、步数等数字，修改后再发送。

录音优先使用手机的通话音源。Android 10 及以上设备会在支持时启用系统降噪，把拾音方向设为屏幕一侧，并尝试缩小拾音范围。如果通话音源无法启动，应用会改用普通麦克风。

> [!TIP]
> 人多时，尽量把手机屏幕朝向自己，靠近手机说话。降噪效果取决于设备，无法保证滤掉旁人的声音。需要核对内容时建议使用轻点录音。

你可以说「明天早上九点提醒我交电费」，也可以问「哪些服务器离线了？」替换正在运行的步数计划前会要求确认。[查看步数计划与预设](docs/STEP_PLANS.md)

<a name="server-monitoring"></a>

## 服务器监控

在 **工具 → 设置 → 服务接入 → 服务器监控 → 添加服务器** 中选择接入方式。填写的 IP 会显示在服务器列表和详情中，便于区分同名主机。

| 监控对象 | 选择 | 工作方式 |
| --- | --- | --- |
| 运行 MyDesk 的 Linux 主机 | MyDesk 宿主机 | 后端直接读取本机指标，无需面板凭据 |
| 其他 Linux 服务器 | MyDesk Agent | 远程主机通过 HTTPS 主动上报，无需开放新的入站端口 |
| 已有面板或监控服务 | 1Panel v2 或 Beszel | 后端使用该服务的地址和独立凭据查询 |

### 接入远程 Linux 主机

1. 选择 **MyDesk Agent**，填写名称和可选的 IP，启用并保存。
2. 点击 **生成并复制安装命令**。在支持 systemd、可通过 HTTPS 访问 MyDesk 的目标主机上，以 root 身份执行。命令含一次性安装码，10 分钟内有效，请勿公开分享。
3. 打开 **工具 → 服务器**，查看 CPU、内存、磁盘及上传和下载速率。点开详情可查看累计流量、负载、运行时间和最近上报时间。

Agent 以独立用户运行，开机自动启动，约每分钟上报一次。完成注册后连续 3 分钟没有收到上报，工作台会提示离线。详情保留最后一次采样，收到新数据后自动恢复在线。

### 网站能打开，为什么 Ping 不通？

有些站点不响应 Ping。进入 **工具 → 设置 → 工作台与监控 → 网络连通性**，编辑对应节点，选择 **HTTPS** 并保存。后端会验证证书并请求该域名的根路径，收到 2xx 或 3xx 响应即视为可达。检测从服务器发起，只反映这条访问路径。

## 同步与数据

| 数据 | 默认行为 |
| --- | --- |
| GitHub Actions | 约每 10 分钟查询一次，支持按任务查看历史和业务结果 |
| Gmail | 约每 2 分钟同步邮件头和未读状态。打开详情或由 MyAgent 按需查询时读取正文，不修改邮箱已读状态 |
| 服务器与网络 | 约每分钟采集或上报一次，实际间隔受网络和请求耗时影响 |
| 每日一言 | 按工作台时区每日更新。点击换句失败时保留原句 |

同步到手机的提醒由 Android 系统闹钟调度。需要在后台接收新消息时，可在 **工具 → 设置 → 通知与后台接收** 中启用常驻服务。锁屏接收仍受系统省电策略影响。[后台实时接收](docs/BACKGROUND_RECEIVING.md) · [通知与 FCM](docs/NOTIFICATIONS.md) · [CPE 收件箱](docs/CPE_INBOX.md)

<details>
<summary>账号、隐私与备份</summary>

- 后端面向个人单账号使用。多人使用建议分别部署。登录会话在 Android 上使用系统密钥库加密保存，详见[会话说明](docs/QR_LOGIN.md)。
- 邮箱和任务凭据保存在后端。手机直接访问第三方 IP 检测服务。使用 MyAgent 时，所选 API 会收到处理请求所需的对话、录音或相关业务内容。
- 「备份与恢复」支持加密导出、预览、合并或替换。备份包含所选接入凭据，请妥善保管文件和密码。提醒、历史记录和 Agent 注册凭据需另行处理，迁移前请完整备份服务端数据目录。
- 公开 APK 不含个人 Firebase 配置，未启用 Firebase Analytics。

</details>

<details>
<summary>代理、自动任务与应用升级</summary>

- Gmail 可为每个账号指定后端能够访问的 HTTP 代理。MyAgent 可独立配置服务器代理。
- 普通 GitHub 任务使用 Actions 只读权限即可查询状态。查看签到结果等业务详情需要工作流输出受支持的格式。刷新状态不会触发工作流。
- 自托管更新渠道使用发行版中的 `MyDesk-2.1.2-app-update.zip`，包含清单、登记文件和签名 APK。按[应用更新说明](docs/APP_UPDATES.md)持久化更新目录并发布清单。
- 调试版和正式版签名不同，无法直接覆盖安装。切换前请同步并备份，安装后重新登录并检查提醒权限。

</details>

## 架构与开发

```mermaid
%%{init: {'theme': 'base', 'themeVariables': {'primaryColor': '#eef2f6', 'primaryBorderColor': '#526273', 'primaryTextColor': '#18212b', 'lineColor': '#526273'}}}%%
flowchart TD
    App["Android · Kotlin / Compose"] <-->|HTTPS / WebSocket| API["MyDesk · Python / aiohttp"]
    App --> Alarm["Android 本地提醒"]
    Agent["MyDesk Agent"] -->|HTTPS 上报| API
    API --> DB[(SQLite)]
    API --> Sources["GitHub Actions / Gmail"]
    API --> Monitor["宿主机 / 1Panel / Beszel"]
    API --> Model["可选的模型与转写 API"]
```

<details>
<summary>本地运行后端与构建 Android 客户端</summary>

使用 Python 3.12，在仓库根目录运行以下命令。

```sh
python -m venv .venv
# Linux / macOS
. .venv/bin/activate
# Windows PowerShell 使用 .venv\Scripts\Activate.ps1
python -m pip install -r requirements-dev.txt
python -m unittest discover -s tests -v
python -m mydesk --data .local/standalone --host 127.0.0.1 --port 8787
```

Android 客户端使用 Kotlin、Jetpack Compose、Room 和 WorkManager。构建与签名请参阅 [Android 开发说明](android/README.md)。调试版证书和签名私钥不随源码分发。

</details>

## 参与项目

欢迎通过 [Issues](https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/issues) 反馈问题或提交 Pull Request。提交截图和日志前请隐藏账号、服务地址与凭据。详见 [贡献指南](CONTRIBUTING.md) 和 [安全政策](SECURITY.md)。

项目采用 [MIT 许可证](LICENSE)。第三方依赖遵循各自许可证，详见 [第三方声明](THIRD_PARTY_NOTICES.md)。

[历史发行版](https://github.com/xiaoxiaoxiaoHuanGe/MyDesk/releases) · [1.4.3 后台实时接收](docs/ANDROID_1_4_3.md) · [早期功能交付记录](docs/CLOUD_FEATURE_DELIVERY.md) · [返回顶部](#readme-top)
