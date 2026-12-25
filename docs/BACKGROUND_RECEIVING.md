# 后台实时接收

## 原因与行为



1.4.3 / versionCode 14 在设置 → 后台实时接收提供“桌面与锁屏接收”开关。默认关闭，由用户手动开启。开启后使用静音、低重要级别、PRIVATE 的常驻状态通知；新消息沿用外部通知频道及既有去重、隐私和详情跳转。常驻通知提供“停止接收”。

前台 Activity 与接收服务共享同一条实时连接。开启服务后离开 Activity 不再取消连接；网络断开后 2 秒起指数退避，最大 30 秒，重连前同步补齐。关闭后台接收、退出登录、会话失效或服务销毁时释放对应连接；前台仍可继续使用自己的连接。后台不会触发应用更新提示。

前台服务使用 specialUse 类型，并在 Manifest 声明持续接收自托管收件箱通知的用途，不将长期连接伪装为短时 dataSync。服务不导出，不新增接收密钥、供应商或常驻唤醒锁，不修改提醒的 AlarmManager。已有 WorkManager 继续作为补偿同步。

## 系统与真机验证

开启时要求已登录，并允许手机通知和后台状态通知。服务运行状态、连接状态和启动失败原因在设置页显示。用户可从“后台与电池设置”进入系统应用详情，手动允许后台运行。

Android Doze 与厂商省电策略仍可能限制网络，常驻服务不能保证任何手机在任何省电状态下即时送达；如锁屏延迟，需按手机系统设置允许后台运行。系统可以重建 sticky 服务；用户强行停止 APP 后需重新打开。不开启开关时保留原有定时同步行为。

真机验收：安装同签名新版 → 打开并等待同步 → 开启后台实时接收 → 确认常驻通知显示已连接 → 返回桌面或锁屏 → 服务器发送一条唯一测试消息 → 不进入 APP 即出现消息通知。再验证关闭开关、退出登录和网络恢复。

## 验证记录


正式 release 构建、R8 和 lintVitalRelease 通过。原签名 APK：dist/MyDesk-1.4.3-release.apk，versionCode=14，大小 5,458,079 字节。证书 SHA-256：`c3eb54d9aa145f3a96c41b566a507de2e8dbc4e44d51e561d5dc033b5b73f180`。APK SHA-256：`f437fd7b8b47c84232d3af58fcbe5e0c5d1ef24a9a2777dde2f4c9246bdc0fbc`。

已发布至现有服务器 release 更新渠道。原 1.4.2 安装包保留，旧清单已备份；未重启业务容器。公网 HTTPS 未登录更新接口返回 401，短期验证会话读取清单和完整下载 APK 均为 200，下载大小与摘要一致；验证会话已删除。


## Android 官方资料

- https://developer.android.com/develop/background-work/services/fgs/service-types#special-use
- https://developer.android.com/develop/background-work/services/fgs/timeout
- https://developer.android.com/training/monitoring-device-state/doze-standby
- https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work

## 提醒组件的更新条件

已同步的提醒由 Android 本地闹钟调度。本机操作直接更新组件。其他设备或 MyAgent 改期后，需要本机收到新快照才能取消原时间。建议在设置中打开后台实时接收，并允许通知和精确闹钟。离线、系统强行停止应用或限制后台活动时，跨设备更新可能延迟。
