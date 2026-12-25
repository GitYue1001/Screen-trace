# 屏迹 ScreenTrace

[![Build APK](https://github.com/GitYue1001/Screen-trace/actions/workflows/build.yml/badge.svg)](https://github.com/GitYue1001/Screen-trace/actions/workflows/build.yml)

Android 屏幕使用记录器。自动记录**屏幕点亮/熄灭**与**应用进入/退出前台**，按应用和日期查看使用时长；
连续用眼达到设定阈值时弹出全屏休息提醒（需悬浮窗权限）。

- 版本：`1.2.6`（versionCode 1）
- 平台：Android 8.0+（minSdk 26），targetSdk 37（compileSdk 37.1）
- 应用 ID：`com.yue.screentrace`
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

release 变体默认复用 debug 签名（`signingConfig = signingConfigs.getByName("debug")`），
因此可直接侧载安装，不需要配置正式密钥库。**体积差异全部来自 R8**：debug 不做任何
压缩，`material-icons-extended` 的数千个图标类都会进包；release 只保留实际引用的那几个。

如果配置了 release 密钥库（见下节），release 会自动改用真实密钥签名。

也可以用 Android Studio 打开项目根目录，等待 Gradle Sync 完成后点 Run。

> 依赖仓库已在 `settings.gradle.kts` 中优先指向阿里云镜像，`google()` / `mavenCentral()`
> 作为兜底。如果 Sync 时报某个依赖找不到，通常是镜像同步延迟，稍后重试即可。

---

## 自动构建（GitHub Actions）

`.github/workflows/build.yml`：推送到 `main`、提 PR、打 tag 都会自动构建 release APK。

| 触发 | 产物 |
| --- | --- |
| push 到 `main` / PR / 手动运行 | Actions 页面「Artifacts」里的 ZIP（保留 30 天） |
| push tag `v1.2.6` | 同上 + 自动创建 GitHub Release 并附上 APK |

`versionCode` 取 CI 运行序号，保证每次产出的包都能覆盖安装；`versionName` 平时为 `1.0.0`，
打 tag 时取 tag 去掉 `v` 的部分。

工作流里做了三件容易踩坑的事，都是有原因的：

- **把 `distributionUrl` 改成官方地址**。仓库里的值指向腾讯镜像（为国内本地开发准备），
  GitHub 的 runner 在海外，官方源更快。
- **显式安装 `platforms;android-37.1` 和 `build-tools;37.0.0`**。runner 镜像预装的 SDK 里没有
  API 37.1，而 Compose 1.13 要求它。
- **发版用固定密钥签名**。tag 构建从仓库 Secrets 取密钥（见下节）；没配置时直接失败，
  不会发出签名随机的包。非 tag 构建缺密钥时才回落到默认可丢弃的 debug keystore。
  以前用 `actions/cache` 缓存 `~/.android/debug.keystore` 想“缓存住签名”，实际按 ref 划作用域，
  每个 tag 都命中不了，等于每次发版换一把新密钥 —— 直接从 v1.2.0 升级到 v1.2.1 就会报签名不一致。

### 配置正式签名（必配，缺了发不了版）

不配的话 tag 构建会停下（签名随机的包装不上，发出去只会让人卸载重装）。
一把固定密钥永久解决：

```bash
keytool -genkeypair -v -keystore release.jks -storetype PKCS12 \
  -keyalg RSA -keysize 2048 -validity 10950 -alias screentrace
base64 -w0 release.jks    # Windows: certutil -encode release.jks out.txt
```

仓库 → Settings → Secrets and variables → Actions，新增 4 个：

| Secret | 内容 |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | 上面 base64 的整段输出 |
| `RELEASE_KEYSTORE_PASSWORD` | keystore 密码 |
| `RELEASE_KEY_ALIAS` | `screentrace` |
| `RELEASE_KEY_PASSWORD` | key 密码（PKCS12 通常与上面相同） |

**`release.jks` 不要提交到仓库**（已在 `.gitignore` 中排除）。密钥丢了就无法给自己的应用做覆盖升级，
务必另行备份。

本仓库已于 2026-12-11 配置完毕，证书 SHA-256
`DD:E2:04:44:11:DE:2B:98:67:E9:6B:13:01:DA:14:8B:AE:24:C2:06:7E:5E:CF:B3:0E:BC:66:D0:FE:63:13:B9`。
此后所有 APK 都由这把密钥签名，可直接覆盖安装；`v1.2.0` 及更早的包是随机 debug 签名，装 `v1.2.2` 起
需要先卸载一次（且此前各版本之间也无法互相覆盖）。从 `v1.2.6` 起应用 ID 改为 `com.yue.screentrace`，
与旧 `com.screentrace` 属于不同应用，可共存；旧数据不会自动迁移，切换前请导出 CSV 备份。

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
│  ├─ Synthesizer.kt            事件流 → 会话的还原算法（纯函数）
│  └─ RestAccumulator.kt        连续用眼累计（跨亮屏合并，纯函数）
├─ collect/
│  ├─ UsageCollector.kt         从 UsageStatsManager 增量拉取（单一真相源）
│  ├─ CollectorService.kt       前台服务，自适应轮询（亮屏 20s / 熄屏 5min）
│  ├─ RestReminder.kt           阈值判断、每日休息次数
│  ├─ RestOverlay.kt            全屏休息遮罩（WindowManager 悬浮窗）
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
│  └─ screens/                  权限页、时间线、护眼、统计、应用详情、设置（共享卡片见 SettingParts.kt）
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

**广播不写使用事件。** 屏幕亮灭广播只记电量快照并「立刻触发一次采集」。如果它也写一条自己的时间戳，
就会和系统 UsageEvents 里那条相差几十毫秒，时间线上凭空多出「熄灭→点亮」的假循环。

**亮灭屏广播由前台服务动态注册。** Android 高版本不再把 `SCREEN_ON` / `SCREEN_OFF` 投递给
静态清单接收器；主路径改为 `CollectorService` 内注册，`ScreenStateReceiver` 仅作兼容兜底。
电量优先读随系统更新的粘性电池广播，`BatteryManager` 属性只作兜底（部分设备恒报 100）。

**PAUSE 不立即结束会话。** 同一应用内 Activity 跳转会上报 `PAUSE→RESUME`（同包名）。
先记「待定暂停点」，下一个事件到达再判定。判定时**看 `className` 是否变化**：
变了就是应用内跳转，无条件合并；没变才用 2 秒阈值区分「系统抖动」和「真的离开过」。
只看包名会落到「要么切碎、要么虚高」的二选一里。

**「熄屏」和「无采集记录」必须分开。** 两者在时间线上都表现为空白，但一个是真实行为、
一个是数据质量问题。混在一起会得出错误结论，所以用不同颜色和文案严格区分。

**时间线精简模式。** 设置 → 查看可打开，默认关闭。熄屏 / 无采集记录段照常保留，
每次亮屏内部只显示最后一个应用与第一个应用，中间应用折叠为该亮屏段内的「查看详情」按钮；
展开、收起按亮屏段独立记录，不影响采集与统计。

**亮灭屏电量快照。** 屏幕亮起 / 熄灭时记录当前电量百分比：进行中亮屏段的当前应用显示
「当前电量」，每次亮屏后第一个应用显示「解锁电量」，锁屏前最后一个应用显示「息屏时电量」。
每段净变化（耗电 / 充电 / 不变）只在左侧空白列显示一处：普通模式放在该段最上方（结束位置）
的纯文字行；精简模式放在「查看详情 / 收起详情」行左侧，没有折叠行时也放该段最上方；
不再保留底部「本次亮屏」汇总条。锁屏段仍显示「锁屏 → 下次解锁」的净变化，
不足 1 分钟的熄屏只要净电量有变化也保留提示行；
只存快照，缺失端点独立隐藏，不跨段拼凑。

**连续用眼提醒不是「单段亮屏计时」。** 真实使用是「用 10 分钟 → 回条消息 → 再接着用」，
所以要按「短息屏合并、长息屏扣减、满 20 分钟后短暂离开则重新计数」把会话折叠成一段有效连续用眼，
再从 `t_screen` 推导而不是在服务里开计时器——服务被杀、重启、时钟跳变后都能重新算出来。
遮罩用 `TYPE_APPLICATION_OVERLAY` 挂在 WindowManager 上，除「跳过这次」和倒计时走完之外无法关掉。

**这个应用几乎不增加待机耗电。** 前台服务不持有 WakeLock，只是提高进程优先级；
`delay()` 在设备休眠时不会触发，因此轮询循环不产生任何主动唤醒。所有工作都发生在屏幕已经亮着的时候，
此时屏幕本身占整机功耗的大头。省电细节见设计文档第九节。

---

## 已知限制

- Android **不提供「应用被关闭」事件**，本应用记录的是「应用退出前台」（语义见设计文档第一节）
- 系统对 UsageEvents 的保留期有限（通常几天），超期数据无法回填，时间线会标注「无采集记录」
- 部分厂商 ROM 会冻结后台进程，需要手动允许自启动
