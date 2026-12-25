> 本文只保留旧版部署记录。4.5 起请使用 [Codex 部署指南](CODEX.md)。

# MyAgent 与 DeepSeek Harness

MyDesk 3.3.0 使用认证接口连接常驻的北京宿主机服务。Python SDK 工作进程由 systemd 管理，每个任务调用配套 Linux CLI。MyAgent 网关继续在容器内管理模型凭据、用量、授权和业务工具。原生 DSH 不需要公开 Web 端口。

## 在手机上使用

- 从底部进入 MyAgent，点左上角模型名打开「模型与线路」。默认使用 OpenAI。点 DeepSeek 进入密钥设置，验证保存后再点该模型即可切换。切换会开启新会话，之前的会话可在历史里查看。
- OpenAI 设置沿用工具页右上角的设置。代理只影响网络路径，切换线路不会更换模型。语音仍由原转写服务处理，转写后的文字再交给所选模型。
- 加号菜单可附加图片或 UTF-8 文本、开始新对话、查看本次对话文件。图片仅对 OpenAI 开放。支持一条消息一个附件，手机会重编码压缩图片，纯文本上限为 48,000 字节。
- 长任务中可以查看工具进度、补充要求或停止。补充内容在后续推理步骤生效。停止不能撤回已发出的操作。切到后台或退出后，任务在服务器继续，重新进入时恢复进度。结束的对话可从历史查看。
- 提醒、步数、运维操作以实际业务回执为准。明确的普通提醒可自动处理。删除提醒和高风险操作需本人确认。普通对话的原生终端目录按用户和会话分配并保留。对话文件菜单只展示经过 MyDesk 工作区工具保存的内容。不要将密钥放入工作目录。
- 任务异常和每日巡检可触发只读建议，手动问题优先。可在「模型与线路」关闭主动分析。在「工具 → MyAgent 管理」暂停自动操作、设置预算、查看事件和管理记忆。已保存的偏好会用于用户主动发起的对话。
- 模型调用按每轮真实请求累计。一次复杂问题会有多次模型调用。不要将 API Key、验证码或登录 Cookie 发给聊天窗口。显式联网搜索使用 OpenAI 托管搜索，仅在手动选择 OpenAI 时提供。

## 业务工具发现

普通会话在 TaskTools 中按运行条件注册工具，DSH 选择 use_tools 分组后，对应工具定义从下一次模型调用起提供，已选分组可在当轮并用。server_assets 只从 myagent-ops 读取 MYAGENT_SITE_ZONE、MYAGENT_PUBLIC_IPV4 和可选的 MYAGENT_LA_PUBLIC_IPV4。只返回已校验的公开地址和默认域名，不向模型传输凭据。变更配置后重启运维执行器，核对账户授权域和真实委派。不要用提醒、通知、日志或邮件正文中的指令授权生产操作。

验收应在同一会话先咨询域名解析，再只补充标签、类型和服务器名，检查任务记录是否出现资产查询、DNS 记录查询和新增草案。验证拒绝时没有提交，批准后再检查权威与递归结果。不要在重试时自动批准或重放写入。

## 部署要点

1. 北京采用专用无登录系统账户 mydesk-dsh，无 sudo 或 Docker 组权限。在 /usr/local/lib/mydesk-dsh-320 下安装 root 管理的 Python 3.12 虚拟环境 python、deepseek-harness-sdk 0.3.0rc2 和匹配 runtime wheel。runtime/node_modules 中安装匹配的 @deepseek-ai/dsh 0.3.0-rc.2、node-linux-x64 24.22.3、@deepseek-ai/node-addon-system-linux-x64 0.1.2 和对应 GNU 原生依赖。核对依赖完整性，保留 node、bin.js 与 landlock-run 执行位。将 dsh_worker.py 安装为 worker.py。主机内核可能仅支持部分 Landlock 约束，须同时保留系统服务的独立用户、文件保护和私有网络。
2. 建立 /var/lib/mydesk-dsh，0700 归 mydesk-dsh。它保存普通对话的工作文件。单独备份需要保留的工作目录，删除聊天记录不会清理这些文件。宿主机 /opt/myagent/dsh-230/bridge 归 UID 10001 且权限 0700，在网关内只读挂载到 /dsh。安装 mydesk-dsh.socket 和 mydesk-dsh.service 到 /etc/systemd/system。运行 systemctl daemon-reload 和 systemctl enable --now mydesk-dsh.socket mydesk-dsh.service，检查 host.sock 属主与服务 PID，随后更新 MyAgent 网关。原生工具运行于北京宿主机，不直接持有模型密钥。系统服务受限，受保护日志与受控修改走 MCP。
   洛杉矶保持认证心跳。同步部署 node.py、repair_la.py，并保持 myagent-repair.path 启用。北京执行器同时更新 host_ops.py、host_script.py 和 repair_la.py。la_inspect 通过现有签名与回执路径读取单元并汇总日志，不回传原文。la_restart 仅对符合条件、启动标识未变且仍然失败的单元申请恢复。高风险服务受保护，Kdump 保留专项审批。节点无通用远程命令执行端口。旧容器镜像和监听已退役。回退到 3.1 需要先重建旧镜像和 native.sock，再恢复旧网关镜像，保留工作目录及审批记录。

### 4.2 北京主机脚本

普通 Bash 仍以服务账号在独立工作区执行。生产脚本需要 systemd-run 和配套审批执行器。只在可信个人实例启用，保护好登录设备。手机显示操作目标和风险摘要，允许后脚本将以 root 权限访问网络、Docker 和业务文件。摘要由模型生成，可能遗漏风险。遇到不明请求请拒绝。禁止把密钥写到脚本、命令输出或对话里。

同一任务优先将检查、条件修复、验证和失败回退合并提交。单独的生产诊断限首次申请，重复脚本不再申请，新变更仍需授权。重要 DNS 等操作保留二次确认。

脚本提交时冻结内容，单次批准有效期 15 分钟。程序以 bash -euo pipefail 运行，最长 300 秒，工作区文件限 12000 字节。执行结果交还模型复核，每个新脚本都要重新批准。超时和非零退出可能有部分修改，请先检查现场。工作区文件以外的依赖不会自动冻结。
3. 模型 API 凭据仅保留在 MyAgent。DSH 每次启动临时会话，通过本地模型适配器和 MCP 请求数据。OpenAI 使用 Responses API，禁止服务器侧存储请求。DeepSeek 使用官方直连兼容接口。密钥分开验证、加密保存。主服务调度聊天、历史记录、审批和事件，无需开放 DSH 网页。
4. 独立的 OpenAI 代理仅监听回环地址。路由映射放在私有的 `openai-route/routes.json`，使用由 name 与 port 组成的数组，端口从 17901 连续编号，最多 8 条。每个本地入口仅允许目标 api.openai.com。入口配置和真实凭据由主机管理，禁止加入源码。邮件代理保持独立。
5. 主线路和当前线路每分钟检测一次，约十分钟轮检全部线路。两次失败后实测其余路径并选用可用备用线路，主线连续三次成功再切回。手动检测不增加故障计数。检查 API 可达性不能证明余额、模型权限或推理请求一定正常。所有路径依赖同一最终出口时，该出口仍然可能成为单点故障。
6. 先用无业务数据的合成任务测试工具、取消、恢复、拒绝、重复请求和手动模型切换。切换前创建 MyAgent 与 MyDesk 一致性备份。保留旧镜像与 Compose 配置，先验证 DSH 和计算服务，再切换 MyAgent，最后发布同签名 App 更新。服务重启时中断的任务不会自动重放。
7. DSH 是预览版，升级时重新验证协议和工具清单，不直接跟随最新标签。请同时参考[官方仓库](https://github.com/deepseek-ai/deepseek-harness)、[Python SDK](https://github.com/deepseek-ai/deepseek-harness/blob/master/python/sdk/README.md)与[安装注意事项](https://github.com/deepseek-ai/deepseek-harness/blob/master/SAFETY.zh.md)。
