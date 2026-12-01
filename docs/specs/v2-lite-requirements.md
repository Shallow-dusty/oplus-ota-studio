# OPlus OTA Studio v2-lite · 需求与架构规格书

> **定位**：对标原版 `OplusUpdater-android`（原作者 `houvven/OplusUpdater-android`）的极简实用型 Android 原生 OTA 工具，采用 **纯 Kotlin（彻底去除 Go / gomobile）+ 原生 Material 3（Jetpack Compose）+ 极简 2 模块（`:core-ota` + `:app`）** 重构。<br>
> **替代说明**：本规格书取代旧版过度设计的 7 模块规格（`docs/superpowers/specs/2026-06-29-oplus-ota-studio-design.md`）。

---

## 1. 产品目标与明确边界

### 做什么（v2-lite 核心能力）
1. **一屏查询官方加密 OTA（`/update/v6`）**：覆盖 OPlus（OPPO / OnePlus / realme）全区服（12 个地区、4 大节点池）与正式/尝鲜模式（`manual` / `taste`）；支持本机属性自动填充与手动输入。
2. **结果解析、更新日志与真实直链解析**：
   - 展示版本名、OTA 版本号、Android 版本、ColorOS/OS 版本、安全补丁、包体大小、MD5、发布时间、更新日志（HTML/文本弹窗）；
   - 自动识别 `/downloadCheck` 跳转链，携带 `userid: oplus-ota|` 抓取 302 `Location` 真实 CDN 直链，并解析 `Expires` / `x-oss-expires` 过期时间；
   - 一键复制直链、调用系统 `DownloadManager` 或外部浏览器/下载器下载。
3. **远端 ZIP 免全量下载读取 `metadata` 与 `payload.bin` 分区提取**（玩机 / Root 核心刚需）：
   - 仅靠 HTTP `Range` 请求读取远端 6 GB+ ZIP 包的 `META-INF/com/android/metadata`（补全构建时间、安全补丁等字段）；
   - 通过 HTTP `Range` 定位 `payload.bin` 并解析 ChromeOS `DeltaArchiveManifest`（纯 Kotlin protobuf 线格式解码，无需 `protoc` 插件），列出全部分区名、大小、SHA-256；
   - 支持按需**提取单个分区**（如 `init_boot.img` / `boot.img` / `vbmeta.img`）直接保存到系统公共 `Downloads/OPlusOTAStudio/`（Android 10+ 走 `MediaStore.Downloads`）并实时校验 SHA-256。
4. **轻量本地查询历史**：保留最近查询的 `(otaVersion, model, region, nvCarrier, mode)` 记录（上限 20 条），一键回填或清空。

### 明确不做什么（反过度设计红线）
- **不自造全量包断点续传下载引擎**：砍掉旧 PR #1 的 `core-download`、`core-storage`、Room 4 版迁移、WorkManager 串行队列、BatteryGate、MemoryPressureGate、RollingFileLogStore、DownloadTempFileJanitor；全量 6 GB+ ZIP 下载交给系统 `DownloadManager` 或复制直链给专业下载器。
- **不引入 Go / gomobile**：协议加密、HTTP、ZIP64、protobuf 解析全部使用纯 Kotlin / JVM 标准库实现。
- **不做 Root 刷写 / Boot 修补 / PC 端伴侣**：保持零 Root 权限即可完成查询与分区提取。
- **不伪造官方品牌**：中立包名 `dev.shallowdusty.oplusotastudio`，明确声明非官方应用；哈希仅校验下载/分区完整性，不宣称验证 OPlus OTA 签名。

---

## 2. 极简 2 模块架构

目标源码总量控制在 **~18–22 个 Kotlin 文件**，消除一切跨模块样板代码：

```text
02.OPlusOTAStudio/
├── settings.gradle.kts          # 仅 include(":core-ota", ":app")
├── build.gradle.kts
├── gradle/libs.versions.toml
├── core-ota/                    # 纯 Kotlin JVM 库（org.jetbrains.kotlin.jvm，零 Android 依赖，秒级单测）
│   └── src/main/kotlin/dev/shallowdusty/oplusotastudio/ota/
│       ├── OtaRegion.kt         # 12 区服、4 节点池、默认 nvCarrier/language/RSA 公钥/negotiationVersion
│       ├── OtaModels.kt         # QueryRequest, UpdateMode, OtaResponse, ComponentPacket, ResolvedUrl, OtaError
│       ├── OplusCrypto.kt       # AES-256-CTR + RSA-OAEP-SHA1 protectedKey + SHA-256 deviceId
│       ├── OplusOtaClient.kt    # /update/v6 请求构造、加解密、响应解析（支持注入 OkHttpClient & 代理）
│       ├── DownloadUrlResolver.kt # /downloadCheck 302 Location 解析 + Expires / x-oss-expires 过期时间解析
│       ├── HttpRangeReader.kt   # 可实例化、线程安全、支持 MockWebServer 的 HTTP Range 随机读取器
│       ├── RemoteZipReader.kt   # ZIP / ZIP64 EOCD + Central Directory + Local Header 定位（兼容 >4GiB 包）
│       ├── OtaMetadataReader.kt # 远端读取 META-INF/com/android/metadata（兼容 Stored 与 Deflate）
│       ├── PayloadManifestParser.kt # 纯 Kotlin protobuf wire 解码 DeltaArchiveManifest / PartitionUpdate / InstallOperation
│       └── PartitionExtractor.kt # 按需 Range 拉取单分区（REPLACE / REPLACE_BZ / REPLACE_XZ / ZERO / DISCARD）+ SHA-256 校验
└── app/                         # Android Compose Material 3 单屏应用
    └── src/main/kotlin/dev/shallowdusty/oplusotastudio/
        ├── MainActivity.kt
        ├── OtaAppContainer.kt   # 极简手工 DI 容器（OkHttpClient, OplusOtaClient, HistoryStore 等）
        ├── device/DeviceProperties.kt   # 本机 ro.build.version.ota / ro.product.model 等只读反射兜底
        ├── data/QueryHistoryStore.kt    # DataStore Preferences / SharedPreferences 存 JSON 历史（<=20 条）
        ├── data/PartitionSaver.kt       # MediaStore.Downloads（API 29+）/ Downloads（API 26-28）落盘 + DownloadManager 封装
        └── ui/
            ├── theme/Theme.kt           # 原生 Material 3（动态取色 + 深浅色适配）
            ├── HomeViewModel.kt         # 单一 StateFlow：表单状态、查询结果、直链解析、Metadata、分区列表与提取进度
            ├── HomeScreen.kt            # 主屏：查询表单 + 历史芯片/下拉 + 结果卡片
            ├── ResultCard.kt            # 结果展示：版本信息、直链与过期时间、复制/系统下载/更新日志/查看分区按钮
            ├── UpdateLogSheet.kt        # ModalBottomSheet 展示更新日志（安全渲染，禁止 JS 执行）
            └── PartitionListSheet.kt    # ModalBottomSheet 展示 payload.bin 分区列表、搜索过滤与单分区提取进度
```

---

## 3. 核心协议与技术契约

### 3.1 地区与服务器矩阵（全 12 区服 · 4 节点池）

| Region | 说明 | Host | 默认 `nvCarrier` | 默认 `language` | `negotiationVersion` | 公钥池 |
|---|---|---|---|---|---|---|
| `CN` | 中国大陆 | `component-ota-cn.allawntech.com` | `10010111` | `zh-CN` | `1615879139745` | `CN` |
| `EU` | 欧洲 | `component-ota-eu.allawnos.com` | `01000100` | `en-GB` | `1615897067573` | `EU` |
| `IN` | 印度 | `component-ota-in.allawnos.com` | `00011011` | `en-IN` | `1615896309308` | `IN` |
| `SG` | 新加坡（默认国际池） | `component-ota-sg.allawnos.com` | `01011010` | `en-SG` | `1615895993238` | `SG` |
| `GL` | 全球 / 美版 | `component-ota-sg.allawnos.com` | `10100111` | `en-US` | `1615895993238` | `SG` |
| `RU` | 俄罗斯 | `component-ota-sg.allawnos.com` | `00110111` | `ru-RU` | `1615895993238` | `SG` |
| `TR` | 土耳其 | `component-ota-sg.allawnos.com` | `01010001` | `tr-TR` | `1615895993238` | `SG` |
| `TH` | 泰国 | `component-ota-sg.allawnos.com` | `00111001` | `th-TH` | `1615895993238` | `SG` |
| `ID` | 印尼 | `component-ota-sg.allawnos.com` | `00110011` | `id-ID` | `1615895993238` | `SG` |
| `TW` | 中国台湾 | `component-ota-sg.allawnos.com` | `00011010` | `zh-TW` | `1615895993238` | `SG` |
| `MY` | 马来西亚 | `component-ota-sg.allawnos.com` | `00111000` | `ms-MY` | `1615895993238` | `SG` |
| `VN` | 越南 | `component-ota-sg.allawnos.com` | `00111100` | `vi-VN` | `1615895993238` | `SG` |

- **4 把标准 RSA X.509 公钥**（Base64 DER，去除 PEM 头尾换行，用 `RSA/ECB/OAEPWithSHA-1AndMGF1Padding` 加密 Base64(32B AES key)）：
  - `CN`：`MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEApXYGXQpNL7gmMzzvajHaoZIHQQvBc2cOEhJc7/tsaO4sT0unoQnwQKfNQCuv7qC1Nu32eCLuewe9LSYhDXr9KSBWjOcCFXVXteLO9WCaAh5hwnUoP/5/Wz0jJwBA+yqs3AaGLA9wJ0+B2lB1vLE4FZNE7exUfwUc03fJxHG9nCLKjIZlrnAAHjRCd8mpnADwfkCEIPIGhnwq7pdkbamZcoZfZud1+fPsELviB9u447C6bKnTU4AaMcR9Y2/uI6TJUTcgyCp+ilgU0JxemrSIPFk3jbCbzamQ6Shkw/jDRzYoXpBRg/2QDkbq+j3ljInu0RHDfOeXf3VBfHSnQ66HCwIDAQAB`
  - `EU`：`MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAh8/EThsK3f0WyyPgrtXb/D0Xni6UZNppaQHUqHWo976cybl92VxmehE0ISObnxERaOtrlYmTPIxkVC9MMueDvTwZ1l0KxevZVKU0sJRxNR9AFcw6D7k9fPzzpNJmhSlhpNbt3BEepdgibdRZbacF3NWy3ejOYWHgxC+I/Vj1v7QU5gD+1OhgWeRDcwuV4nGY1ln2lvkRj8EiJYXfkSq/wUI5AvPdNXdEqwou4FBcf6mD84G8pKDyNTQwwuk9lvFlcq4mRqgYaFg9DAgpDgqVK4NTJWM7tQS1GZuRA6PhupfDqnQExyBFhzCefHkEhcFywNyxlPe953NWLFWwbGvFKwIDAQAB`
  - `IN`：`MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAwYtghkzeStC9YvAwOQmWylbp74Tj8hhi3f9IlK7A/CWrGbLgzz/BeKxNb45zBN8pgaaEOwAJ1qZQV5G4nProWCPOP1ro1PkemFJvw/vzOOT5uN0ADnHDzZkZXCU/knxqUSfLcwQlHXsYhNsAm7uOKjY9YXF4zWzYN0eFPkML3Pj/zg7hl/ov9clB2VeyI1/blMHFfcNA/fvqDTENXcNBIhgJvXiCpLcZqp+aLZPC5AwY/sCb3j5jTWer0Rk0ZjQBZE1AncwYvUx4mA65U59cWpTyl4c47J29MsQ66hqWv6eBHlDNZSEsQpHePUqgsf7lmO5Wd7teB8ugQki2oz1Y5QIDAQAB`
  - `SG`：`MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAkA980wxi+eTGcFDiw2I6RrUeO4jL/Aj3Yw4dNuW7tYt+O1sRTHgrzxPD9SrOqzz7G0KgoSfdFHe3JVLPN+U1waK+T0HfLusVJshDaMrMiQFDUiKajb+QKr+bXQhVofH74fjat+oRJ8vjXARSpFk4/41x5j1Bt/2bHoqtdGPcUizZ4whMwzap+hzVlZgs7BNfepo24PWPRujsN3uopl+8u4HFpQDlQl7GdqDYDj2zNOHdFQI2UpSf0aIeKCKOpSKF72KDEESpJVQsqO4nxMwEi2jMujQeCHyTCjBZ+W35RzwT9+0pyZv8FB3c7FYY9FdF/+lvfax5mvFEBd9jO+dpMQIDAQAB`

### 3.2 `/update/v6` 请求与响应契约

- **输入规范化**：
  - `otaVersion`：若少于 3 段 `_` 或 `.`（如只填 `LE2120_11.H` 或 `PJZ110_15.0`），自动补齐 `.01_0001_197001010000`；
  - `model`：留空时取 `otaVersion` 首段（`split("_").first()`），`EU` 自动拼 `EEA`、`IN` 自动拼 `IN`（若原串未带后缀）；
  - `nvCarrier`：留空时用当前 `OtaRegion.defaultCarrierId`；
  - `mode`：`UpdateMode.Stable ("manual")` 或 `UpdateMode.Taste ("taste")`；
  - `deviceId`：若用户输入 IMEI 则取 `SHA-256(imei).uppercase()`（64 hex），否则生成 32 字节随机 64 位 hex（不硬编码全 0，也不收集本机真实 IMEI）。
- **请求**：`POST https://<host>/update/v6`
  - Headers：`language`, `androidVersion: "unknown"`, `colorOSVersion: "unknown"`, `otaVersion`, `model`, `mode`, `nvCarrier`, `version: "2"`, `deviceId`, `Content-Type: "application/json; charset=utf-8"`, `protectedKey: {"SCENE_1":{"protectedKey":"<RSA-OAEP>","version":"<now+24h nanos>","negotiationVersion":"<pool version>"}}`。
  - 明文 Payload：
    ```json
    {"mode":"0","time":1700000000000,"isRooted":"0","isLocked":true,"type":"0","deviceId":"<64-hex>","opex":{"check":true}}
    ```
  - 请求体：`{"params":"{\"cipher\":\"<AES-256-CTR Base64>\",\"iv\":\"<16B IV Base64>\"}"}`（注意外层 `params` 是 JSON 字符串，与 OPlus 服务端约定一致）。
- **响应解析**：
  - `responseCode == 304` 或 `responseCode == 2004`（空组件）→ 返回 `NoUpdate`；
  - `responseCode != 200` → 返回带 `responseCode` 和 `errMsg` 的错误；
  - `responseCode == 200` → 解析 `body`（JSON 字符串内含 `cipher` 与 `iv`），用同一 32B AES key 解密 AES-256-CTR 得到明文 JSON，反序列化 `UpdateQueryResponse`（字段对齐原版：`versionName`/`realVersionName`, `otaVersion`/`realOtaVersion`, `osVersion`/`realOsVersion`/`colorOSVersion`, `androidVersion`/`realAndroidVersion`, `securityPatch`/`securityPatchVendor`, `publishedTime`, `description.panelUrl`, `components[*].componentPackets.{url,manualUrl,size,md5,id,type,vabInfo}`）。

### 3.3 真实直链解析（`DownloadUrlResolver`）

- 优先取组件包 `manualUrl`，为空再取 `url`；
- 若 URL 包含 `/downloadCheck`：使用 `followRedirects(false)` 的 `OkHttpClient` 发起 `GET` 并附带 Header `userid: oplus-ota|`，读取 `301`/`302` 的 `Location` 头作为真实 CDN 直链；
- 解析直链 query 参数中的 `expires` 或 `x-oss-expires`（不区分大小写，epoch 秒或毫秒自动识别），格式化展示给用户，并在临近/已过期时提供「重新解析」按钮。

### 3.4 远端 ZIP64、`metadata` 与 `payload.bin` 分区提取

- **`HttpRangeReader`**：非单例实例类，构造时注入 `OkHttpClient` 与 `url`，携带移动端 `User-Agent`；首次用 `Range: bytes=0-0` 解析 `Content-Range: bytes 0-0/<total>` 获取精确文件长度，支持任意 `readRange(offset, length)` 与流式分块读取（严禁把整块大分区一次性读爆内存）。
- **`RemoteZipReader`**：
  - 读取文件末尾（先 4 KiB，若未命中 EOCD 则最多扩展至 64 KiB）查找 EOCD (`0x06054b50`)；
  - 完整支持 **ZIP64**（Locator `0x07064b50` + EOCD64 `0x06064b50` + Central Directory 条目中 `0xFFFFFFFF` 对应的 ZIP64 Extra Field `0x0001` 偏移/大小），确保 6.5 GB+ OPlus 全量包定位 `payload.bin` 与 `META-INF/com/android/metadata` 零越界；
  - 返回 `ZipEntryInfo(name, localHeaderOffset, dataOffset, compressedSize, uncompressedSize, compressionMethod)`。
- **`OtaMetadataReader`**：
  - 通过 `RemoteZipReader` 定位 `META-INF/com/android/metadata`，支持 Stored (`0`) 与 Deflate (`8`, raw `Inflater(true)`) 解压，提取 `post-timestamp`（构建时间）、`post-security-patch-level`、`pre-device`、`ota-type` 等字段。
- **`PayloadManifestParser`（纯 Kotlin protobuf 线格式解码，零 `protoc` 依赖）**：
  - 校验头部魔数 `"CrAU"`、format version `== 2`、uint64 `manifestSize`、uint32 `metadataSignatureSize`，计算 `dataOffset = payloadOffset + 24 + manifestSize + metadataSignatureSize`；
  - 按 AOSP `update_metadata.proto` 精确字段号解析：
    - `DeltaArchiveManifest`: `block_size` (3, default 4096), `minor_version` (12), `partitions` (13), `max_timestamp` (14), `security_patch_level` (18)
    - `PartitionUpdate`: `partition_name` (1), `new_partition_info` (7 → `PartitionInfo{size=1, hash=2}`), `operations` (8)
    - `InstallOperation`: `type` (1), `data_offset` (2), `data_length` (3), `dst_extents` (6 → `Extent{start_block=1, num_blocks=2}`), `data_sha256_hash` (8)
  - 跳过未知字段（正确处理全部 protobuf wire types 0/1/2/5），保证兼容未来 Android 新字段。
- **`PartitionExtractor`**：
  - 支持全量包全部标准操作：`REPLACE (0)`、`REPLACE_BZ (1)`、`ZERO (6)`、`DISCARD (7)`、`REPLACE_XZ (8)`；若遇到增量包操作（`SOURCE_COPY=4` / `SOURCE_BSDIFF=5` / `BROTLI_BSDIFF=10` 等）或未支持压缩格式，**明确返回可读错误**（如“当前包为增量差分包，仅支持全量包单分区提取”），绝不静默写出损坏镜像；
  - 按 `dst_extents` 精确写到输出文件/流并回调进度 `(doneOps, totalOps)`，同时计算最终镜像 SHA-256，与 `new_partition_info.hash` 比对；校验失败删除半成品并报错。

---

## 4. UI 与交互规格（原生 Material 3）

- **单屏主页（`HomeScreen`）**：
  1. TopAppBar：标题「OPlus OTA Studio」+ 右上角「关于 / 免责说明」图标按钮。
  2. **查询卡片**：
     - `OTA 版本号` 输入框（首次启动尝试只读反射 `ro.build.version.ota` 自动填充，并提供「重新识别本机」按钮；支持手动输入与一键清空）；
     - `地区` 下拉选择器（12 区服中文/代码双显，默认 `CN`）+ `通道模式` 分段按钮（正式 `manual` / 尝鲜 `taste`）；
     - 可折叠「高级参数」区：`机型 Model`（留空自动推导并提示）、`运营商 nvCarrier`（留空按区服默认）、`IMEI（可选，本地 SHA-256 脱敏）`；
     - 主操作按钮「查询更新」（查询中显示 `CircularProgressIndicator` 且防重复点击）。
  3. **查询历史条**（有记录时显示）：横向可滚动 Chip 或下拉列表，点击直接回填参数，提供「清空历史」。
  4. **查询结果卡片（`ResultCard`）**：
     - 展示：版本名、OTA 版本、OS/Android 版本、安全补丁（若远端 metadata 补全成功则一并展示构建时间）、包大小、MD5、组件包列表（主包置顶）；
     - 真实直链区：展示已解析链接状态 + 过期时间（如 `2026/12/01 18:30:00`）+ 「重新解析」按钮；
     - 底部操作栏：「复制直链」、「系统下载（DownloadManager）」、「更新日志（弹窗）」、「提取分区（`payload.bin` 弹窗）」。
- **更新日志底部弹窗（`UpdateLogSheet`）**：
  - 优先安全加载 `description.panelUrl`（若为 HTML 使用禁用 JS / 禁用文件访问的只读展示或纯文本清洗渲染），附「在浏览器打开」。
- **分区列表与提取底部弹窗（`PartitionListSheet`）**：
  - 打开后自动通过 HTTP Range 解析远端 `payload.bin` manifest；
  - 顶部搜索框（快速搜 `init_boot` / `boot` / `vendor_boot`）；
  - 列表每行展示分区名、大小、SHA-256 前缀与「提取」按钮；提取中展示线性进度条并支持取消；完成后提示保存路径（`Downloads/OPlusOTAStudio/<otaVersion>/<partition>.img`）与 SHA-256 校验通过标记。
- **双语支持**：完整提供 `values/strings.xml`（英文）与 `values-zh-rCN/strings.xml`（简体中文）。

---

## 5. 验收与测试要求

1. **`:core-ota` 纯 JVM 单测（JUnit 5 + `MockWebServer`）**：
   - `OplusCryptoTest`：AES-256-CTR 加解密往返、RSA-OAEP `protectedKey` 格式校验、IMEI SHA-256 与随机 64-hex `deviceId`；
   - `OplusOtaClientTest`：12 区服配置矩阵、短版本号自动补全、`model` 自动补全、`MockWebServer` 模拟 200 加密响应 / 304 / 2004 空组件 / 错码 / 损坏密文；
   - `DownloadUrlResolverTest`：普通直链透传、`/downloadCheck` 带 `userid: oplus-ota|` 抓 302 `Location`、`Expires` 与 `x-oss-expires`（秒/毫秒）解析、无 `Location` 或非 302 报错；
   - `RemoteZipAndMetadataTest`：本地生成标准 ZIP 与模拟 ZIP64 偏移 fixture，经 `MockWebServer`（严格按 `Range` 头返回 206 + `Content-Range`）验证 EOCD/CD/Local Header 定位与 Stored/Deflate `metadata` 读取；
   - `PayloadManifestAndExtractorTest`：在单测中合成合法 `CrAU` v2 `payload.bin`（含 `REPLACE`、`REPLACE_BZ`、`REPLACE_XZ`、`ZERO` 操作与真实 SHA-256）打包进 ZIP，经 `MockWebServer` Range 端到端验证 manifest 解析、单分区提取字节完全一致、SHA-256 通过与篡改哈希失败、以及增量操作明确报错。
2. **`:app` 单元测试与 Android 构建门禁**：
   - `HomeViewModelTest` & `QueryHistoryStoreTest`（表单推导、历史去重/截断、查询状态切换与错误处理）；
   - `./gradlew :core-ota:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` 全部 0 错误通过。
