# 屏迹 ScreenTrace

Android 屏幕使用记录器。自动记录**屏幕点亮/熄灭**与**应用进入/退出前台**，按应用和日期查看使用时长。

- 平台：Android 8.0+（minSdk 26），targetSdk 37（compileSdk 37.1）
- 应用 ID：`com.screentrace`
- 存储：本机 SQLite，**未申请 INTERNET 权限**，数据无法外传
- 栈：Kotlin 2.4.21 / Jetpack Compose (Material 3) / WorkManager
- 构建：AGP 9.5.3 + Gradle 9.9.3（JDK 17 及以上，实测 JDK 25 可用）

---

## 构建与安装

本机需要有 **Android Studio**（自带 JDK 与 Android SDK）。工程已附 Gradle Wrapper，
且 `distributionUrl` 指向腾讯镜像，国内网络可直接下载：

```bash
# 日常开发包（未压缩，约 20 MB，方便调试）
./gradlew :app:assembleDebug

# 装机用的正式包（R8 压缩 + 资源裁剪，约 1.6 MB）
./gradlew :app:assembleRelease

# 直接安装到已连接的设备
./gradlew :app:installDebug
```

产物：

| 变体 | 路径 | 体积 |
|---|---|---|
| debug | `app/build/outputs/apk/debug/app-debug.apk` | 19.8 MB |
| release | `app/build/outputs/apk/release/app-release.apk` | 1.64 MB |

release 变体复用 debug 签名（`signingConfig = signingConfigs.getByName("debug")`），
因此可直接侧载安装，不需要配置正式密钥库。**体积差异全部来自 R8**：debug 不做任何
压缩，`material-icons-extended` 的数千个图标类都会进包；release 只保留实际引用的那几个。

也可以用 Android Studio 打开项目根目录，等待 Gradle Sync 完成后点 Run。

> 依赖仓库已在 `settings.gradle.kts` 中优先指向阿里云镜像，`google()` / `mavenCentral()`
> 作为兜底。如果 Sync 时报某个依赖找不到，通常是镜像同步延迟，稍后重试即可。

---

## 首次使用

1. 打开应用 → 进入权限门槛页 → 点「前往系统设置授权」
2. 在「使用情况访问权限」列表里找到**屏迹**，打开开关
3. 返回应用，状态自动变为正常并开始加载数据
4. 建议顺手开启：通知权限（前台服务通知）、忽略电池优化（降低被冻结概率）

首次启动会回填最近 7 天的系统记录（受系统保留期限制）。

---

## 验证采集是否正常

| 检查点 | 位置 | 期望 |
| --- | --- | --- |
| 权限状态 | 设置 → 权限 | 使用情况访问 = 已开启 |
| 采集状态 | 设置 → 采集 | 「正在持续记录」+ 上次同步时间为刚刚 |
| 数据增长 | 设置 → 数据 | 熄屏再亮屏后，事件数增加 |
| 实时性 | 时间线 | 亮屏下切换应用后 20 秒内出现新会话 |

如果没有数据：

- 确认「使用情况访问」开关真的打开了（部分 ROM 会重置）
- 在设置页点「立即补采」
- 检查是否开启了「采集」总开关
- 部分厂商系统需要额外允许「自启动」「后台弹出界面」

---

## 工程结构

```
app/src/main/java/com/screentrace/
├─ ScreenTraceApp.kt            应用入口，注册周期任务
├─ MainActivity.kt
├─ data/
│  ├─ Model.kt                  事件类型、会话、聚合结果等数据模型
│  ├─ Db.kt                     SQLiteOpenHelper + 事务工具
│  ├─ EventRepository.kt        全部读写逻辑，含增量会话重算
│  └─ Prefs.kt                  设置与采集状态
├─ domain/
│  └─ Synthesizer.kt            事件流 → 会话的还原算法（纯函数）
├─ collect/
│  ├─ UsageCollector.kt         从 UsageStatsManager 增量拉取（单一真相源）
│  ├─ CollectorService.kt       前台服务，自适应轮询（亮屏 20s / 熄屏 5min）
│  ├─ ScreenStateReceiver.kt    屏幕亮灭广播，仅触发采集不写事件
│  ├─ CollectWorker.kt          WorkManager 30 分钟补偿
│  ├─ BootReceiver.kt           开机恢复
│  └─ Permissions.kt            特殊权限判定与跳转
├─ ui/
│  ├─ AppRoot.kt                导航壳 + 生命周期刷新
│  ├─ UiState.kt                UI 状态模型
│  ├─ AppViewModel.kt           时间线/统计/详情的聚合计算
│  ├─ theme/Theme.kt
│  ├─ components/Components.kt  图标、24h 条、柱状图等
│  └─ screens/                  权限页、时间线、统计、应用详情、设置
└─ util/
   ├─ AppInfo.kt                应用名/图标解析与缓存
   ├─ Fmt.kt                    时间与时长格式化
   └─ CsvExport.kt              CSV 导出与分享
```

详细的设计取舍见 [`docs/设计说明.md`](docs/设计说明.md)。

---

## 几个关键实现点

**事件表是唯一真相源。** 会话表（`t_session` / `t_screen`）可以随时删空重算。
合成算法改版不需要数据迁移，排查问题也能分层定位：先看事件对不对，再看会话对不对。

**广播不写事件。** 屏幕亮灭广播只负责「立刻触发一次采集」。如果它也写一条自己的时间戳，
就会和系统 UsageEvents 里那条相差几十毫秒，时间线上凭空多出「熄灭→点亮」的假循环。

**PAUSE 不立即结束会话。** 同一应用内 Activity 跳转会上报 `PAUSE→RESUME`（同包名）。
先记「待定暂停点」，下一个事件到达再判定是应用内切换还是真正离开，否则统计会被切成碎片。

**「熄屏」和「无采集记录」必须分开。** 两者在时间线上都表现为空白，但一个是真实行为、
一个是数据质量问题。混在一起会得出错误结论，所以用不同颜色和文案严格区分。

**这个应用几乎不增加待机耗电。** 前台服务不持有 WakeLock，只是提高进程优先级；
`delay()` 在设备休眠时不会触发，因此轮询循环不产生任何主动唤醒。所有工作都发生在屏幕已经亮着的时候，
此时屏幕本身占整机功耗的大头。省电细节见设计文档第九节。

---

## 已知限制

- Android **不提供「应用被关闭」事件**，本应用记录的是「应用退出前台」（语义见设计文档第一节）
- 系统对 UsageEvents 的保留期有限（通常几天），超期数据无法回填，时间线会标注「无采集记录」
- 部分厂商 ROM 会冻结后台进程，需要手动允许自启动
