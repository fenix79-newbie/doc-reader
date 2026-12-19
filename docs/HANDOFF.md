# 存档说明

本文件是交接报告的存档记录，所在 PR 保持 OPEN，**不合并**。README、LICENSE 等文档更新另开 PR（分支 z23/readme-update）。

# 文档阅读器（Doc Reader）交接报告

快照时间：2026-12-12 23:10（MYT）。依据：`main` 分支代码、git log、GitHub Releases、PR #1/#2、README、CI workflow，以及已发布 APK 的实际校验结果。查不到的写「未确认」。

## 1. 用途与当前功能

一个干净、无广告、无追踪的 Android 文档阅读器，给指挥官自己的 ROG Phone 6D 用。包名 `my.fenix.docreader`，应用名「文档阅读器」，许可证 GPL-3.0-only。

| 格式 | 功能 |
|---|---|
| PDF | 滚动、双指/双击缩放（双指时只缩放已有画面，松手后重绘）、跳页、目录、全文搜索、链接、夜间/护眼、记住阅读位置。**加密 PDF 每次打开都询问密码，密码绝不保存**（只在内存中保留到本次关闭） |
| PDF 标注 | 高亮、下划线、删除线、手写画笔、便签；可视签名、文本框、日期章；填写 AcroForm 表单；另存为 `<原名>-signed.pdf` 或确认后覆盖原文件。保存后就地重新载入 |
| PDF 表单中文 | 填中文时嵌入内置思源黑体子集（`assets/fonts/NotoSansSC-Subset.ttf`，GB2312+符号，SIL OFL 1.1），字段保持可编辑；GB2312 以外的字或字体出错时退回「固化」为图片 |
| PDF 工具 | 合并、拆分（按范围/每 N 页）、页面管理（缩略图拖动排序、旋转、删除、提取所选页），**默认另存为新文件**；照片转 PDF（相册或系统相机，裁剪/旋转/亮度对比度/文档增强，A4 或按图片大小）；签名库（保存、命名、删除）；添加打开密码（AES-256）、输入正确密码后另存无密码副本 |
| txt 小说模式 | 自动识别章节生成目录；字体、字号、行距、页边距；日间/羊皮纸/护眼绿/纸张/夜间主题；翻页或滚动；记住进度；系统 TTS 离线朗读。朗读可从当前页第一个可见句子开始，或长按段落选「从这里开始朗读」；朗读时高亮当前句并自动翻页 |
| EPUB | 无 DRM 的 EPUB 2/3：目录（nav/NCX）、正文、图片、基本 CSS，与小说模式共用排版、主题、进度和朗读；DRM 文件弹出高对比对话框「此 EPUB 受 DRM 保护，无法打开」 |
| txt | 自动识别 UTF-8 / GBK(GB18030) / Big5 / UTF-16；查找；字号；编辑并保存（保留原编码或改为 UTF-8），另存为，未保存提醒 |
| md | 渲染标题、列表、任务列表、引用、代码块、表格、链接、本地图片（需授权所在文件夹）；编辑/预览切换 |
| docx / xlsx / pptx | 只读查看 |
| 导出 PDF | txt、md、docx → PDF，中文正常显示 |
| .doc / .xls / .ppt | **不支持**，提示另存为新格式 |

打开方式：应用内「打开文件」、其他应用的「打开方式 / 分享」。最近文件列表保留访问权限。

## 2. 当前版本

| 项目 | 值 |
|---|---|
| 最新 Release | `v0.2.2-beta`（GitHub 上标记为 Latest，2026-12-12 18:58 MYT；tag 仍带 `-beta`） |
| tag 指向 | `e71de09`（PR #2 分支最后一个提交） |
| versionName / versionCode | `0.2.2` / `5`（`app/build.gradle.kts`，APK badging 已核对） |
| `main` 最新提交 | `732096f95ee7121641a67e846b96db2208ec4151`（Merge PR #2，2026-12-12 21:58 MYT）；合并后 main 的 CI run 48982669262 通过 |
| APK | `DocReader-v0.2.2-release.apk`，13,062,341 bytes，SHA-256 `f33c583826d00ce89c97262ad81cd519e8afc7026d17327e660a507ad80c8c9a` |
| 签名证书 SHA-256 | `9B:0F:AE:7A:12:62:94:8F:15:F1:25:17:56:BE:B9:2E:3D:CF:BB:C1:F2:63:FB:31:93:CB:3C:78:75:8B:C1:57`（与 CallGuard、MsgScheduler 同一把；本次用 `apksigner` 实测） |
| 仓库可见性 | private（由指挥官自己切换） |

`e71de09` 与 `732096f` 内容一致（`git diff --stat` 为空）。

## 3. 技术栈

- Kotlin 2.0.21 + Jetpack Compose（BOM 2024.12.01，Material 3），AGP 8.7.3，Gradle 8.11.1，JDK 17
- compileSdk 35，targetSdk 35，minSdk 29
- ABI：只打包 `arm64-v8a`（`ndk.abiFilters`）
- release 开启 R8（`isMinifyEnabled`、`isShrinkResources`），`largeHeap=true`
- 主要库：
  - `io.legere:pdfiumandroid:1.0.32`：PDFium 渲染、文字、搜索、目录（更新版本需要 Kotlin 2.2+）
  - `com.tom-roush:pdfbox-android:2.0.27.0`：写标注、签名、表单、加密、页面操作（排除 BouncyCastle）
  - `org.commonmark:commonmark:0.21.0` 及 GFM 扩展：Markdown
  - Robolectric 4.14.1（测试）
  - Office 格式是自己写的 SAX 解析器（`office/`）

模块：单模块 `:app`，namespace `my.fenix.docreader`。

| 目录/文件 | 作用 |
|---|---|
| `DocReaderApp.kt`、`MainActivity.kt` | Application（`PDFBoxResourceLoader.init`）、入口与 VIEW/SEND intent |
| `data/` | `AppGraph`、`FileStore`、`Stores`（含 `ReaderSettings`：阅读器设置作为整体保存，换主题只改颜色） |
| `domain/` | 编码识别、文件类型、搜索索引、更新策略 |
| `pdf/` | `PdfSession`、`PdfWriter`、`RenderPlan`（缩放与缓存）、`PageOps`（页面管理、`PdfCrypto` AES-256、`ImagesToPdf`）等 |
| `book/` | `Book`、`Chapters`（章节识别、`TxtBook`、分句、`ReadStart`）、`Html`/`Css`、`Epub`（含 DRM 检测） |
| `ui/reader/` | `ReaderScreen`、`Paginator`（`PageCache` 按章缓存与预取） |
| `tts/ReadAloud.kt` | `ReadAloudService` 前台服务（mediaPlayback） |
| `photo/` | `PhotoStore`（一次性导入与缓存）、`PhotoMath`、`PhotoBitmaps` |
| `export/`、`ui/export/` | txt/md/docx 导出 PDF（Android `PdfDocument`） |
| `ui/tools/` | 页面管理、合并、照片转 PDF、签名库 |
| `ui/pdf/`、`ui/text/`、`ui/office/`、`ui/markdown/` | 各格式查看/编辑界面 |
| `markdown/MdImages.kt` | md 本地图片按文档所在目录解析 |
| `update/Updates.kt` | 应用内更新检查与校验 |
| `office/` | docx/xlsx/pptx 只读解析 |
| `assets/fonts/`、`assets/licenses/` | 思源黑体子集与 OFL 全文 |

## 4. 构建与发布

本地（box）：工作副本 `/workspace/z23/docreader/repo`，JDK 17 在 `/workspace/z23/jdk17`，SDK 在 `/workspace/z23/android-sdk`（`local.properties`）。注意：该工作副本目前停在 `z23/doc-reader-v0.2.0` 的 `e71de09`，用之前先 `git fetch` 并切到 `main`。

```bash
export JAVA_HOME=/workspace/z23/jdk17
./gradlew testDebugUnitTest assembleDebug
```

CI：`.github/workflows/build-apk.yml`，在 push 到 `main`、pull_request、workflow_dispatch 时运行。
- 跑 `testDebugUnitTest assembleDebug`，校验 debug APK 的包名和版本，上传 `DocReader-debug`。
- 有 `ANDROID_KEYSTORE_BASE64` 时（`main` push 和手动触发）解码出临时 PKCS12，`assembleRelease`，用 `apksigner` 核对证书 SHA-256 必须是上面的 9B:0F:…，校验版本，上传 `DocReader-v<versionName>-release`，最后删除临时 keystore。fork/无密钥的 PR 只出 debug 包。
- 签名相关 Secrets（只列名称）：`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。Gradle 本地读环境变量 `ANDROID_KEYSTORE_PATH` 及同名的三个密码变量。
- 偶发问题：Maven 429 限流下载依赖失败时，重跑失败任务即可（v0.2.2 的 CI 出现过一次）。

发布方式：CI 不会自动建 Release。由开发者下载 CI 产物，核对签名与版本后手动 `gh release create`。以往做法：在指挥官实测前发 prerelease；指挥官测试满意后合并 PR，再把该 Release 设为 latest。合并 PR 只在指挥官测试满意后进行。

## 5. 手机安装与更新

- 目标手机：ASUS ROG Phone 6D（arm64）。
- 从 Release 下载 APK 到电脑的 Downloads 文件夹后：
  - cmd：`adb install -r "%USERPROFILE%\Downloads\DocReader-v0.2.2-release.apk"`
  - PowerShell：`adb install -r "$env:USERPROFILE\Downloads\DocReader-v0.2.2-release.apk"`
- 也可以在手机上直接打开 APK 安装（文档阅读器不用无障碍服务）。
- 应用内「关于 → 检查更新」：仓库是 private，匿名请求返回 404，会提示「仓库是私有的」，所以目前要手动下载安装。仓库改为公开后即可使用。
- 覆盖安装要求签名相同；证书见第 2 节。

## 6. 权限、隐私与网络

- 权限：`INTERNET`（只用于检查更新）、`REQUEST_INSTALL_PACKAGES`（应用内更新安装）、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`、`POST_NOTIFICATIONS`（朗读）。
- 没有 `CAMERA` 权限：拍照交给系统相机，通过 FileProvider 把缓存文件交给相机写入。
- 文件通过 SAF 访问；md 图片需用户授权所在文件夹，不加载网络图片。
- `allowBackup=false`；禁止明文流量（`network_security_config`）。
- 网络：唯一联网功能是检查更新，只访问 `api.github.com` 上本仓库的 Releases；下载后校验地址、大小、SHA-256、包名、versionCode、签名证书。没有统计、广告或崩溃上报。
- PDF 密码每次询问，不写入磁盘、设置或日志。

## 7. 测试

- 126 个单元测试（JUnit + Robolectric），其中 1 个跳过（`ExportTest` 中 `PdfExporter` 在 Robolectric 下无法运行，用 `Assume` 跳过）。
- 运行：`./gradlew testDebugUnitTest`，或看 CI。
- 测试资源：`app/src/test/resources/`（`epub/sample.epub`、`epub/drm.epub`、`novel-gbk.txt`、`md/`、`pdf/form-reportlab.pdf`）。
- 手工测试文件（box）：`/workspace/z23/docreader/DocReader-testfiles.zip`（01–10；02 是加密 PDF，密码 `1234`）、`/workspace/z23/docreader/DocReader-testfiles-v020.zip`（另加 11 GBK 小说、12 示例 EPUB、12b 模拟 DRM EPUB、13 照片、14 中文表单）。

## 8. 已知限制、已定决策与待办

已知限制（README）：
- Office 是简化排版；不显示 EMF/WMF/SVG；Office 内不能搜索。
- 签名、文本框、日期以图片写入，保存后不能再编辑。
- 表单中文：之后在其他应用里输入新的中文字时，那个应用可能缺字形。
- 朗读依赖系统 TTS 引擎与中文离线语音。
- EPUB 只支持简单排版；DRM EPUB 打不开。
- 导出 PDF 是重新排版，不保留原版式。
- 扫描版 PDF 没有文字层，不能搜索。
- 只支持 arm64-v8a。
- v0.2.2 的「换主题重置字号」在代码中没有确认到根因，改为整体保存设置；指挥官已在真机上确认没问题（2026-12-12 回复「没问题了」）。

已定决策 / 被否决的选项：
- 支持 PDF（含加密）、txt、md、docx/xlsx/pptx、无 DRM EPUB；旧 .doc/.xls/.ppt 不做。
- 编辑范围：txt、md、PDF。PDF 签名只是可视签名，不是加密/数字证书签名。
- Office 编辑暂不做（2026-12-10 指挥官说「先这样吧」）：能做但会丢失格式。
- 默认另存为新文件。
- 中文表单用内置字体子集，APK 因此增加约 2 MB。

待办 / 可选：
- 仓库为 private 时应用内更新不可用；是否公开由指挥官决定。
- README 更新（2026-12-13，放在单独的 PR（分支 z23/readme-update）中，不在本存档 PR 内）：安装示例改为 `DocReader-v0.2.2-release.apk`，补上 PowerShell 写法和当前版本；功能表补上「PDF 表单中文」和朗读起点。
- 其他新功能：未确认（指挥官说过会再想）。

## 9. 版本历史

| 版本 | 日期（MYT） | 说明 |
|---|---|---|
| v0.1.0-beta | 2026-12-10 | 首版：PDF 阅读/标注/可视签名/表单/加密，txt/md 编辑，docx/xlsx/pptx 只读 |
| v0.1.1-beta | 2026-12-10 | 缩放流畅、保存后立即刷新、md 本地图片；PR #1 于 2026-12-11 合并（`08babb4`） |
| v0.2.0-beta | 2026-12-12 04:08 | 8 项新功能：小说模式+朗读、EPUB、PDF 页面管理、照片转 PDF、签名库、PDF 密码、导出 PDF、表单中文 |
| v0.2.1-beta | 2026-12-12 18:24 | 阅读器栏跟随主题、txt 翻页提速、DRM 对话框、照片导入提速 |
| v0.2.2-beta | 2026-12-12 18:58 | 修复换主题重置字号、朗读起点可选；PR #2 合并为 `732096f`，设为 Latest |

## 10. 公开前检查（2026-12-13）

指挥官希望按 CallGuard 的方式把本仓库改为公开；可见性由指挥官自己切换，没有改动。

- **密钥扫描**：用 gitleaks 8.21.2 扫描全部 git 历史（18 个提交，含 `main`、`z23/doc-reader-v0.1.0`、`z23/doc-reader-v0.2.0`、`z23/handoff-report` 和 PR ref），并把每个历史版本的文件展开后再扫一次；另用关键词（password、keystore、secret、token、私钥、GitHub token 前缀等）人工核对。结果：**没有发现密钥、keystore、token 或密码**。签名 Secrets 只以名称出现。
- **个人信息**：提交作者邮箱都是 GitHub noreply 地址；测试资源是自制样例（虚构小说、示例 md、示例 EPUB、ReportLab 生成的表单 PDF），没有真实个人数据。本文件提到 box 上的本地路径（`/workspace/...`），不是敏感信息。
- **Release 附件**：5 个 APK 解包后扫描，只有常规内容（dex、res、PDFium 库、PdfBox 资源、v0.2 起的字体与 OFL 文件），没有 keystore 或密钥文件；5 个 APK 的签名证书都是 9B:0F:AE:…:8B:C1:57，SHA-256 与 Release 页列出的 digest 一致。CI artifacts 只有 debug/release APK。
- **LICENSE**：存在，GPL-3.0-only。但它是从 CallGuard 复制来的，前言仍写「The CallGuard program」和「number lists bundled in rules/」；已在单独的 PR（分支 z23/readme-update）中改为 DocReader 的表述，GPL 正文未动。
- **THIRD_PARTY_NOTICES.md**：存在，已覆盖 PDFium、pdfiumandroid、PdfBox-Android（含 Liberation 字体 OFL、Adobe CMap）、commonmark、Noto Sans SC 子集（OFL 1.1，全文在 `assets/licenses/`）、AndroidX/Compose、Kotlin。已在单独的 PR（分支 z23/readme-update）中补上 SPDX 标识和 AndroidX DocumentFile。
- **SECURITY.md**：CallGuard 公开前加了这个文件，本仓库原来没有；已在单独的 PR（分支 z23/readme-update）中按 CallGuard 的内容添加（仓库名已替换）。
- **应用内更新**：代码匿名请求 `GET https://api.github.com/repos/fenix79-newbie/doc-reader/releases?per_page=15`，不带 token。目前仓库私有，匿名请求返回 404（实测）。公开的 CallGuard 同一接口匿名请求返回 200，说明公开后可以匿名读取。下载只允许本仓库 Release 资源、GitHub 的 https 域名，并校验大小、SHA-256 摘要、包名、versionCode 更高、签名证书一致。注意：默认只提示非预发布的 Release；`v0.2.2-beta` 当前不是预发布（Latest），所以能被看到。以后如果新版本发成 prerelease，没打开「接收测试版」的用户不会收到提示。
- **仓库描述**：目前是「干净无广告的 Android 文档阅读器：PDF（标注/可视签名/表单/加密）、txt、md、docx/xlsx/pptx」，没有提到 EPUB；可改为加上 EPUB（可选）。topics 目前为空，可加 `android`、`pdf-reader`、`epub`、`kotlin`、`jetpack-compose`（可选）。
- **结论**：没有发现阻止公开的问题。建议先合并分支 z23/readme-update 的 PR（LICENSE 前言修正、SECURITY.md），再由指挥官切换为公开。本交接 PR 只作存档，不合并。
