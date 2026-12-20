# Daybook 优化清单

审查范围：`app/` 全部 78 个 Kotlin 文件、构建配置、Manifest、资源、README / CHANGELOG / docs。
结论：**整体工程质量明显高于一般个人项目**（有迁移测试、schema 导出、性能实测数据、注释解释「为什么」）。
下面只列真正值得动的地方，按性价比排序。

> **2026-12-20 已完成一轮**（见文末「已完成」）。本文件保留原始清单作为记录，
> 未做的项仍按原编号保留。

---

## P0 · 必须立刻处理

### 1. 没有 `.gitignore` —— 签名密钥和口令有泄露风险 ✅ 已修

仓库根目录**不存在 `.gitignore`**，同时存在：

- `keystore/release.jks` —— release 签名私钥本体
- `local.properties` —— 内含 `keystore.password` / `keystore.alias`

一旦 `git init && git add .` 推上去，私钥就进了版本历史，删文件也抹不掉（要 rewrite history）。
项目里也没有 `.git`（`git status` 无输出），说明还没初始化——**现在补 `.gitignore` 是零成本的最后窗口**。

```gitignore
# 签名密钥与口令
keystore/
local.properties
*.jks
*.keystore

# Gradle / 构建产物
.gradle/
build/
app/build/
release/
dist/
.kotlin/

# IDE
.idea/
*.iml
.DS_Store
```

> 顺带：签名口令直接从 `local.properties` 读，若哪天要接 CI，应换成环境变量或 Gradle credentials。

### 2. 文档与代码已经漂移（README 停留在 0.5.4，代码是 0.17.0） ✅ 已修

README 里的关键信息全是旧的，会误导每一个读它的人：

| 位置 | 写的 | 实际 |
|---|---|---|
| README 抬头 | 版本 `0.5.4`（versionCode 12） | `0.17.0`（versionCode 59） |
| README §2 | release APK 约 2.5 MB | 已装 Whisper AAR，体积大变 |
| README §1 | 「唯一的联网动作是下载语音模型」 | 仍成立，但模型从 228MB SenseVoice 变成 465MB Whisper |
| README §9 已知限制 | 「**导入**没做（只有导出）」 | `JournalImporter` / `ImportWriter` 已实现并接入 `SettingsViewModel` |
| README §9 | 「正文只支持段落/图片」 | 仍成立 |
| Manifest 注释 | 「SenseVoice 的模型 228MB」 | 引擎已换 Whisper，注释没跟着改 |
| README §3 项目结构 | 没有 `feature/changelog`、`data/media/VoiceRecognizer` 等 | 均已存在 |

README §9「已知限制」现在是最危险的一节——它让人以为缺功能，实际已经有了。

### 3. 依赖与 targetSdk 全面落后（已隔两个大版本周期） ⚠️ 部分已修

当前是 2026-12，配置还停在 2024 年下半年：

| 项 | 现在 | 说明 |
|---|---|---|
| `targetSdk` | ~~34~~ → **35** ✅ | 35 已是上架硬门槛（Android 15 行为变更：强制 edge-to-edge、后台活动限制） |
| `compileSdk` | 35 | 与 targetSdk 一致了 |
| AGP | 8.6.1 | 已落后多个小版本，**未动** |
| Kotlin | 2.0.21 | K2 早已稳定，可上 2.1+，**未动** |
| Compose BOM | 2024.09.02 | 落后约 2 年，**未动** |
| Room | 2.6.1 | 2.7 支持 KSP2、迁移更快，**未动** |
| Glance | 1.1.0 | 1.1 之后的版本修了若干 widget 刷新问题，**未动** |

`targetSdk` 这一条是**上架阻断项**，其余是维护性风险。升级依赖会连带改一批 API，
收益不如性能项明确，建议单独一个 PR 做。

---

## P1 · 明显能改进

### 4. 时间线全量加载，没有分页

`observeTimelineCards()` 每次把**全部**日记和**全部**图片缩略图拉进内存：

```kotlin
entryDao.observeTimeline()          // 无 LIMIT
blockDao.observeThumbsByEntry()     // 全表 blocks JOIN images
```

README §9 承认「一次最多取 500 篇」，但代码里**根本没有任何 LIMIT**（DAO 里只有 `latest()` / `random()` 带 LIMIT）。
日记攒到几千篇时，首页首帧要等全量查询 + 全量 `groupBy` + 全量对象映射，且每次编辑自动保存都会让整条 Flow 重算。
`distinctUntilChanged()` 只挡掉了重复发射，没挡住计算本身。

**建议**：上 Paging 3（`paging-runtime-compose`），或最小改法给时间线加 `LIMIT :limit` + 滚动加载。
另外 `observeThumbsByEntry()` 可以改成只查当前可见 entryId 集合（`WHERE entryId IN (:ids)`）。

### 5. 批量操作是 N 次单条 SQL ✅ 已修

```kotlin
// TimelineViewModel:151  置顶
ids.forEach { repository.setPinned(it, pinned) }
// TimelineViewModel:284  批量删除
deletable.forEach { repository.deleteEntry(it.id) }
// RoomJournalRepository:196  清理过期软删除
entryDao.softDeletedBefore(olderThan).forEach { entryDao.purge(it) }
```

选 50 篇 = 50 次独立事务，每次都要走一遍 Room 的事务提交和 Flow 失效通知。
**建议**：DAO 加 `UPDATE entries SET pinned = :pinned, pinnedAt = :pinnedAt, updatedAt = :updatedAt WHERE id IN (:ids)`，
三处都换成单条批量语句。注意批量删除要保留「置顶保护」的过滤语义（先在内存里筛出可删 id，再一条 SQL）。

### 6. 搜索是 `LIKE '%q%'` 全表扫描

```kotlin
WHERE deletedAt IS NULL AND plainText LIKE '%' || :query || '%'
```

前缀通配符让索引完全失效，日记正文攒多了之后每次键入都会全表扫。
`SearchViewModel` 又刻意不做节流（「输入即时可见」是测试锁死的行为），所以这是**每次按键一次全表扫描**。

**建议**：建 FTS5 虚拟表（Room 支持 `@Fts4`/`@Fts5`），用 `MATCH` 替代 `LIKE`。
配套要处理：中文分词（FTS5 默认 unicode61 对中文按字切分，可用 `tokenizer = "trigram"` 改善）、查询串里的特殊字符转义（`"` `*` `NEAR` 等，否则会抛 SQLite 语法错）。

### 7. 模型下载没有完整性校验

`VoiceModelDownloader.fetch()` 唯一的校验是 `modelFile().length() >= tier.minBytes`（粗略长度），
465MB 的模型从 `hf-mirror.com` 下载，**没有 SHA-256 校验**。中间人篡改或镜像站文件损坏都发现不了，
而这个模型文件随后会被原生代码直接加载解析。

**建议**：下载完成后比对 `tier.sha256`（在 `VoiceModelTier` 里加常量），不匹配则删除并报错；
顺带把下载 URL 从写死的镜像站改成可配置，并考虑 `network_security_config` 收紧。

### 8. 没有 baseline profile

README 提到 release 冷启动已从 71% 帧超时降到 0%，但项目里**没有任何 baseline profile**（`find` 无结果）。
R8 只是静态优化，AOT 编译还需要 baseline profile 引导 —— 对 Compose 应用，缺它意味着首次启动仍要走解释执行。

**建议**：加 `androidx.benchmark` + `baselineprofile` 插件，`profileInstaller` 依赖，
用 Macrobenchmark 跑一次冷启动生成 `app/src/main/baseline-prof.txt`。这大概是投入产出比最高的一条性能优化。

### 9. 缺少 `dataExtractionRules` 与备份策略说明 ✅ 已修

`android:allowBackup="false"` 是对的（日记不该被 adb backup 拖走），但 Android 12+ 建议同时提供
`android:dataExtractionRules` 明确禁用 device-to-device transfer，否则换机时行为依赖厂商实现。
`res/xml/` 下目前只有 `file_paths.xml` 和 `daybook_widget_info.xml`。

### 10. 硬编码中文 86 处，国际化不完整

已有 `values/strings.xml` 与 `values-en/strings.xml`（各 170 行，结构对齐），
但源码里仍有 86 处中文字面量，集中在 `TimelineScreen` / `SettingsScreen` / `EditorScreen` /
`CalendarScreen` / `VoiceRecognizer` / `ExportWriter` / `ImportWriter`。

其中一部分是合理的（`DayKeys` 的日期格式、`VoiceTextCleaner` 的语气词表、`CrashLog` 的诊断文案），
但**面向用户的错误提示和导出文件里的字段说明**应该进 strings.xml——否则英文用户看到的是中文。

---

## P2 · 有余力再做

### 11. 没有 CI

无 `.github/`。测试写得不错（`DayKeysTest` / `EntityMappersTest` / `ExportWriterTest` /
`SearchViewModelTest` / `RoomJournalRepositoryTest` / `ChangelogParserTest` / `DragReorderTest` / `VoiceTextCleanerTest`），
但没有东西保证它们一直绿。建议加一个最小 workflow：`lintDebug` + `testDebugUnitTest`，
顺带在 PR 里校验「CHANGELOG 是否与 versionName 同步」。

### 12. `ORDER BY RANDOM()` 全表排序 ✅ 已修

`EntryDao.random()` 用 `ORDER BY RANDOM() LIMIT 1`，SQLite 需要给全表生成随机数再排序。
数据量小无所谓，攒到几万行会明显变慢。可改成 `WHERE id = (SELECT id FROM entries WHERE deletedAt IS NULL OFFSET (abs(random()) % (SELECT COUNT(*) ...)) LIMIT 1)` 之类的近似写法。

### 13. `observeStats()` 每次全表聚合 ✅ 已修

三个 `COUNT`/`SUM` 在一次查询里是对的（已经比跑三趟好），但它作为 Flow 会在**任何** entries 写入时重算。
写日记时自动保存 400ms 一次，等于持续跑全表聚合。可考虑 `distinctUntilChanged()` 或只在设置页可见时订阅。

### 14. Gradle 配置保守

```properties
org.gradle.parallel=false     # 可开 true
org.gradle.vfs.watch=false    # 可开 true
org.gradle.caching=true       # 已开
```

没有 `android.nonTransitiveRClass`（已开）、没有 configuration cache。
依赖版本用 TOML 管理得很好，可以再加 `compose-bom` 之外的 `kotlin-bom` 统一 Kotlin 版本。

### 15. 缺少单元测试覆盖的新模块

`VoiceModelDownloader`（断点续传、Range 处理、进度计算）和 `ImageStore`（压缩、EXIF 旋转）
都是逻辑密集且容易出边界 bug 的地方，目前无测试。断点续传那段尤其值得测：
`HTTP_PARTIAL` vs `HTTP_OK` 的分支、`contentLength` 为 -1 时的进度、`renameTo` 失败后的回退拷贝。

---

## 做得好的地方（不建议动）

- Room 迁移写得非常规范：v1→v2 破坏性迁移有明确取舍说明，v2→v3/v3→v4 都是「为什么需要这个索引/字段」而不是「加了个字段」
- schema 导出到 `app/schemas/`，四版齐全
- `TimelineUiState` 的派生字段刻意用 `val` 而非 `get()`，注释解释了重组开销——这种细节很少有人注意
- `distinctUntilChanged()` 用在 `observeTimelineCards()` 上，挡住了自动保存导致的无效重组
- 权限极简：Photo Picker / FileProvider / SAF 组合避开了所有存储和相机权限，Manifest 注释写清了每一条的替代方案
- 软删除 + 撤销窗口 + 置顶保护，且左滑和多选共用同一个 `deleteEntries` 入口
- CHANGELOG 规则明确（不写类名、毫秒、像素），且构建时同步进 assets 单一数据源

---

# 2026-12-20 已完成的一轮

验证结果：**91 个单元测试全部通过**（原 83 个 + 新增 8 个），`assembleDebug` 成功。

## 改了什么

### 安全 / 合规
| 文件 | 改动 |
|---|---|
| `.gitignore`（新建） | 排除 `keystore/`、`*.jks`、`local.properties`、`build/`、`release/`、`dist/`、IDE 文件。**项目还没 `git init`，这是零成本窗口** |
| `res/xml/data_extraction_rules.xml`（新建） | Android 12+ 显式禁用 cloud-backup 与 device-transfer 全部 5 个 domain，不依赖厂商对 `allowBackup` 的实现差异 |
| `AndroidManifest.xml` | 引用 `dataExtractionRules`；注释里 SenseVoice 228MB → Whisper 141/465MB |
| `app/build.gradle.kts` | `targetSdk 34 → 35`（上架阻断项）。`enableEdgeToEdge()` 早已就位，insets 设计（外层 Scaffold 置零、各页 TopAppBar 自己消费）无需改动 |

### 批量操作（5 处 N 次 SQL → 1 条）
| 文件 | 改动 |
|---|---|
| `EntryDao.kt` | 新增 `updatePinnedForIds` / `softDeleteIds` / `restoreIds` / `purgeIds` / `purgeSoftDeletedBefore` |
| `JournalRepository.kt` | 接口新增 5 个批量方法（`setPinnedForEntries` / `deleteEntries` / `restoreEntries` / `purgeEntries` 等） |
| `RoomJournalRepository.kt` | 实现批量方法，统一在入口挡掉空列表（`IN ()` 是 SQLite 语法错误）；`purgeExpiredDeletions` 从「查列表 + N 次 DELETE」变成一条语句 |
| `RecentlyDeletedHolder.kt` | 撤销窗口到点的 purge 与 restore 都改批量。原来 `forEach { runCatching { ... } }` 逐条容错，改成整批一次 `runCatching` |
| `TimelineViewModel.kt` | `setPinnedForSelected` 与 `deleteEntries` 改走批量。**置顶保护语义不变**——仍在内存里筛出可删 id 再一条 SQL |

### 查询性能
| 文件 | 改动 |
|---|---|
| `EntryDao.random()` | `ORDER BY RANDOM()`（全表生成随机数再排序）→ `COUNT(*) + OFFSET`，只读两行，分布同样均匀，下标越界时 CASE 回绕到 0 |
| `RoomJournalRepository.observeStats()` | 加 `distinctUntilChanged()`——统计挂在 entries 失效通知上，自动保存每 400ms 触发一次全表聚合，而写日记期间这三个数字几乎从不变化 |

### 文档
- `README.md`：版本 0.5.4/12 → 0.17.0/59、schema v2 → v4（含三版迁移表）、删除「导入没做」（已实现）、权限表 228MB → 141/465MB、项目结构补 `feature/changelog` / `data/media` / `core/ui` 新模块、§9 已知限制改为如实描述（时间线无分页、搜索全表扫描、下载无校验）、§10 去掉不存在的 docs/02~04
- `OPTIMIZATION.md`：本文件

### 测试
`RoomJournalRepositoryTest.kt` 新增 8 个用例，覆盖批量置顶 / 批量取消置顶 / 批量软删与恢复 / 批量真删级联 / 过期清理只删超期的 / 空列表 no-op / 随机取样不返回已删项。

### 顺手修的环境问题
`app/build.gradle.kts` 的 `testOptions` 加了 `ROBOLECTRIC_HOME` 环境变量支持。Robolectric 需要可写的 `user.home` 放下载锁，
默认的 `C:\Users\<名字>` 在受限账户或 CI 容器里不可写，会让 `RoomJournalRepositoryTest` 全部报
`Couldn't create lock file ...robolectric-download-lock`（与代码无关）。不设该变量时行为与原来完全一致。

## 没做的（及原因）

| 项 | 为什么 |
|---|---|
| **§4 时间线分页** | 收益最大但改动面也最大：要么引 Paging 3（新增依赖 + 改 ViewModel/UI 整套数据流），要么手写 `LIMIT` + 滚动加载（要处理排序稳定性、去重、删除时的位置修正）。**建议单独一个 PR**，不要和性能小改动混在一起 |
| **§6 搜索 FTS5** | 需要新增虚拟表 + 写 v4→v5 迁移 + 处理中文分词（默认 unicode61 对中文按字切分，实际要用 trigram）+ 转义查询串里的 `"` `*` `NEAR`。同样建议单独 PR |
| **§7 模型下载 SHA-256** | 机制清楚（`VoiceModelTier` 加常量 + 下载完比对），但**需要两个模型文件的真实 SHA-256**——我拿不到，不该编一个填进去 |
| **§8 baseline profile** | 需要新增 `benchmark` / `profileinstaller` 依赖 + Macrobenchmark 模块，且必须在真机上跑一次生成 `baseline-prof.txt` |
| **§10 硬编码中文 86 处** | 机械但量大，且要逐条判断哪些是面向用户的（该进 strings.xml）哪些是合理的（日志、语气词表、日期格式）。容易改错，建议分批 |
| **§11 CI** | 需要确认仓库托管在哪（GitHub / CNB / 内部 GitLab），才能定 workflow 写法 |
| **§14 Gradle 配置** | `parallel=true` / `vfs.watch=true` 属于「在你机器上可能更快也可能更慢」的调参项，不该由我替你决定 |
| **§15 下载器/图片存储测试** | 需要先构造可测的 HTTP 桩和文件系统夹具，工作量不小 |
| **§3 依赖版本升级** | AGP / Kotlin / Compose BOM / Room 一起升会连带一批 API 变更，建议单独 PR 并真机回归 |

## 待验证

- **`targetSdk 35` 需要真机确认**。Android 15 强制 edge-to-edge，理论上 `enableEdgeToEdge()` + 现有 insets 处理已经覆盖，但状态栏/导航栏的实际观感、下拉控制中心磁贴的显示都该在真机上过一眼。
- **release 构建在本机未跑通**：`mergeReleaseJavaResource` 报 `AccessDeniedException: C:\Users\wjh\AppData\Local\Temp\tempdir_*`（系统 Temp 目录权限异常，沙箱内外都复现，与本次改动无关——该步骤是资源合并，尚未走到 Kotlin 代码）。`assembleDebug` 与全部单元测试已通过；DAO 批量方法在 R8 下的正确性由测试覆盖，但建议你在自己机器上补跑一次 `assembleRelease`。
