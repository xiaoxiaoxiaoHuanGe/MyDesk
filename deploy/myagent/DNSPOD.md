# MyAgent 接入腾讯云 DNSPod 与 HTTPS

## 在现有北京服务器启用

主机已安装运维执行器、官方 SDK、配置命令和专用续期钩子。App 2.4.0 的原生审批卡即可使用。首次配置需准备以下资料。

| 资料 | 用途 |
| --- | --- |
| 腾讯云主账号 UIN、DNSPod 数字域名 ID | 只用于限定 CAM 策略的资源。域名 ID 与记录 ID 不同。 |
| 专用 CAM 子用户的数字 UIN | 运行时核对调用者。 |
| 子用户 SecretId 与 SecretKey | 仅在北京主机受保护的交互终端输入。 |
| 根域名及目标公网 IPv4 | 请填写自己的域名和服务器公网地址。下文的 example.com 和 192.0.2.10 仅为文档示例。 |

1. 在 [腾讯云 CAM 用户列表](https://console.cloud.tencent.com/cam) 新建只用于编程访问的子用户。不要授予管理员策略、DNSPod 全部权限或其它产品的管理权限。在 [DNSPod 控制台](https://console.cloud.tencent.com/cns) 核实资源归属、主域名和域名 ID。
2. 在 [CAM 策略](https://console.cloud.tencent.com/cam/policy) 新建自定义策略，复制 [JSON 模板](dnspod-policy.json)，替换 `OWNER_UIN` 和 `DOMAIN_ID` 后绑定给该子用户。多个域名对应多个资源。模板只授权列出域名、查看域名详情、查看记录以及创建、修改、删除记录。只读场景可去掉三项写权限。参见[官方授权资源表](https://cloud.tencent.com/document/product/598/99243)。
3. 为该子用户创建 API 密钥。主账号密钥会被拒绝。密钥不要交给聊天模型，也不要放进项目、手机、终端命令行或截图。
4. 从本机打开 SSH 交互终端，输入以下命令。两个密钥字段均隐藏，按提示输入子用户 UIN、域名和公网地址。身份与区域验证通过后输入 YES 保存。

```powershell
ssh -t admin@host.example.com "sudo /usr/local/sbin/myagent-dnspod configure"
```

如果已经在北京服务器终端，直接执行以下命令。

```sh
sudo /usr/local/sbin/myagent-dnspod configure
sudo /usr/local/sbin/myagent-dnspod check
```

配置命令通过 [STS GetCallerIdentity](https://cloud.tencent.com/document/product/1312/66098) 核对 CAMUser、主子账号不同以及子用户 UIN。然后只读检查域名列表、区域、解析记录和父域委派。任何一项失败都不会保存新的密钥。只会重启 myagent-ops，建议在没有待执行部署或审批时配置。权限变更和密钥轮换后重新检查。授权范围必须同时满足 CAM 和服务器域名清单。

## 环境变量与权限

systemd 的 myagent-ops.service 从 `/etc/myagent/dnspod.env` 读取下列变量。该文件属于 root，权限 0600，推荐用上面的配置命令写入。

| 环境变量 | 含义 |
| --- | --- |
| TENCENTCLOUD_SECRET_ID | 专用子用户的 SecretId |
| TENCENTCLOUD_SECRET_KEY | 配套 SecretKey |
| MYAGENT_CAM_UIN | 子用户 UIN |
| MYAGENT_DNS_ZONES | 允许管理的根域名，英文逗号分隔 |
| MYAGENT_SITE_ZONE | 未指定域名时用于建议新站点的根域名 |
| MYAGENT_PUBLIC_IPV4 | 北京服务器的公网 IPv4 |

模型、手机和 DSH 容器不接收腾讯云密钥。SDK 位于主机独立依赖目录，使用 DNSPod API 3.0，版本 2021-03-23。变更凭据后先核对身份。若需停用，撤销 CAM 授权并从环境文件移除凭据，重启 myagent-ops。请勿在公开工单里展示 systemd 环境变量或完整调试日志。

## 实际验收

```sh
sudo /usr/local/sbin/myagent-dnspod check
sudo /usr/local/sbin/myagent-dnspod test
```

第一条只读。第二条生成随机、未占用的临时 TXT 名称。输入 YES 后依次创建、回读、修改与检查解析。命令会展示准备删除的完整测试记录和 ID，只有输入 DELETE 才删除。中断、拒绝或状态异常时须核查该 ID，不能重复盲写。真实测试会改变该区域，建议使用专用测试域名。DNS 缓存可能滞后，应再次查询。

## 如何使用

- “列出 DNSPod 已授权的域名”“显示 example.com 的全部 DNS 记录”。结果过长时查看报告或对话文件。TXT 完整值只放在用户可见的记录清单，避免将整批 TXT 内容作为工具输出传给模型。
- “新增 demo.example.com 的 A 记录，指向北京公网 IP 192.0.2.10，TTL 600 秒。”
- “将 example.com 的记录 ID 123456 的 TTL 改为 900 秒。”这里的 ID 是示例。
- “给 example.com 新增 MX，主机 @，值 mail.example.net，优先级 10。”重要变更需要两次独立确认。
- “核实 demo.example.com 现在的 A 记录是否为 192.0.2.10。”
- “删除 example.com 下 ID 123456 的解析记录。”先核对原记录，再确认。

域名列表仅显示 CAM 与本机授权范围的交集。查询会检查实际委派。默认权威 NS 不允许直接改写。NS、MX、根记录和泛域名等重要项目需二次确认。普通写入也要确认。确认后重新读取委派及同名记录，对比通过才写入。API 受理、控制台回读、权威回答和本机递归缓存按不同阶段核验。多线路、外部缓存和 DNS 传播可能导致不同地区结果暂时不同。变更域名注册商或迁移管理权本身不能证明 DNSPod 已接管解析。

## GitHub 项目自动绑定

在同一条消息里写“部署 https://github.com/owner/repo 到北京服务器”。新项目默认建议 repo.example.com，仓库名会转成小写，连续非字母数字字符合并为短横线。也可指定完整子域名，或说“仅本机部署”来跳过域名和证书。已托管项目更新沿用原域名。没有凭据时公开发布会停止，不会自动把用户请求降级为公开或本地发布。

批准前核对仓库提交、端口、域名、A 记录、TTL、证书申请和失败回退范围。自动发布只用空闲子域名，不接管既有站点、通配冲突、AAAA、CNAME 或委派记录。确认后先验证隔离容器，再为 HTTP-01 设置临时验证路径，新增解析，核对 DNS，调用现有 Certbot 账户为单域名申请证书，检查 OpenResty 配置并验证本机与公网 HTTPS。需保证公网 80 和 443 可达、CAA 允许签发、域名符合服务器使用条件。使用已有匹配证书的旧站点仍沿用原流程。

DNS 或 HTTPS 失败时撤回本次站点和新容器，仅按审批卡授权回退本次创建且 ID 和内容仍相符的 A 记录。已有记录不会清理。未收到 API 回执时结果可能不确定，需要人工回读。证书文件和签发历史不会自动删除。已有 certbot.timer 负责续期，专用部署钩子只处理 myagent- 前缀且已登记的站点。参见 [Certbot Webroot 和续期说明](https://eff-certbot.readthedocs.io/en/stable/using.html)。

## 重新部署组件

在已有 Linux MyDesk 与 MyAgent 运维桥的主机上，先备份现有配置和程序。在独立暂存目录中放置同版本的 host_ops.py、host-ops.service、dns_provider.py、dns_site.py、dns_admin.py、dns_install.sh 和 dnspod.requirements.txt。用受信任的 Python 3.12 环境执行 `python3 -m pip install --only-binary=:all: --target ./deps -r dnspod.requirements.txt`。确认 1Panel 路径、原有签名密钥、Certbot 账户、OpenResty 挂载、续期定时器和验证目录与部署脚本一致后，首次执行 `sudo bash dns_install.sh`。脚本拒绝覆盖已有专用命令或密钥。升级时单独备份并替换相关程序，沿用私有环境文件，重启运维执行器。更新同版本 MyAgent 镜像，验证健康和只读 MCP。若异常，回退原镜像、执行器和 unit，保留解析及证书记录供核对。
