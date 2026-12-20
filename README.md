# 日记 · Daybook

一个**离线优先**的安卓日记 App：简约、优雅、不联网、不打扰。

Material 3 · Jetpack Compose · Room · Glance AppWidget · Quick Settings Tile
版本 `0.18.8`（`versionCode` 68）· 包名 `com.daybook.journal` · Kotlin 2.0.21 · AGP 8.6.1 · `compileSdk 35` / `targetSdk 35` / `minSdk 26`

---

## 1. 它是什么

- **写**：块式图文混排（段落 / 图片），相册多选、拍照、粘贴图片都能进正文；图片自动压缩后存进 App 私有目录。
- **记**：正文自动保存（停止输入 400ms 落库），自动记录 `createdAt` / `updatedAt`，时间线按创建时间倒序。
- **找**：全文搜索，日历视图按天打点，还有「随机回顾」把旧日记翻出来。
- **看**：时间线卡片流，显示心情 Emoji、日期时间、摘要与缩略图；点卡片直接从卡片缩放成全屏编辑页。
- **伸手就够**：桌面组件显示最新一篇，磁贴一点直达新建；时间线长按卡片进入多选，可批量置顶 / 分享 / 删除。
- **说**：语音输入可选「系统语音」（手机自带，零下载、边说边出字）或离线 Whisper（快速 / 均衡 / 精准三档，约 57 / 181 / 547MB 的量化模型），说完自动擦掉语气词和重复词。
- **带走**：一键导出 ZIP（JSON + Markdown + 原图），也支持把备份导回来。
- **自己的事自己知道**：日记只存在本机，无广告、无埋点。联网只发生在下载离线模型时；离线识别全程在本机。系统语音由手机厂商的识别服务处理，是否离线取决于厂商引擎。

## 2. 快速开始

### 在 Android Studio 里

1. `File → Open` 选择本目录
2. 首次 Sync 会下载 Gradle 8.7 与依赖（需要网络）
3. 运行 `app` 配置到手机或模拟器

> 最低 Android 8.0（API 26）。`local.properties` 里的 `sdk.dir` 指向本机 SDK 位置，换机器需要改。

### 命令行

```powershell
.\build.ps1                    # assembleDebug
.\build.ps1 assembleRelease    # 出 release 包
.\build.ps1 testDebugUnitTest  # 跑单元测试
.\build.ps1 lintDebug          # 跑 lint
```

`build.ps1` 会去找 `D:\Desktop\APK\tools` 下的 JDK17 / Android SDK / Gradle 8.7。若你的工具链在别处，改脚本顶部的 `$Tools` 即可，或者直接用 Android Studio。

### 产出的 APK

两个目录，分工不同：

| 目录 | 内容 | 用途 |
|---|---|---|
| `release\` | `daybook-v0.18.8-release.apk`（5.2 MB） | **日常安装用这个** |
| `dist\` | `daybook-v0.18.8-debug.apk`（22.4 MB） | 开发调试用 |

**为什么日常该装 release**：debug 包没有 R8 优化，也没有 AOT 编译，冷启动时「首次执行」
的开销全都要现场解释/JIT，表现就是打开 App 那一下明显掉帧。实测同一份代码、
同样的滑动操作，冷启动时 debug 有 71% 的帧超时（50 分位 77ms），release 是 **0%**（50 分位 6ms）。

顺带一提，release 用 `keystore\release.jks` 签名（口令从 `local.properties` 读）。
**签名证书与口令都不进版本库** —— 克隆下来的人自己生成一张即可，模板见 `local.properties.example`。
debug 包用的是 Android 默认 debug 证书 —— **两者签名不同，不能互相覆盖安装**，
换包要先卸载（会清数据）。

## 3. 项目结构

```
:app 模块 —— app/src/main/java/com/daybook/journal/
├── DaybookApplication.kt       Application：启动组件刷新订阅
├── MainActivity.kt             唯一 Activity：主题注入 + 深链翻译
├── core/
│   ├── designsystem/           设计 token：颜色 / 字阶 / 圆角 / 动效
│   ├── ui/                     通用组件：卡片 / 心情 / Emoji / 语音输入 / 图片查看 / 空态
│   └── util/                   DayKeys、LocalImages、VoiceTextCleaner、CrashLog、Sharing
├── domain/
│   ├── model/                  纯 Kotlin 模型：JournalEntry / EntryBlock / Mood …
│   └── repository/             JournalRepository 接口（二期换云同步实现即可）
├── data/
│   ├── local/                  Room：entity / dao / mapper / Database
│   ├── repository/             RoomJournalRepository、RecentlyDeletedHolder
│   ├── media/                  ImageStore（压缩、EXIF、落盘）、VoiceRecognizer、VoiceModelDownloader、SystemVoiceRecognizer
│   ├── settings/               DataStore：主题 / 动态取色 / 字号 / 语音引擎与档位
│   └── export/                 JournalExporter / JournalImporter：JSON + Markdown + ZIP
├── di/                         Hilt 模块
├── feature/
│   ├── home/                   DaybookApp：导航图 + 底部导航 + FAB
│   ├── timeline/  editor/      时间线与编辑器
│   ├── calendar/  search/      日历与搜索
│   ├── settings/  review/      设置与随机回顾
│   └── changelog/              更新日志（读 assets 里的 CHANGELOG.md）
├── tile/                       Quick Settings 磁贴
└── widget/                     Glance 桌面组件

:core 模块 —— core/src/main/java/com/daybook/journal/   （可独立发布，见 §11）
├── core/designsystem/          设计 token：颜色 / 字阶 / 圆角 / 动效
└── domain/model/               纯 Kotlin 模型：JournalEntry / EntryBlock / Mood …
```

`designsystem` 与 `domain/model` 不依赖 App 内部任何其他层，所以拆成了独立的
`:core` 库模块。**包名保持原样**，因此 `:app` 里的 import 一行都没改 ——
Gradle 模块和 Java 包是两个维度，不必对齐。

## 4. 数据与 schema

四张表，schema **v4**（导出文件在 `app/schemas/`）。迁移历史：

| 版本 | 改了什么 |
|---|---|
| v1 → v2 | 0.2.0 移除标签功能，`tags` 与 `entry_tags` 两张表随迁移删除（破坏性，用户确认过） |
| v2 → v3 | 给时间线排序补 `index_entries_pinned_createdAt` 复合索引 |
| v3 → v4 | 加 `pinnedAt` 字段并换索引，让「最后置顶的排最前」成立 |

| 表 | 作用 | 关键点 |
|---|---|---|
| `entries` | 日记主表 | UUID 主键、UTC 时间戳、`dayKey`（yyyyMMdd）供日历打点、`plainText` 供搜索与摘要 |
| `blocks` | 正文块 | `type` = text/image，`(entryId, orderIndex)` 联合索引 |
| `images` | 图片元数据 | 二进制在私有目录，表里只存文件名与尺寸 |
| `recent_emoji` | 最近使用的 Emoji | 只保留最近 24 个 |

设计取向：**同步友好** —— 全部 UUID 主键、时间统一 UTC epoch millis、预留 `syncState` 与 `deletedAt`，二期接云同步不用改结构。

数据流是单向的：`Compose UI → ViewModel → Repository → Room`，回程走 `StateFlow`。

## 5. 桌面组件与磁贴

### App Widget（Glance）

- **2x2**：心情 + 日期 + 摘要 + 一张缩略图 + 「＋」
- **4x2**：摘要加长 + 缩略图 + 「新建」「回顾」两个按钮
- 点整张卡片 → 打开最新那篇；没有日记时走新建
- **刷新策略**：只在「最新一篇真的变了」时刷（1.5s 去抖），不用 `updatePeriodMillis` 定时轮询

添加方式：长按桌面空白 → 小组件 → 找到「日记」。

### 快捷设置磁贴

- 点击 → 直达「新建日记」页面
- 副标题显示「今天已写」
- 长按 → 系统默认行为，打开 App

添加方式：下拉控制中心 → 编辑 → 把「写日记」拖到常用区。**首次可能需要先点一次 App 图标**让系统注册磁贴服务。

> 平台限制（不是没申请权限）：磁贴只能是一个按钮，做不了复杂输入。所以它的职责就是「一键跳到编辑器」，输入仍由 Activity 完成。

## 6. 权限

只有两条，都是语音输入要的：

| 权限 | 用途 |
|---|---|
| `RECORD_AUDIO` | 录音。系统没有比这更细的「只允许录音」授权 |
| `INTERNET` | **只用于下载离线语音模型**（快速约 57MB / 均衡约 181MB / 精准约 547MB，可选；默认的系统语音不需要下载）。离线识别全程在本机跑，断网可用 |

其余功能一律不申请权限：

| 需求 | 做法 | 避免申请的权限 |
|---|---|---|
| 相册多选 | Photo Picker | `READ_MEDIA_IMAGES` |
| 拍照 | `FileProvider` + 系统相机 Intent | `CAMERA` |
| 粘贴图片 | Clipboard 读取 ClipData | — |
| 导出 ZIP | SAF `CreateDocument` | `WRITE_EXTERNAL_STORAGE` |

日记内容不会被上传：整个 App 除了拉离线模型文件和系统语音识别服务本身，没有任何网络请求。离线识别全程在本机、不联网；系统语音由手机厂商的识别服务处理请求，是否离线取决于厂商。

## 7. 测试

```powershell
.\build.ps1 testDebugUnitTest
```

- `DayKeysTest` —— 日期键换算：跨时区、跨月、闰年、月初月末边界
- `EntityMappersTest` —— 实体 ↔ 领域模型，含脏数据降级（已废弃的 `divider` 块被丢弃）与摘要截断
- `ExportWriterTest` —— 导出格式：Markdown front-matter、图片引用、同名文件编号、JSON 块结构、空日记
- `SearchViewModelTest` —— 锁住「输入即时可见」：输入框的值必须与键入同步，不得经过任何节流
- `RoomJournalRepositoryTest` —— 真起一个内存 Room 跑真 SQL：外键级联、块顺序、孤儿图片判定、搜索、随机回顾

> Robolectric 首次运行会下载 `android-all` jar（约 100 MB）。

## 8. Compose 预览

时间线、编辑器块、卡片都带 `@Preview`，并同时提供浅色与深色两套参数，用 `core/ui/PreviewData.kt` 里的固定假数据，不依赖数据库 —— 在 Android Studio 里即开即看。

## 9. 已知限制（二期）

- **云同步**没做（只预留了字段）
- **应用锁 / 数据库加密**没做（Repository 边界已留好接入点）
- 正文只支持「段落 / 图片」两种块（`type` 字段留了扩展位）
- **时间线没有分页**：`observeTimelineCards()` 一次拉全量日记与全部缩略图，日记攒到几千篇后首帧会明显变慢（见 `OPTIMIZATION.md`）
- **搜索是 `LIKE '%q%'` 全表扫描**，且刻意不做节流，日记多了之后每次按键都会扫一遍全表（见 `OPTIMIZATION.md`）
- 语音模型下载会核对**精确字节数**，但还没有做 SHA-256 哈希校验

## 10. 文档

- `docs/01-信息架构.md` —— 页面地图、入口矩阵、导航图、schema 逐列说明、导出格式
- `docs/02-UI-方案.md` —— 设计原则、颜色/字阶/圆角/间距/动效 token、关键界面线框
- `docs/03-组件与磁贴.md` —— 两种尺寸的布局、刷新策略、深链
- `docs/04-验收清单.md` —— 对照验收标准的逐条核对
- `CHANGELOG.md` —— 版本历史（App 内「设置 → 更新日志」读的就是它，构建时同步进 assets）
- `OPTIMIZATION.md` —— 代码审查得出的优化清单与完成记录
- `site/index.html` —— 单文件宣传站（零外部依赖，可直接打开）

## 11. 发布到 GitHub Packages

`:core`（设计系统 + 领域模型）发布为 Maven 包，坐标：

```kotlin
implementation("com.daybook.journal:core:0.18.8")
```

### 自动发布（推荐）

打 tag 就触发 `.github/workflows/publish-core.yml`，用仓库自带的 `GITHUB_TOKEN` 发布，
不需要任何个人 token：

```powershell
git tag v0.18.0
git push origin v0.18.0
```

版本号从 tag 推导（`v` 前缀去掉），所以不用手改 `core/build.gradle.kts`。

### 本地手动发布

需要一个带 `write:packages` 权限的 token，放在环境变量里（**别写进仓库**）：

```powershell
$env:GITHUB_ACTOR = "你的用户名"
$env:GITHUB_TOKEN = "ghp_按需临时生成"
$env:RELEASE_VERSION = "0.17.0"   # 可省略，默认取 core/build.gradle.kts
.\build.ps1 :core:publishReleasePublicationToGitHubPackagesRepository
```

### 别人怎么用

GitHub Packages 的 Maven 仓库**要求认证才能读**，即使仓库是公开的。
所以下游项目得在 `~/.gradle/gradle.properties` 里配一个带 `read:packages` 的 token：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri("https://maven.pkg.github.com/WJH-23108/Daybook")
            credentials {
                username = providers.gradleProperty("gpr.user").orNull
                password = providers.gradleProperty("gpr.token").orNull
            }
        }
    }
}
```

> 这是 GitHub Packages 的已知限制：它的 Maven 仓库不像 Maven Central 那样匿名可读。
> 如果想让别人零配置依赖，需要再发一份到 Maven Central 或 JitPack。
