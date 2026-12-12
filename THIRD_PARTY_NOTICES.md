# 第三方组件 / Third-party notices

SPDX-License-Identifier: GPL-3.0-only

文档阅读器 (DocReader) 本身以 GPL-3.0-only 发布。它使用以下开源组件，均与 GPL-3.0 兼容：

| 组件 | 版本 | 许可证 | 用途 |
|---|---|---|---|
| [PDFium](https://pdfium.googlesource.com/pdfium/) | 随 pdfiumandroid 附带 | BSD-3-Clause（部分 Apache-2.0） | PDF 渲染、文字、搜索、目录、链接 |
| [io.legere:pdfiumandroid](https://github.com/johngray1965/PdfiumAndroidKt) | 1.0.32 | Apache-2.0 | PDFium 的 Android/Kotlin 封装 |
| [com.tom-roush:pdfbox-android](https://github.com/TomRoush/PdfBox-Android) | 2.0.27.0 | Apache-2.0 | 保存标注、签名图章、表单、加密 |
| [commonmark-java](https://github.com/commonmark/commonmark-java) | 0.21.0 | BSD-2-Clause | Markdown 解析（含表格、删除线、任务列表、自动链接扩展） |
| [Noto Sans SC（思源黑体）](https://github.com/notofonts/noto-cjk) 子集 `NotoSansSC-Subset.ttf` | Noto Sans CJK 2.004 子集（GB2312 常用字 + 符号，约 9000 字形） | SIL OFL 1.1（全文见 `app/src/main/assets/licenses/OFL-NotoSansSC.txt`，应用「关于」页可查看） | PDF 表单中文字段字体，保持可编辑 |
| AndroidX / Jetpack Compose / Material 3 | 见 build.gradle.kts | Apache-2.0 | 界面 |
| AndroidX DocumentFile | 1.0.1 | Apache-2.0 | 通过 SAF 读取 Markdown 所在文件夹里的本地图片 |
| Kotlin 标准库与协程 | 2.0.21 | Apache-2.0 | 语言运行时 |

PdfBox-Android 内含 Liberation 字体（SIL OFL 1.1）及 Adobe CMap 资源（BSD-3-Clause 风格许可），随 APK 一起分发。

Office（docx/xlsx/pptx）解析是本项目自己写的 SAX 解析，未使用 Apache POI 等大型库。

测试依赖：JUnit 4（EPL-1.0，仅测试）、Robolectric（MIT，仅测试）、AndroidX Test（Apache-2.0，仅测试）——不进入 APK。

Apache-2.0 组件的 NOTICE 文本可在各自项目仓库中查看。
