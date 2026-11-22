# Stock_Pick

A 股选股 Android App：接入行情平台获取准实时数据，用可配置算法给个股打分，并支持把「股票池 + 筛选 + 打分 + 排序」组合成可保存、可复现的选股策略。

## 当前状态

- 阶段：**M2 行情数据块已完成并验证通过**（14 模块；多源打分选源 + 失败降级）
- 代码：`gradle :app:assembleDebug test detekt` 在 JDK 17 + Android SDK 35 环境实跑通过，产物 `app/build/outputs/apk/debug/app-debug.apk`（11.7 MB）
- 测试：43 条单元测试全绿（7 个测试类）；系统用例 7 条全部通过（`STC-BLD-001`/`002` 回归 + `STC-MKT-001`~`005`），报告见 `tests/system/reports/STR-20261123-01-M2.md`
- 文档：场景功能描述、开发规范、6 份功能块详细设计、M1 设计文档均已完成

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

## 模块结构（现 14 个）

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
| `:domain:score` | JVM | 评分用例接口 |
| `:data:market` | Android lib | 腾讯 / 东财 / 新浪适配器、代码归一、JSON 健康存档 |
| `:algo:api` | JVM | 评分算法 SPI |
| `:engine:factor` | JVM | 因子计算（占位） |
| `:engine:score` | JVM | 打分引擎（占位） |
| `:feature:score` | Android lib | 评分榜页面（占位） |

后续里程碑增量加入 `:core:database`、`:core:datastore`、其余 `:data:*`、`:engine:strategy`、`:algo:builtin:*` 与其余 feature。

## 行情数据块速览（M2）

- 数据源：腾讯 `qt.gtimg.cn`（默认首选，prior 70）、东方财富 `push2`（62）、新浪 `hq.sinajs.cn`（55，需 Referer）；雪球需 Cookie，预留未注册。
- 打分：成功率 45%（EWMA α=0.05）/ 延迟 30%（p95，300→3000ms 线性）/ 新鲜度 15%（60s 窗口）/ 稳定性 10%。
- 选源：能力硬过滤 → 分数降序 → 首选 + 最多 2 个备选；单次失败即降级，全链失败才报错；重算节流 20 次请求或 60s，落盘 5min。
- 存档：`filesDir/market/source_health.json`，tmp → `ATOMIC_MOVE`，坏文件降级为空历史。
- 新增平台：实现 `MarketDataSource`，在 `app/di/MarketModule.kt` 注册即可，打分与选源逻辑不动。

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
| M1 设计 | `docs/design/DS-20261120-01-M1工程骨架.md` |
| M2 设计 | `docs/design/DS-20261121-02-M2行情数据块.md` |
| 系统测试用例库 | `tests/system/cases/INDEX.md` |
| 系统测试报告 | `tests/system/reports/STR-20261123-01-M2.md`（M2）<br>`tests/system/reports/STR-20261121-01-M1.md`（M1） |

## 下一步

进入 M3：评分算法块（因子引擎 + 算法 SPI 注册表 + 内置算法 + 参数 Schema）。行情块的人工联调和实时推送（WebSocket）留待 M3 并行补齐。

