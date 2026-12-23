# MyAgent 服务诊断与分项审批

在 MyAgent 聊天中输入“帮我解决一下需要处理的两个服务器的问题”，或单独指定主机和服务。输入“只检查服务器告警”可先了解情况。每次最多处理六项当前服务告警。选择“确认执行”仅批准当前卡片，选择“拒绝”会跳过这一项。普通聊天文字无法签署审批。单张审批有效期为 15 分钟。已派发的操作需要等节点回执。

## 诊断范围

- 北京通过本机套接字读取单元退出状态、依赖和最近 50 条日志中的错误类别。原始日志不回传给模型。容器保留原有保护清单。对匹配系统安装包的登录新闻脚本，先校验路径、权限、文件归属和内容，再提出恢复执行权限的方案。复查失败时尝试回退权限。
- 洛杉矶节点上报 Kdump 状态、内存、自动预留标志和实际预留字节数。只有小内存节点启用自动预留、预留为零且服务启动失败时，才能提议停用转储。该方案丧失内核崩溃转储能力。若需要保留，请拒绝并另行评估内存与重启窗口。节点只接受指定动作和当前启动标识匹配的短期签名指令。成功回执和后续采样都匹配才关闭告警。
- 模型可通过 diagnose_incidents 连续查证，使用 repair_proposal 提交分项申请。只读调查、模型建议、离线脚本均无生产写权限。管理页暂停运维会阻止新的派发，不撤回已送达的指令。

## 升级已有的运维桥

1. 在没有活动任务或待处理审批时，备份两个节点上的旧脚本、systemd 单元和 MyAgent 镜像引用。保留原有会话、上报身份、审批签名密钥和 DNS 配置。
2. 北京在 /opt/myagent-ops 下生成独立 RSA 3072 位私钥 repair.pem，权限 0600。将对应公钥导出并核对指纹，只向洛杉矶传送公钥。密钥轮换前应等待已派发指令结束。
3. 洛杉矶将公钥放在 /etc/myagent/repair.pub，将 node.py 与 repair_la.py 放在 /opt/myagent，均由 root 管理。创建仅 root 可读写的 /var/lib/myagent-repair。把 myagent-repair.service 和 myagent-repair.path 装到 /etc/systemd/system，重新加载 systemd，启用并启动 path 单元，重启 myagent-node。保留非特权上报账号。确认上报包含 kdump 快照。
4. 北京更新 /opt/myagent-ops 下的 host_ops.py、repair_host.py、repair_la.py、project_scope.py，安装 host-ops.service 为 myagent-ops.service，重新加载 systemd 并重启该单元。确认只读诊断可用后，切换到同版本 MyAgent 镜像。
5. 检查 App 历史、节点心跳和活动告警。回退时先暂停派发，停用洛杉矶 path 单元，恢复旧节点、北京执行器和旧镜像。保留已使用票据记录，避免重复处理。

## 项目维护授权

默认不登记任何项目。仅针对由 MyAgent 部署的北京项目。管理员在 root 拥有且仅 root 可写的 /opt/myagent-ops/projects 中创建以容器全名命名的 JSON 文件，例如 agent-demo-12345678.json。repo 必须匹配已部署仓库。只列出可公开的非敏感选项。

```json
{"repo":"owner/demo","settings":{"LOG_LEVEL":["INFO","WARN"]},"wheels":{}}
```

Python 项目若需安装离线包，在相同目录放入已审核的 wheel，在 wheels 中将准确文件名映射到完整的小写 SHA-256。构建使用当前镜像且禁用网络，不自动下载其他依赖。批准后切换镜像并检查 HTTP 和容器状态，失败时尝试回退。配置及依赖属于当前镜像版本，从 GitHub 重新部署时需要核对这些变更。脚本在隔离 Python 环境中验证，不能直接在宿主机执行任意脚本。
