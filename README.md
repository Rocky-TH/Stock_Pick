# Stock_Pick

A 股选股 Android App：接入行情平台获取准实时数据，用可配置算法给个股打分，并支持把「股票池 + 筛选 + 打分 + 排序」组合成可保存、可复现的选股策略。

## 当前状态

- 阶段：**M3B 管理配置增强已完成并验证通过**（16 模块；数据源支持 JSON 协议、内置池接真实成分、雪球凭证可录入）
- 代码：`gradle :app:assembleDebug test detekt` 在 JDK 17 + Android SDK 35 环境实跑通过，产物 `app/build/outputs/apk/debug/app-debug.apk`（约 12 MB）
- 测试：108 条单元测试全绿（17 个测试类）；系统用例 21 条全部通过（`STC-BLD-001/002` + `STC-MKT-001`~`007` + `STC-MGT-001`~`012`），报告见 `tests/system/reports/STR-20261127-02-M3B.md`
- 文档：场景功能描述 v2.4、开发规范、7 份功能块详细设计、M1/M2/M3A/M3B 设计文档均已完成

## 构建前置条件

| 项 | 要求 |
| --- | --- |
| JDK | 17（本机 `D:\Program\jdk-17`，Microsoft OpenJDK 17.0.21.1） |
| Android SDK | Platform 35、Build-Tools 35.0.0、Platform-Tools（本机 `D:\Program\android-sdk`） |
| Gradle | 8.7（本机 `D:\Program\gradle-8.7`）；`gradlew`/`gradlew.bat`/`gradle-wrapper.jar` 已生成 |
| 环境变量 | `JAVA_HOME`、`ANDROID_HOME`（或 `local.properties` 的 `sdk.dir`） |
| 缓存目录 | 建议 `GRADLE_USER_HOME` 指向非系统盘（本机 `D:\Program\gradle-home`） |

### 本机环境的两处适配（不入仓库）

| 现象 | 处理 |
| --- | --- |
| Maven Central 直连约 0.5 MB/s | 用户级 `D:\Program\gradle-home\init.d\mirrors.gradle` 把阿里云镜像排在最前 |
| Kotlin 编译守护进程启动失败（`Could not connect to Kotlin compile daemon`） | 用户级 `D:\Program\gradle-home\gradle.properties` 设 `kotlin.compiler.execution.strategy=in-process` |

> `./gradlew` 首次运行需下载 134 MB 分发包；本机直连 Gradle 官方源约 27 KB/s，验证阶段改用已安装的 Gradle 8.7 执行，命令语义与 wrapper 一致。CI 环境不受影响。

## 常用命令

```bash
# 编译 + 单元测试 + 静态检查
./gradlew assembleDebug
./gradlew test
./gradlew detekt

# 或使用本机已安装 Gradle
gradle clean :app:assembleDebug test detekt
```

### 在模拟器上看运行效果（debug 自检页）

本机已建好 AVD `stockpick_api35`（API 35 `google_apis` x86_64，目录 `D:\Program\android-avd`）：

```powershell
& "D:\Program\android-sdk\emulator\emulator.exe" -avd stockpick_api35 -no-snapshot -gpu auto
& "D:\Program\android-sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
& "D:\Program\android-sdk\platform-tools\adb.exe" shell am start -n com.stockpick.app/.MainActivity
```

debug 构建首屏即「行情源自检」页（release 仍走评分榜占位）：一次 bootstrap + 每 15s 自动报价（可关）+ 立即重算，把选源结果、各源样本/成功率/p95、四项分项得分、报价与切换事件全部摊在屏幕上，便于核对权重是否按预期起作用。

![模拟器自检页](docs/preview-market-debug.png)

## 模块结构（现 16 个）

| 模块 | 类型 | 职责 |
| --- | --- | --- |
| `:app` | Android Application | 组装、Hilt 入口、Compose 宿主 |
| `:core:common` | JVM | `Outcome` / `AppError` 等基础契约 |
| `:core:model` | JVM | 领域模型（Symbol / Quote / 等级） |
| `:core:network` | Android lib | OkHttp 传输层（连接 2s / 读 3s / 整体 3s） |
| `:core:designsystem` | Android lib | 主题与设计令牌 |
| `:core:ui` | Android lib | 通用 Compose 组件 |
| `:core:testing` | JVM | 测试夹具（待补） |
| `:domain:market` | JVM | 行情模型、SPI、健康记账、打分、选源、路由器 |
| `:domain:manage` | JVM | 数据源/股票池/策略的模型、不变式、默认项与仓储 |
| `:domain:score` | JVM | 评分用例接口 |
| `:data:market` | Android lib | 腾讯 / 东财 / 新浪 / 雪球 / 自定义模板源适配器、代码归一、JSON 健康存档 |
| `:data:manage` | JVM | `manage.json` 原子存档（`JsonManageStore`） |
| `:algo:api` | JVM | 评分算法 SPI |
| `:engine:factor` | JVM | 因子计算（占位） |
| `:engine:score` | JVM | 打分引擎（占位） |
| `:feature:score` | Android lib | 评分榜页面（占位） |

后续里程碑增量加入 `:core:database`、`:core:datastore`、其余 `:data:*`、`:engine:strategy`、`:algo:builtin:*` 与其余 feature。

## 行情数据块速览（M2）

- 数据源（全部公用免费端点）：腾讯 `qt.gtimg.cn`（首选，prior 70）、东方财富 `push2`（55）、新浪 `hq.sinajs.cn`（60，需 Referer）、雪球 `stock.xueqiu.com`（45，需 Cookie）。
- 雪球凭证：把 Cookie 写入 `filesDir/market/xueqiu_cookie.txt`（真机路径如 `/data/data/com.stockpick.app/files/market/xueqiu_cookie.txt`）；未配置时该源 `isReady=false`，自动剔除且不计分。
- 打分（按 2026-11-25 实测回归）：成功率 40%（EWMA α=0.05）/ 延迟 37%（p95，150→1200ms 线性）/ 新鲜度 13%（60s 窗口）/ 稳定性 10%。
- 选源：能力硬过滤 + 凭证门禁 → 分数降序 → 首选 + 最多 2 个备选；单次失败即降级，全链失败才报错；重算节流 20 次请求或 60s，落盘 5min。
- 存档：`filesDir/market/source_health.json`，tmp → `ATOMIC_MOVE`，坏文件降级为空历史。
- 新增平台：实现 `MarketDataSource`（需鉴权则覆写 `isReady`），在 `app/di/MarketModule.kt` 注册即可，打分与选源逻辑不动。

## 管理功能块速览（M3A）

App 顶层有两个入口：**行情自检/评分榜** 与 **管理中心**（数据源 / 股票池 / 策略三个页签）。

- 数据源：自动打分、手动钉选两种模式；单源开关立即生效；自定义源支持「腾讯文本」与「JSON 别名」两种协议，URL 模板可用 `{code}`（腾讯）/`{secid}`（东财）/`{xqcode}`（雪球）占位，运行期注册并参加同一套打分；雪球 Cookie 可在页面录入/清除，保存后立即重算选源。
- 股票池：内置「A股」（5565 只）「深证交易所上市股票」（3096 只）两个只读池，成分取自交易所清单并 12h 缓存；自选池支持新建、改名、改代码、删除；代码自动归一（`600519`/`sh600519`/`600519.SH` 都变 `600519.SH`）。
- 策略：选股 / 打分 / 买入 / 卖出四类；内置策略可停用、改参、不可删；自建策略可增删改，参数按 `键=值` 保存。删除自选池、自建策略、自定义源都会先弹二次确认。
- 存档：`filesDir/manage/manage.json`（version=1，tmp + `ATOMIC_MOVE`）；坏档按默认启动，写盘失败不改内存态。
- 接线：改配置后 App 层重建自定义源 → `SourceRouter.setExtraSources()` → `setSelectionOverride(disabled, pinned)`，选源立即重算，无需重启。

## 文档

| 文档 | 路径 |
| --- | --- |
| 项目场景功能描述 | `docs/项目场景功能描述.md` |
| 开发规范 | `docs/开发规范.md` |
| 系统设计索引 | `docs/系统设计/README.md` |
| 总体架构 | `docs/系统设计/00-总体架构与分层设计.md` |
| 行情数据块 | `docs/系统设计/01-行情数据功能块.md` |
| 评分算法块 | `docs/系统设计/02-评分算法功能块.md` |
| 选股策略块 | `docs/系统设计/03-选股策略功能块.md` |
| 股票池与筛选 | `docs/系统设计/04-股票池与筛选功能块.md` |
| UI 与交互 | `docs/系统设计/05-UI与交互设计.md` |
| 工程与质量 | `docs/系统设计/06-工程骨架与测试非功能设计.md` |
| 管理功能块（已实现） | `docs/系统设计/07-管理功能块.md` |
| M1 设计 | `docs/design/DS-20261120-01-M1工程骨架.md` |
| M2 设计 | `docs/design/DS-20261121-02-M2行情数据块.md` |
| M3A 设计 | `docs/design/DS-20261127-01-M3A管理功能块.md` |
| M3B 设计 | `docs/design/DS-20261127-02-M3B管理配置增强.md` |
| 界面截图 | `docs/preview-market-debug.png`（行情自检）<br>`docs/preview-manage-source.png`（数据源页）<br>`docs/preview-manage-pool.png`（股票池）<br>`docs/preview-manage-strategy.png`（策略）<br>`docs/preview-market-custom.png`（自定义源接管报价）<br>`docs/preview-manage-source-json.png`（JSON 协议源）<br>`docs/preview-manage-cookie.png`（雪球凭证）<br>`docs/preview-manage-confirm.png`（删除确认） |
| 系统测试用例库 | `tests/system/cases/INDEX.md` |
| 系统测试报告 | `tests/system/reports/STR-20261127-02-M3B.md`（M3B）<br>`tests/system/reports/STR-20261127-01-M3A.md`（M3A）<br>`tests/system/reports/STR-20261125-01-M2R.md`（M2 修订）<br>`tests/system/reports/STR-20261123-01-M2.md`（M2）<br>`tests/system/reports/STR-20261121-01-M1.md`（M1） |

## 下一步

下一步进入策略执行块：接历史 K 线数据源（日线/分钟线），让股票池真实成分 + 策略参数真正跑出选股结果；行情块还需补：雪球 Cookie 真机联调、跨网络再采一轮延迟样本、WebSocket 推送。




