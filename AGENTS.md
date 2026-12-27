# 发布检查

- 不提交运行数据、真实地址、密钥、签名文件或本机配置。
- 发布前运行测试并校验 APK 包名、签名和校验和。保留更新渠道的旧产物用于回退。
- 日常清理保留 Gradle 用户目录、Robolectric 依赖、android/.gradle 和 android/app/build 增量缓存。临时分支构建也复用 GRADLE_USER_HOME。
