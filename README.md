# BananaClock 香蕉时钟

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026)-green.svg)

**BananaClock（香蕉时钟）** 是一款基于 Kotlin 与 Jetpack Compose 构建的开源 Android 番茄钟与待办管理应用。应用完全免费、无广告，采用**本地优先（Local-First）**架构，无需注册账号即可使用全部核心功能，并支持通过本地文件与 WebDAV 自主备份同步。

---

## 核心功能

### 1. 待办与待办集
- 支持**普通待办**、**习惯**、**目标**三种任务类型，以及子待办拆分与番茄目标数统计。
- 支持**倒计时**、**正计时**、**无计时**三种专注模式。
- 内置重复规则：**不重复**、**每天**、**每周**、**每月**、**艾宾浩斯**复习节奏，并支持任务提醒。
- 支持「全部 / 待完成 / 习惯 / 目标 / 已完成」筛选、**彩色卡片 / 紧凑列表**双视图切换，以及手动排序、更新顺序、专注时长排序。
- **待办集**支持分组管理、自定义封面配色或图片，并可一键开启「**连续专注**」任务链。

### 2. 专注计时与翻页时钟
- 基于前台服务（`FocusTimerService`）持续计时，离开专注页面时会在底部显示悬浮迷你计时条，支持随时回到专注或查看休息/成果。
- 提供**环形（RING）**、**数字（DIGITS）**、**表盘（DIAL）**三种专注时钟样式，以及全屏**翻页时钟**模式（可切换秒数显示与深浅背景）。
- 内置程序实时合成的 8 路白噪音混音引擎：**白噪音**、**粉噪音**、**棕噪音**、**雨声**、**海浪**、**篝火**、**微风**、**滴答**，并支持导入本地音频与背景图片。
- 支持专注笔记记录、自动开始休息，以及严格模式联动。

### 3. 学霸模式（应用锁机）
- 支持**手动锁机**与按星期重复的**定时锁机**（结束时间早于开始时间时自动跨午夜计算）。
- 支持配置**应用白名单**，并在本地通过系统使用情况识别前台应用。
- 电话、紧急服务和系统设置始终保持可用，任何模式下均支持紧急退出。

### 4. 数据统计与成就系统
- 提供**日 / 周 / 月 / 年**多维度统计，涵盖**任务分布**、**专注趋势**、**专注热力图**、**高效时段**、**打断原因**等图表。
- 支持**时间轴**记录查看、**年度回顾**、手动补录专注记录以及生成分享海报。
- 内置 **24 项成就徽章**，覆盖累计专注时长、连续专注天数、单日时长、作息打卡、零打断连胜、习惯坚持、学霸模式与自习室专注。

### 5. 未来纸
- **作息打卡**：每日早起与睡前打卡，支持自定义目标时间。
- **倒数日**：按考试、学习、工作、生活、其他分类管理，支持置顶展示至桌面小组件。
- **未来信箱**：给未来的自己写信，到达目标日期后即可拆开阅读。

### 6. 自习室广场
- 提供自习室广场、分类筛选、加入码加入、创建自习室、自习座位、留言墙、今日榜与总榜。
- **说明**：自习室采用**本地模拟数据**，同桌均为虚拟成员，不连接真实线上服务器。该入口可在「我的 → 外观与导航」中自由开关。

### 7. 桌面小组件（Jetpack Glance）
内置 **6 款**可调整大小的桌面小组件，样式随主题配色与透明度同步更新：

| 小组件 | 功能 |
| :--- | :--- |
| 待办清单 | 查看待办项、直接勾选完成或点按启动对应任务专注 |
| 快捷番茄 | 展示默认时长或当前实时专注倒计时，点击快速开始/恢复 |
| 置顶倒数日 | 显示在「未来纸」中置顶的倒数日与剩余天数 |
| 今日专注 | 展示今日专注次数、总时长与平均单次时长 |
| 月度热力图 | 以 5 级色阶展示当月每日专注强度 |
| 本周专注 | 以柱状图展示本周每日专注时长分布 |

### 8. 个性化与数据同步
- 支持**跟随系统 / 浅色 / 深色**主题模式、多套主题配色、自定义首页壁纸（含本地导入）与卡片透明度。
- 支持**午夜模式**（可设置 03:00 / 04:00 / 05:00 作为新一天起点，方便夜猫子统计）。
- 支持**本地完整备份**（ZIP，含自定义图片和音频）及纯数据备份（JSON），也可导出专注记录或待办列表为 CSV。
- 支持 **HTTPS WebDAV 同步**（默认仅同步数据，媒体须单独授权）。服务器须支持强 ETag 与 HTTP 条件写入；应用密码通过 Android Keystore 加密后存储在本地。HTTP、无强 ETag 或重定向地址不会用于同步。

---

## 如何使用

### 系统要求
- **Android 8.0（API 26）及以上**

### 下载与安装
前往仓库的 [GitHub Releases](https://github.com/gloryhry/BananaClock/releases) 页面，根据设备 CPU 架构选择对应 APK 安装：

| 文件后缀 | 适用设备 |
| :--- | :--- |
| `arm64-v8a` | 绝大多数现代 Android 手机与平板（**推荐**） |
| `armeabi-v7a` | 较老的 32 位 ARM 设备 |
| `x86_64` | 64 位 Android 模拟器或 x86_64 平板 |
| `x86` | 32 位 Android 模拟器 |
| `universal` | 包含全部架构的通用包（不确定设备架构时选择此项，体积较大） |

下载后可使用随附的 `SHA256SUMS.txt` 校验文件完整性：

```bash
sha256sum -c SHA256SUMS.txt --ignore-missing
```

### 权限说明
应用仅在对应功能启用时请求必要权限，所有业务数据默认保存在本机：

| 权限 | 用途 |
| :--- | :--- |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 保障专注计时与学霸模式在后台稳定运行 |
| `POST_NOTIFICATIONS` | 显示专注计时常驻控制通知与待办提醒 |
| `SCHEDULE_EXACT_ALARM` | 按时触发待办提醒与定时锁机计划 |
| `RECEIVE_BOOT_COMPLETED` | 设备重启后自动恢复待办提醒与定时锁机调度 |
| `PACKAGE_USAGE_STATS` | 学霸模式下仅在本机识别当前前台应用（可选） |
| `SYSTEM_ALERT_WINDOW` | 学霸模式下弹出锁机提醒遮罩（可选） |
| `INTERNET` | 用户配置的 WebDAV 同步，以及从官方 GitHub Releases 检查/下载应用更新（自动检查默认关闭） |

### 快速上手
1. 在「**待办**」页点击右上角新增待办，选择类型、计时模式、时长或重复规则。
2. 点击任务即可进入**专注计时**；可按需切换环形/数字/表盘样式、混合白噪音、记录专注笔记，或切换至全屏翻页时钟。
3. 在「**待办集**」中将任务分组，点击「**连续专注**」按顺序推进多个待办。
4. 在桌面长按添加 BananaClock 桌面小组件，直达待办勾选、快捷专注与数据概览。
5. 如需定时锁机与白名单，前往「**我的 → 学霸模式**」按提示开启使用情况访问与悬浮窗权限后使用。
6. 定期在「**我的 → 本地备份与导出**」导出完整备份，或在「**我的 → WebDAV 云同步**」配置同步。

### 换机与媒体备份

- **用一个 ZIP 换机**：在旧设备导出完整备份，安全传送 ZIP，在新设备选择「从完整备份恢复」。只导入可信来源的文件。JSON 仍可合并恢复业务数据，但不含媒体原件；旧版本的本地路径记录会被跳过，不能凭路径找回原件。
- **用 WebDAV 换机**：先升级所有设备。在旧设备填写最终 HTTPS 地址、账号和目录，保存应用密码，确认开启「同步图片和音频」并立即同步。完成后，在新设备为同一目标单独授权并同步。已有自动同步升级后仍用纯数据模式（v1），不会自动上传原件。开启媒体同步会将该目录的唯一快照升级至 v2，v0.2.3 等旧版不能继续同步；未授权设备遇到 v2 会暂停，不会覆盖为 v1。
- **更改或关闭同步**：修改服务器、账号或目录会清除媒体授权并关闭自动同步。关闭媒体同步会暂停该目录同步，不会降级或删除远端文件；如需纯数据同步，请另选目录。自动同步因配置或校验错误暂停时，按页面提示修正后点「立即同步」重试。
- **合并范围**：按记录合并业务数据和媒体库，保留较新的编辑和删除，不会整机覆盖。随待办集保存的自定义封面会恢复；首页壁纸和专注音频需在新设备重新选择。账号密码、系统权限、设备偏好和正在播放的会话不随备份迁移。
- **容量与失败**：单个媒体文件最多 100 MiB，每份 ZIP 或合并后的同步快照最多 1 GiB 媒体（按内容去重、未压缩计算）。请预留暂存空间。超限或必需原件缺失且无法补齐时，操作会报错，不会跳过后显示成功。同步中断时远端可能已收到部分文件或更新，请重试同步。

**隐私提醒**：ZIP 和 WebDAV 媒体同步包含原始图片、音频及内嵌信息（如拍摄位置），应用不另加密。HTTPS 只保护传输，不保证服务器存储加密。从媒体库删除会同步删除标记，但不会擦除服务器上的原件，历史文件可能继续占用空间。

---

## 如何开发

### 技术栈与关键版本

| 组件 | 版本 |
| :--- | :--- |
| Gradle | `8.14.3` |
| Android Gradle Plugin (AGP) | `8.13.2` |
| Kotlin | `2.2.21` |
| KSP | `2.2.21-2.0.5` |
| Jetpack Compose BOM | `2025.12.01` |
| Navigation Compose | `2.9.6` |
| Hilt / AndroidX Hilt | `2.57.2` / `1.2.0` |
| Room | `2.7.2` |
| DataStore Preferences | `1.1.7` |
| WorkManager | `2.10.5` |
| Jetpack Glance | `1.1.1` |
| OkHttp | `4.12.0` |
| Coil | `3.1.0` |
| kotlinx.serialization / Coroutines | `1.9.0` / `1.10.2` |
| JUnit | `4.13.2` |

### 环境要求
- **JDK 17**（编译目标为 JVM 17）
- **Android Studio**（支持 AGP `8.13.2` 的较新版本）
- **Android SDK**：`compileSdk = 36`、`targetSdk = 35`、`minSdk = 26`

### 本地构建与测试

1. 克隆仓库：
   ```bash
   git clone git@github.com:gloryhry/BananaClock.git
   cd BananaClock
   ```

2. 配置 Android SDK 路径（如未通过 Android Studio 自动生成）：
   ```bash
   echo "sdk.dir=/path/to/Android/Sdk" > local.properties
   ```
   > `local.properties` 已在 `.gitignore` 中忽略，请勿提交。

3. 常用 Gradle 命令：
   ```bash
   # 运行全部本地单元测试
   ./gradlew testDebugUnitTest

   # 运行 Android 设备测试（包含隔离数据库的 ZIP 换机恢复）
   ./gradlew :app:connectedDebugAndroidTest

   # 构建 Debug APK
   ./gradlew assembleDebug

   # 安装 Debug 包到已连接的设备或模拟器
   ./gradlew installDebug

   # 构建多架构 Release APK（arm64-v8a / armeabi-v7a / x86_64 / x86 / universal）
   ./gradlew assembleRelease

   # 指定版本号构建 Release APK
   ./gradlew assembleRelease -PappVersionName=1.2.3 -PappVersionCode=10203
   ```

   构建完成后，多架构 Release APK 位于 `app/build/outputs/apk/release/`：
   - `app-arm64-v8a-release.apk`
   - `app-armeabi-v7a-release.apk`
   - `app-x86_64-release.apk`
   - `app-x86-release.apk`
   - `app-universal-release.apk`

   若未提供自定义签名参数，Release 构建会自动回退使用本机 debug 签名，方便直接安装测试。

### 项目结构

```text
BananaClock/
├── .github/workflows/
│   └── release.yml                     # tag v*.*.* 自动构建与发布多架构 APK
├── app/
│   ├── build.gradle.kts                # 应用配置、ABI 分包、签名与依赖
│   ├── schemas/                        # Room 导出的数据库 Schema（1.json 至 6.json）
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── res/                    # 布局、小组件元数据与 FileProvider 配置
│       │   └── java/com/bananaclock/app/
│       │       ├── BananaClockApplication.kt
│       │       ├── MainActivity.kt
│       │       ├── core/               # 设计系统、主题、白噪音引擎、模型与工具类
│       │       ├── data/               # Room 数据库、DataStore、仓库与备份/WebDAV 同步
│       │       ├── di/                 # Hilt 依赖注入模块
│       │       ├── feature/            # 业务页面（todo/focus/plan/stats/lock/studyroom/achievement/settings/navigation）
│       │       ├── service/            # 专注计时服务、锁机服务、悬浮窗与闹钟调度
│       │       └── widget/             # 6 款 Jetpack Glance 桌面小组件
│       └── test/                       # JUnit 单元测试
├── build.gradle.kts
├── gradle/
│   ├── libs.versions.toml              # 依赖版本目录
│   └── wrapper/
├── settings.gradle.kts
├── LICENSE                             # GNU AGPL-3.0
└── README.md
```

### 媒体同步集成测试

常规设备测试不访问外部服务。若要运行可选的真实 WebDAV 测试，请使用独立 Android 模拟器，在宿主机 `127.0.0.1:18443` 启动仅用于测试、允许匿名读写的 HTTPS WebDAV 空目录，证书的 IP SAN 需包含模拟器访问宿主机的地址 `10.0.2.2`。通过以下命令传入测试服务的 DER 公钥证书（不是私钥）。测试客户端只信任指定证书并校验主机名；应用本身的证书策略不变。测试会创建随机子目录，结束后停止服务并清理测试目录。未传参数时仅跳过此项。

```bash
cert=$(base64 -w0 cert.der | tr '+/' '-_' | tr -d '=')
./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.mediaDavCertificate=$cert"
```

### 数据库 Schema 与迁移
- 媒体备份和同步使用的 v2 是传输格式，不是数据库版本。Room 当前数据库版本为 `6`（`BananaClockDatabase`），已开启 `exportSchema = true`，Schema 文件自动输出至 `app/schemas/com.bananaclock.app.data.local.BananaClockDatabase/`。
- 修改实体结构时，请递增 `@Database(version = ...)`、编写对应的 `Migration`（参考现有的 `MIGRATION_1_2`），并一并提交新生成的 Schema JSON 文件。

### 自动构建与发版（GitHub Actions）

工作流文件位于 [.github/workflows/release.yml](.github/workflows/release.yml)：

- **触发条件**：
  - 推送符合 `v*.*.*` 规则的 Tag（如 `v1.0.0`、`v1.2.0-beta.1`）时自动运行，并将构建产物发布到 **GitHub Releases**。
  - 也支持在 GitHub Actions 页面通过 **Run workflow（`workflow_dispatch`）** 手动触发测试构建（仅上传 Artifacts，不创建 Release）。
- **构建流程**：
  1. 从 Tag 或手动输入解析 `versionName` 与 `versionCode`（按 `major * 10000 + minor * 100 + patch` 计算，预发布后缀会被自动剥离）。
  2. 执行 `./gradlew testDebugUnitTest` 单元测试。
  3. 执行 `./gradlew assembleRelease` 生成 5 个多架构 APK：
     - `BananaClock-<tag>-arm64-v8a.apk`
     - `BananaClock-<tag>-armeabi-v7a.apk`
     - `BananaClock-<tag>-x86_64.apk`
     - `BananaClock-<tag>-x86.apk`
     - `BananaClock-<tag>-universal.apk`
  4. 生成 `SHA256SUMS.txt` 并上传至 Actions Artifacts；Tag 触发时自动创建 Release 并附上全部 APK 与校验文件（带 `-` 的 Tag 自动标记为 Pre-release）。

#### 发版示例
```bash
git tag v1.0.0
git push origin v1.0.0
```

#### 配置正式发布签名（推荐）
在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets 后，工作流会自动使用正式密钥库签名：

| Secret 名称 | 说明 |
| :--- | :--- |
| `SIGNING_KEYSTORE_BASE64` | 签名 `.jks` / `.keystore` 文件的 Base64 编码内容 |
| `SIGNING_STORE_PASSWORD` | Keystore 密码 |
| `SIGNING_KEY_ALIAS` | 密钥别名（Alias） |
| `SIGNING_KEY_PASSWORD` | 密钥密码 |

本地生成签名文件并转为 Base64 的示例：
```bash
keytool -genkeypair -v -keystore bananaclock-release.jks -alias bananaclock \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 bananaclock-release.jks
```

> 若以上 4 个 Secrets 未配置或配置不完整，工作流会发出提示并自动回退到 debug 签名，确保仍可正常产出可安装的 APK；但若计划长期发布升级版本，请务必配置并妥善备份正式签名密钥，以免后续版本因签名不一致无法覆盖安装。

---

## 开源协议

本项目采用 **[GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE)** 协议开源。
