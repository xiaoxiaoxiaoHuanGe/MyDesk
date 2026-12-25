# Android 客户端开发

## 4.5 提醒与桌面组件

编辑沿用 Room 离线操作队列。保存时先更新本地数据并重排系统闹钟，联网后按操作 ID 提交。旧通知的完成动作携带旧版本号，无法操作新提醒。桌面组件从同一份本地数据读取，接收新快照、编辑、完成或切换账号后更新。

相关测试见 `ReminderEditTest`、`ReminderEditorTest`、`ReminderCardLayoutTest` 和 `DeskRepositoryTest`。实机验证请创建单独的测试提醒，记录旧时间与新时间，返回桌面后分别核对通知。不要用已有日程做破坏性测试。

Kotlin / Jetpack Compose 原生 APP。Android 8.0+，compileSdk / targetSdk 36，JDK 17+，Android SDK 36 与 Build Tools 36.0.0，Gradle Wrapper 8.13。

## 本机 IP

工作台在每日一言下方显示出口 IP。手机直接查询三条线路，按 Google 出口、国内出口、国外出口的顺序选取可用结果。点击地址可查看三条线路，点击右侧按钮可刷新。「工具 → 网络监控」展示后端检测结果，与手机的出口 IP 分开。

| 线路 | 检测地址 |
| --- | --- |
| Google 出口 | `https://sspanel.net/ip.php` |
| 国内出口 | `https://ip111.cn/` |
| 国外出口 | `https://us.ip111.cn/ip.php` |

应用进入前台时并行检测，离开前台时取消未完成的请求。桌面小组件刷新时按优先级依次请求，取得可用地址后停止。请求不经过 MyDesk 后端，也不附带 MyDesk 登录凭据。检测结果受手机网络分流和第三方服务可用性影响。

## 调试

首次使用 scripts/start_local.py 生成新的本地测试 CA。Windows 本地脚本使用自己指定的 SDK 和 JDK 路径：

```powershell
./scripts/Build-AndroidLocal.ps1 -SdkPath '<SDK目录>' -JavaPath '<JDK目录>'
```

测试也可单独使用 Gradle：生成临时测试 CA 并将公开 CA 复制到 app/src/debug/res/raw/mydesk_local_ca.crt 后，运行 `./gradlew :app:testDebugUnitTest`。CI 示例见 .github/workflows/ci.yml。

## 正式签名

Windows 初始化及构建：

```powershell
./scripts/Initialize-AndroidReleaseKey.ps1 -JavaPath '<JDK目录>'
./scripts/Build-AndroidRelease.ps1 -SdkPath '<SDK目录>' -JavaPath '<JDK目录>'
```

私钥保存于 .local/android/release，密码使用当前 Windows 用户的 DPAPI 加密。已有签名身份不自动替换。迁移电脑前需单独安全备份私钥及可恢复密码，单独复制 DPAPI 文件不能保证在另一用户下可解密。

其他平台可自行创建 keystore，通过 MYDESK_RELEASE_KEYSTORE、MYDESK_RELEASE_STORE_PASSWORD、MYDESK_RELEASE_KEY_ALIAS、MYDESK_RELEASE_KEY_PASSWORD 提供给 Gradle，运行 `./gradlew :app:assembleRelease`。不要将密码写入源码、GitHub Actions 或公开命令日志。

正式版启用 R8 和资源压缩，验证系统 CA 与 HTTPS 主机名，使用稳定正式签名。调试 CA 仅在 debug source set 中使用。未配置正式签名时 release 构建会停止，不回退到调试密钥。

维护者发布的正式 APK 与你的自行构建版本可能签名不同；签名不同不能覆盖安装。先同步和备份再切换版本。
