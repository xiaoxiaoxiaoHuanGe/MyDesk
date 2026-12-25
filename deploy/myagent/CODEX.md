# MyAgent 与 Codex App Server

此页适用于已接入独立 MyAgent 的单用户 Linux 实例。仅使用工作台、提醒和小组件时无需配置此服务。

## 架构

MyDesk 负责登录和业务数据，MyAgent 负责线程映射、业务工具、模型代理、费用与审批。宿主机运行原生 Codex App Server。双方通过权限受限的 Unix 套接字通信。网关保管 API Key，宿主机工作区只通过本地代理访问模型。不要开放公网控制端口。

## 宿主机准备

以下布局基于 Ubuntu、systemd、Python 3.12 和 Linux x86_64，示例使用 Codex CLI 0.180.0。动态工具依赖实验性协议，升级 CLI 前应在隔离环境验证会话恢复、工具调用、审批拒绝和预算计数。

1. 创建无交互登录权限的独立用户和组 `mydesk-codex`。创建 root 管理的 `/opt/mydesk-codex`，放入本目录的 `codex_host.py`。从官方 npm 包核验并提取与系统架构匹配的 Codex 原生发行文件到 `native/`，保留 `bin/codex`、`bin/codex-code-mode-host`、`codex-path/rg` 及配套资源和执行权限。将项目 Python 依赖装入 `deps/`。
2. 在 `/var/lib/mydesk-codex` 下建 root 管理的 `root/` 与 `work/`。后者只放脱敏源码副本。建立专用账号所有、权限 0700 的 `sessions/` 和 `home/`。工作目录、原生线程与 MyDesk 数据分开，需要分别保护及备份。
3. 按 [systemd 模板](mydesk-codex.service) 准备根目录的挂载点。采用合并 usr 的系统需保留 bin、sbin、lib、lib64 到对应 usr 子目录的相对符号链接。在根目录内为该服务准备最小的 passwd、group、hosts 与 nsswitch.conf。不要挂载宿主机家目录、业务数据库、私钥、Docker 套接字或生产凭据。
4. 在 `/opt/myagent` 下创建 `codex-link`，属主为专用账号，组为网关的数字 GID 10001，权限 3770。网关以 UID 10001 运行，读写挂载到 `/codex`。宿主机服务把它挂载到 `/bridge`。如果启用离线计算，保留独立计算服务，套接字目录挂载到网关的 `/compute`。
5. 将以下配置写到 `/var/lib/mydesk-codex/home/.codex/config.toml`，使用账号可用的模型。不要在此文件填入密钥。

```toml
model = "gpt-6.2-sol"
model_provider = "mydesk"
web_search = "disabled"
check_for_update_on_startup = false

[model_providers.mydesk]
name = "MyDesk OpenAI"
base_url = "http://127.0.0.1:19571/v1"
wire_api = "responses"
request_max_retries = 1
stream_max_retries = 1

[projects."/sessions"]
trust_level = "trusted"

[analytics]
enabled = false
```

## 切换和验证

先备份原配置，确认没有运行中的任务或待审批操作。将服务模板安装至 systemd，执行 `systemctl daemon-reload` 和 `systemctl enable --now mydesk-codex`。核实 `codex-link/host.sock` 和服务状态，再使用 [Compose 配置](compose.yaml) 更新网关。已有生产执行器需要同步更新 `host_script.py` 的会话目录。数据库保留旧表名，切勿清空原来的对话和归档。

在手机打开 MyAgent，确认运行环境显示 Codex。先请求只读查询，再用同一对话追问。核对工具执行记录、费用和跨轮上下文。用隔离测试验证拒绝后没有执行，再停用旧运行服务。回退时恢复匹配的服务、网关镜像和执行器，不重放历史审批。

## 权限边界

原生命令依赖 systemd 的文件系统和网络隔离。普通会话可以写入持久工作区，同一服务账号下的工作目录不提供多租户隔离。附件和自动分析使用临时线程。生产变更通过独立运维执行器，授权后可获得管理员权限。审批摘要由模型生成，可能遗漏风险。不要批准来源不明的操作。
