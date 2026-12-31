# AGENTS.md — 刷题搭子 (ShuatiBuddy / padOCR) 项目导航地图

## 1. 项目简介与技术栈
**刷题搭子**（`com.shuatidazi.app`，项目名 `ShuatiBuddy`）是一款面向 Android 平板/手机备考场景的轻量级刷题效率工具，集成区域截屏、长截图拼接、多模型 OCR 识别与流式 AI 讲解、图片遮挡标注、屏幕贴图、悬浮常用语/掐表、剪贴板公式净化，以及生词本、倒数日、艾宾浩斯复习日历和护脊久坐提醒。
全项目采用 **纯原生 Android SDK（无 AndroidX / Kotlin / 第三方运行库）+ Java 17 + 代码式 UI（`UiKit`）**，使用 **Gradle 8.7 / AGP 8.5.2**（`compileSdk 34` / `minSdk 24`）构建，以 JUnit 4 + `org.json` 运行本地 JVM 单元测试，并通过 GitHub Actions 自动构建及校验签名 APK。

## 2. 目录与核心模块地图

### 工程与资源目录
| 路径 | 职责 |
|---|---|
| `build.gradle` / `settings.gradle` / `lint.xml` / `proguard-rules.pro` | Gradle 构建（含 Google Maven Central 镜像）、签名（`signing/shuatibuddy.jks` + `REQUIRE_RELEASE_SIGNING`）、Android Lint 门禁、R8 混淆与单元测试配置 |
| `.github/workflows/main.yml` | CI 流水线（push / PR / dispatch）：并发取消 → 单测 + `lintDebug` → Debug/Release APK 构建 → `apksigner` 签名校验 → 失败报告上传 → `main` 分支 push/dispatch 自动更新 `latest` Release（含 Release/Debug APK）及 `v*` Tag 自动发版 |
| `src/main/AndroidManifest.xml` | 声明全部 Activity、桌面小部件 Receiver、无障碍与快捷磁贴 Service 及权限/包可见性 |
| `src/main/assets/model_catalog.json` | 声明式 AI 渠道与模型目录清单（供 `ModelCatalog` / `ModelStore` 加载及远端热更新） |
| `src/main/res/` | 应用资源（`layout/` 5 套桌面小部件布局，`xml/` 无障碍与小部件配置，`values*/` 主题与文案） |
| `src/test/java/com/shuatidazi/app/` | 纯 Java / 核心逻辑单元测试（含拼接、长图内存与溢写、异步交接、OcrClient 本地回环、增量 think 过滤、Markdown/公式解析、Base64、备份加解密、点词分词、提示词、底栏自适应等 27 个测试类） |

### 入口文件（均位于 `src/main/java/com/shuatidazi/app/`）
- **应用主入口**：`HomeActivity.java`（`MAIN`/`LAUNCHER`，分为「高频执行 · 今日工作台」与「快捷开关 · 模型与偏好设置」两大分区，已收敛重复入口）
- **全局快捷键与无障碍入口**：`ShortcutAccessibilityService.java`（监听外接键盘 `Alt+A` 截屏 / `Ctrl+Shift+V` 纯文本粘贴 / `Alt+C` 净化 / `Alt+Q` 常用语，执行静默截屏与自动滚动手势；`A11yWatchdog.java` 定时与划卡 2.2s 快速自愈；`KeepAliveForegroundService.java` 静音前台常驻守护，保持 `Alt+Tab` 可见同时防误杀）
- **透明调度 & 分享入口**：`MainActivity.java`（承接 `ACTION_SEND` 图片分享、状态栏磁贴 `ScreenshotTileService.java`、截屏直达 OCR 与历史回看）
- **文本处理入口**：`PlainTextProcessActivity.java`（`ACTION_PROCESS_TEXT`「复制纯文本」）与兜底页 `ClipboardCleanActivity.java`

### 核心业务模块（包前缀 `com.shuatidazi.app`）
| 模块 / 子包 | 核心文件 | 职责 |
|---|---|---|
| **截屏 / 长图 / 贴图** | `CropActivity`, `LongScreenshotManager`, `capture/{StitchEngine, LongShotBorderView, LongShotOverlayUi, LongShotLayoutHelper, LongShotMemoryPolicy, LongShotStripStore, LongShotExporter, AsyncResultHolder}`, `PinOverlayManager`, `CaptureActionButton`, `SaveAsActivity` | 区域框选、无损像素内点长图拼接与静态光标擦除、冷条带无损磁盘溢写与自适应 `RGB_565` 渐进合图、悬浮控制条/护盾 UI、仿 PixPin 屏幕贴图、0ms 悬浮窗命名保存 |
| **图片遮挡与导出** | `RedactActivity`, `redact/{RedactCanvasView, RedactExporter, RedactTools, MaskAction, DockToolButton, SaveNameDialog, SaveNameStore}` | 裁剪/自适应遮框/涂鸦/高亮/马赛克/文字/选项印章画布、图顶来源栏合成、相册导出与双层 AI/系统分享 |
| **OCR 路由、模型与提示词层** | `OcrRouter`, `ModelStore`, `OcrSettingsActivity`, `ModelManagerActivity`, `OcrHistoryStore`, `PromptStore`, `PromptManagerActivity`, `model/{OcrClient, StreamingThinkFilter, ModelCatalog, ModelHealthTracker, ModelPricing, OcrTextUtils, PromptTemplates, BitmapBlankDetector, EncodedImage}` | 多渠道配置、原生 HTTP/SSE 调用、增量 O(N) `<think>` 过滤（保留 Markdown/LaTeX）、思考参数自愈重试、熔断降权、空白图检测、文本清洗及提示词管理 |
| **核对浮窗 (`verify/`)** | `verify/{VerifyWindowHost, VerifyOverlayController, VerifyTapWordController, VerifyExplainController, VerifyVocabController, VerifyWindowGestureHelper, VerifyFooterHelper, VerifyModelDrawer, VerifyPopupHelper, VerifyPhraseHelper, WordFlowLayout}` | 识别结果悬浮编辑、合并换行、常用语拼接与复制、英文分词点选、原生 TTS（`TtsHelper`）、流式 AI 讲解（原生 Markdown/公式渲染）、生词快编、常驻 `AI 对话 / 追问` 与底栏三级自适应 |
| **AI 速问 & 快捷跳转** | `AiChatActivity`, `ChatHistoryStore`, `AiTargetStore`, `AiTargetDialogs` | 多模态/纯文本对话台（原生 Markdown/公式渲染、最近 20 条会话、动态场景与快捷指令、OCR 原文直达快捷求解条）、共享模型渠道；预设与自定义 AI App/PWA 快捷分发 |
| **常用语 & 悬浮球** | `PhraseDockManager`, `dock/DockViews`, `PhraseManagerActivity`, `PhraseStore`, `ModuleTimerManager` | 悬浮球常用语插入、行测/技能模块倒计时掐表器、贴图解锁条与快捷操作入口 |
| **剪贴板净化** | `clipboard/ClipboardTextCleaner`, `PlainTextProcessActivity`, `ClipboardCleanActivity` | 清洗 HTML/Math 重复公式与 Obsidian PDF 来源标注的纯文本净化引擎 |
| **备考工具与小部件** | `Vocab{Activity,Store}`, `Countdown{Activity,Store,Widget*Provider}`, `ReviewCalendar{Activity,Store}`, `review/EbbinghausCalendar`, `Review{ReminderReceiver,Widget*Provider}`, `CalendarPicker` | 生词遮挡自测与导出、考试倒数日（2×1/2×2/4×2 小部件）、艾宾浩斯复习日历（4×1/4×2 小部件与每日通知） |
| **健康专注提醒** | `HealthReminder`, `HealthSettingsActivity`, `health/{FocusStatsStore, HealthRestOverlay}` | 久坐护脊定时提醒、划卡瞬时状态落盘、全屏休息遮罩、考场倒计时与 7/30 天专注热力图统计 |
| **基础与持久化** | `core/{AppExecutors, AppPrefs, Base64Utils, BitmapDecodeUtils, CrashReporter, UiUtils}`, `LocalDataStore`, `backup/{BackupCrypto, BackupSection, BuiltinBackupSections}`, `PermissionHelper`, `UiKit`, `ui/{DragReorderHelper, MarkdownMathParser, MarkdownMathRenderer}`, `AboutActivity` | 统一线程池、`SharedPreferences` 收口、纯 Java Base64、防 OOM 解码、崩溃收集、模块化加密备份恢复（11 个分区）、纯原生 Markdown/公式 Spannable 渲染与深浅色/平板 UI 组件 |

## 3. 核心数据流与模块联动关系
1. **截屏与分发流**：`ShortcutAccessibilityService`（`Alt+A`/悬浮球触发）或 `ScreenshotTileService` → `MainActivity` 发起截屏，位图经 `CropActivity` 框选后分支至 OCR（`MainActivity`）、长截图（`LongScreenshotManager` + `capture/StitchEngine` + `LongShotStripStore` 无损溢写与自适应 `RGB_565` 合成 + `LongShotOverlayUi`/`LongShotExporter`）、贴图（`PinOverlayManager`）、遮挡标注（`RedactActivity`）或导出/AI 分享（`RedactExporter` / `SaveAsActivity` / `AiTargetStore`）。
2. **OCR 与流式讲解流**：`MainActivity` 接收图片 → `BitmapDecodeUtils` / `BitmapBlankDetector` 预处理 → `OcrRouter` 结合 `ModelStore`、`PromptStore` 与 `ModelHealthTracker`（熔断冷却）选择路由 → `model/OcrClient` 发起 HTTP/SSE 请求并经 `StreamingThinkFilter` / `OcrTextUtils` 处理 → `verify/VerifyWindowHost` + `VerifyOverlayController`（协同 `VerifyExplainController` 原生富文本、`VerifyTapWordController`、`VerifyVocabController` 与 `VerifyFooterHelper` 三级自适应底栏）展示核对浮窗，联动 `TtsHelper`、`VocabStore`、`AiChatActivity` 与 `AiTargetStore`。
3. **文本净化与悬浮辅助流**：系统划词（`PlainTextProcessActivity`）或快捷键/悬浮球（`ShortcutAccessibilityService` / `PhraseDockManager` / `ClipboardCleanActivity`）经 `clipboard/ClipboardTextCleaner` 净化剪贴板；`PhraseDockManager` 同步承载常用语输入与 `ModuleTimerManager` 模块掐表；`KeepAliveForegroundService` 与 `A11yWatchdog` 协同在保持 `Alt+Tab` 可见的前提下守护进程存活与划卡快速恢复。
4. **备考数据与持久化闭环**：各 `*Store`（含 `PromptStore`）写入 `AppPrefs` 并经 `LocalDataStore`（委托 `backup/BackupCrypto` 与 `BuiltinBackupSections`）加密备份至公共文档目录（卸载重装自动恢复），同时驱动 `CountdownWidget*Provider`、`ReviewWidget*Provider` 与 `ReviewReminderReceiver` 刷新。

## 4. 常用命令
> 仓库未内置 `gradlew`，请直接使用系统 `gradle`（CI 环境为 Gradle 8.7 + JDK 17）。

| 用途 | 命令 |
|---|---|
| 运行全部本地单元测试 | `gradle testDebugUnitTest --no-daemon` |
| 运行 Android Lint 门禁检查 | `gradle lintDebug --no-daemon` |
| 运行单个测试类 | `gradle testDebugUnitTest --tests "com.shuatidazi.app.capture.StitchEngineTest" --no-daemon` |
| 构建 Debug APK | `gradle assembleDebug --no-daemon`（产物位于 `build/outputs/apk/debug/`） |
| 构建 Release APK | `gradle assembleRelease --no-daemon`（无 `signing/shuatibuddy.jks` 时产出 unsigned 包；设 `REQUIRE_RELEASE_SIGNING=true` 强制校验签名） |
| 安装并启动（连接设备） | `gradle installDebug --no-daemon` / `adb shell am start -n com.shuatidazi.app/.HomeActivity` |
| 清理构建产物 | `gradle clean --no-daemon` |

## 5. 给 AI 的协作与防遍历规范
- 接到新需求前，先查本文件定位目标模块，禁止对整个仓库执行全量遍历。
- 定位细节时优先按关键词或符号名精准搜索，只读取直接相关的少量文件。
- 如果本次改动涉及新增/删除核心文件、调整目录或变更主要职责，必须在任务结束前顺手更新本 `AGENTS.md` 的对应条目。
