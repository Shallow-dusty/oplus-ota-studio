# Codex 重构任务书 · OPlus OTA Studio v2-lite（对标原版纯 Kotlin 重写）

## 0. 背景与仓库信息

- **目标仓库**：`/Users/shallow/10.Platform-Asgard/01.Android/02.OPlusOTAStudio`（已基于 `origin/main` 创建干净分支 `refactor/v2-lite`）
- **权威需求文档**：`docs/specs/v2-lite-requirements.md`（先完整通读！）
- **项目红线（见仓内 `AGENTS.md`）**：
  - **高粒度、可独立回滚的小提交**（Conventional Commits，按下方 5 个 Slice 分步提交，不把无关改动混成一坨）；
  - **严禁 push / force-push / 操作远端 PR**；若子窗口无法连接 1Password SSH Agent，停在干净暂存态或告知主窗口验签提交，严禁绕过签名；
  - **严禁引入 Room / WorkManager / KSP / Go / gomobile / 第三方下载框架**；
  - 保持包名 `dev.shallowdusty.oplusotastudio`、`minSdk = 26`、`targetSdk = 36`、`compileSdk = 37` 与既有 Gradle Wrapper（`9.6.1`）/ AGP（`9.2.1`）/ Kotlin（`2.4.0`）。

---

## 1. 本机 Android 构建环境变量（macOS ARM64）

本机已按 Device-Ops 基线安装 Android Studio 随附 JBR 与 Android SDK（`android-37.0` + Build-Tools `36.0.0`/`37.0.0`），跑 Gradle 前务必显式导出：

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"
```

---

## 2. 分 Slice 实施计划（严格按顺序，每 Slice 编译测试全绿后单独提交）

### Slice 1 · 收敛工程为极简 2 模块骨架（`:core-ota` + `:app`）
- 更新 `settings.gradle.kts`：仅保留 `include(":core-ota", ":app")`。
- 删除 `main` 上旧的空壳模块目录：`core-model/`、`feature-lookup/`、`feature-downloads/`。
- 更新 `gradle/libs.versions.toml` 与根 `build.gradle.kts`：
  - 新增 `kotlin-jvm` 插件（与 `kotlin = "2.4.0"` 对齐）、`kotlinx-serialization` 插件（用于安全解析 OTA JSON 响应与本地历史）；
  - 依赖保持极简：`okhttp` + `okhttp-mockwebserver`、`kotlinx-serialization-json`、`kotlinx-coroutines-core/android/test`、`org.apache.commons:commons-compress` + `org.tukaani:xz`（用于 `REPLACE_BZ` / `REPLACE_XZ` 解压）、`junit-jupiter`、`androidx-datastore-preferences`；
  - 移除未使用的 `navigation-compose`（单屏 + `ModalBottomSheet` 无需 NavHost）。
- 创建纯 JVM 模块 `core-ota/build.gradle.kts`（`plugins { alias(libs.plugins.kotlin.jvm); alias(libs.plugins.kotlin.serialization) }` + JUnit 5 `useJUnitPlatform()`）。
- 同步精简 `.github/workflows/ci.yml`（跑 `:core-ota:test`、`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`；保留 `JDK 17` 或与本机兼容版本）。

### Slice 2 · 实现 `:core-ota` 加密协议客户端与直链解析 + 纯 JVM 单测
按 `docs/specs/v2-lite-requirements.md` §3.1–§3.3 实现：
- `OtaRegion.kt`：12 区服、4 节点池、精确 RSA 公钥、`negotiationVersion`、`defaultCarrierId`、`defaultLanguage`；
- `OtaModels.kt`：`OtaQueryRequest`（含版本号自动补全、Model 自动推导）、`UpdateMode` (`Stable`/`Taste`)、`OtaLookupOutcome` (`Found`/`NoUpdate`/`Error`)、`OtaUpdateResponse`、`OtaComponentPacket`、`ResolvedDownloadUrl`；
- `OplusCrypto.kt`：AES-256-CTR 无填充加解密、RSA-OAEP-SHA1 `protectedKey` 构造、SHA-256 `deviceId` 与随机 64-hex 默认 `deviceId`；
- `OplusOtaClient.kt`：`POST https://<host>/update/v6`，完整 Header 与加密 `params`，解密响应并处理 200 / 304 / 2004 / 错误码 / 异常 JSON；支持自定义 `baseUrlOverride`（供 `MockWebServer` 注入测试）；
- `DownloadUrlResolver.kt`：识别 `/downloadCheck` 并用 `followRedirects(false)` + `userid: oplus-ota|` 抓取 301/302 `Location`；解析 `expires` / `x-oss-expires`（兼容秒与毫秒）；
- 补齐 `OplusCryptoTest`、`OplusOtaClientTest`、`DownloadUrlResolverTest` 并确保 `./gradlew :core-ota:test` 全绿。

### Slice 3 · 实现 `:core-ota` HTTP Range、ZIP64、`metadata` 与 `payload.bin` 单分区提取 + 单测
按 `docs/specs/v2-lite-requirements.md` §3.4 实现：
- `HttpRangeReader.kt`：可实例化、支持自定义 `OkHttpClient`、`Range: bytes=0-0` 探测总长、`readRange(offset, length)` 与流式 `readRangeTo(offset, length, sink)`；
- `RemoteZipReader.kt`：支持标准 ZIP 与 **ZIP64**（含 EOCD64 与 Central Directory Extra Field `0x0001` 64 位偏移/尺寸），按条目名定位 `dataOffset` / `compressedSize` / `uncompressedSize` / `compressionMethod`；
- `OtaMetadataReader.kt`：远端读取 `META-INF/com/android/metadata`（兼容 Stored 与 Deflate），解析构建时间戳、安全补丁等键值；
- `PayloadManifestParser.kt`：纯 Kotlin protobuf wire reader（~120 行，零 `protoc` 插件），解析 `CrAU` v2 头 + `DeltaArchiveManifest` / `PartitionUpdate` / `PartitionInfo` / `InstallOperation` / `Extent`，正确跳过未知 wire fields；
- `PartitionExtractor.kt`：按需 Range 提取单个分区到指定 `OutputStream` / `File`，支持 `REPLACE (0)`、`REPLACE_BZ (1)`、`ZERO (6)`、`DISCARD (7)`、`REPLACE_XZ (8)`；对增量差分操作给出清晰中文/英文错误码；实时进度回调、支持协程取消、提取完毕强制校验 `SHA-256`；
- 补齐 `RemoteZipAndMetadataTest`、`PayloadManifestAndExtractorTest`（用内存合成真实 ZIP + `CrAU` v2 `payload.bin` 通过 `MockWebServer` Range 端到端验证）并确保 `./gradlew :core-ota:test` 全绿。

### Slice 4 · 重构 `:app` 单屏 Material 3 UI、查询历史与系统下载/分区落盘
按 `docs/specs/v2-lite-requirements.md` §4 实现：
- 清理 `app/src/main/kotlin/...` 中旧版 v0.0 假绑定与双 Tab 壳代码；
- 实现 `DeviceProperties.kt`（安全反射读取 `ro.build.version.ota`、`ro.product.model`、`ro.product.device` 等，失败静默返回空串，绝不崩溃）；
- 实现 `QueryHistoryStore.kt`（DataStore Preferences 存储 JSON 列表，按 `(otaVersion, model, region, mode)` 去重并保留最近 20 条）；
- 实现 `PartitionSaver.kt`：
  - 单分区提取文件写入 `Downloads/OPlusOTAStudio/<safeVersion>/<partition>.img`（API 29+ 走 `MediaStore.Downloads` 先写临时文件校验 SHA-256 通过后再设为 `IS_PENDING = 0`，失败自动删除占位项；API 26-28 写入应用外部下载目录或公共目录并说明路径）；
  - 全量包下载封装系统 `DownloadManager` 入队（失败时回退打开浏览器 / 提示复制链接）；
- 实现原生 Material 3 UI：
  - `HomeViewModel.kt` + `HomeScreen.kt` + `ResultCard.kt` + `UpdateLogSheet.kt`（安全渲染更新日志，禁止 WebView JS/File 访问或做纯文本渲染）+ `PartitionListSheet.kt`（搜索过滤 + 单分区提取进度与取消）+ 关于/免责对话框；
  - 完整中英文资源 `values/strings.xml` 与 `values-zh-rCN/strings.xml`；
  - 更新 `AndroidManifest.xml`（仅保留 `INTERNET` 权限，API <= 28 按需 `WRITE_EXTERNAL_STORAGE maxSdkVersion="28"`，移除多余前台服务/WorkManager 声明）。
- 补齐 `HomeViewModelTest` 与 `QueryHistoryStoreTest`。

### Slice 5 · 文档同步与全量门禁收口
- 更新仓库根目录 `README.md` 与 `AGENTS.md`（指向新权威规格 `docs/specs/v2-lite-requirements.md`，说明新的 2 模块结构与构建测试命令，如实标注免责边界）；
- 跑完下方全部验证门禁，确认 0 error / 0 lint fatal / 工作树干净。

---

## 3. 最终验证门禁命令

```bash
cd /Users/shallow/10.Platform-Asgard/01.Android/02.OPlusOTAStudio
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$JAVA_HOME/bin:$PATH"

./gradlew :core-ota:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --stacktrace
git status --short
git log --oneline origin/main..HEAD
```

注意：如因 Gradle 9.6.1 与 JBR 25 存在兼容性问题，先查看具体报错并在任务汇报中明确说明，不要私自降级/魔改系统环境。全部通过后回报提交列表、文件结构总览、各模块单测与 Lint/APK 构建结果（**不要 push**）。
