# Stock_Pick

A 股选股 Android App：接入行情平台获取准实时数据，用可配置算法给个股打分，并支持把「股票池 + 筛选 + 打分 + 排序」组合成可保存、可复现的选股策略。

> **范围**：本程序只做选股与评分，**不提供任何交易功能**（无下单、委托、券商或账户对接）；持仓只作为本地成本记录，用于止损止盈判定。所有结果仅供参考，不构成投资建议。

> **代码仓库**：<https://github.com/Rocky-TH/Stock_Pick>（公开；master 分支即本地交付状态，签名密钥与安装包不入库）

## 下载安装（手机端）

| 通道 | 链接 | 装到的是什么 |
| --- | --- | --- |
| **稳定版** | <https://github.com/Rocky-TH/Stock_Pick/releases/latest> | `StockPick-1.0.0-release.apk` —— V1.0 / build 20 |
| 最新迭代 | <https://github.com/Rocky-TH/Stock_Pick/releases/tag/v1.0.3-Beta> | `StockPick-1.0.3-Beta.apk` —— V1.0 Beta3 / build 23（预发布） |
| 全部版本 | <https://github.com/Rocky-TH/Stock_Pick/releases> | 按 tag 列全部 Release 与预发布 |

- 手机浏览器打开对应页面 → 点 APK 下载 → 系统提示时允许「安装未知来源应用」→ 安装。
- 两个包同一签名，互相覆盖升级会保留股票池、策略参数、持仓成本与本地行情库；**升级前不要卸载**，卸载或换签名才会清配置。
- 每个 Release 都写了版本号与 SHA-256，下载后可自行核对。

## 当前状态

- 阶段：**M35 个股专属策略 + 四只票模式策略落地，当前迭代 1.0.3-Beta**（正式号 V1.0 + Beta 段 3；升级页显示「当前版本 V1.0 Beta3 (build 23)」）
- 代码：`gradle :app:assembleDebug test detekt`、`gradle :app:lintRelease` 与 `gradle :app:assembleRelease` 在 JDK 17 + Android SDK 35 环境实跑通过
- 安装包：`dist/StockPick-1.0.3-Beta.apk`（8,508,657 B ≈ 8.11 MiB，versionCode 23 / 1.0.3-Beta，v2 + v3 签名，zipalign 通过，可从 1.0.2-Beta 直接覆盖升级并保留配置，默认清单地址为空）
- 测试：377 条单元测试全绿（49 个测试集，其中个股范围 5 条、模式条件 6 条）；系统用例 129 条（有效 124 条、废弃 5 条）全部通过，报告见 `tests/system/reports/STR-20261230-09-M35.md`
- 文档：场景功能描述 v3.7、开发规范、8 份功能块详细设计、M1～M35 设计文档均已完成

## 版本展示口径（M33）

- **升级页认的是「正式号 + Beta 段」**：`1.0.0` 显示成 `V1.0`，`1.0.1-Beta` 显示成 `V1.0 Beta1`——Beta 序号直接取 versionName 第三段。
- **三段号在卡片里同时可见**：标题显示 `V1.0 Beta1 (build 21)`，下一行 `版本号 1.0.1-Beta：前两段是正式版本，第三段是 Beta 序号`，一眼能对上工程号与对外号。
- **解析器 `VersionLabel`**：命名捕获组解析三段号；后缀 `-Beta` / `-beta` / `-Beta2` / `+build9` 一律只看第三段；非三段号（`1.0`、`1.0.0.0`、`v1.0.x`）原样返回，不做猜测。
- **质量门**：45 测试集 / 359 条 0 失败（新增 `VersionLabelTest` 5 组），detekt 0 issues、lint 0 error / 6 warning；包 `dist/StockPick-1.0.1-Beta.apk`（8,475,886 B，versionCode 21），1.0.0 覆盖升级后 2 池 / 11 只 / 12 条策略 / 持仓 1 全部保留。

![升级页：当前版本 V1.0 Beta1 (build 21)，三段号解释单行](docs/preview-m33-version.png)


## 版本演进规则（三段式：前两段正式号，第三段 Beta 号）

`versionName` 一律三段：`主.次.Beta段`。**前两段是正式版本号，第三段是 Beta 序号**；发布时第三段归 0，界面只显示 `V主.次`。

| 状态 | versionName | versionCode | 界面/对外写法 |
| --- | --- | --- | --- |
| 当前发布版 | `1.0.0` | 20 | `V1.0` |
| 本地迭代第 1 版 | `1.0.1-Beta` | 21 | `V1.0 Beta1` |
| 本地迭代第 2、3 版 | `1.0.2-Beta`、`1.0.3-Beta` | 22、23 | `V1.0 Beta2`、`V1.0 Beta3` |
| 下一次发布 | `1.1.0` | 继续递增 | `V1.1`（第三段归 0，Beta 段重新从 1 算） |
| 其下的 Beta | `1.1.1-Beta`、`1.1.2-Beta` … | 继续递增 | `V1.1 Beta1`、`V1.1 Beta2` … |
| 大范围更新 | `2.0.0` | 继续递增 | `V2.0`（由项目所有者指定，代理不自行跳） |

四条硬规则：

1. **只有发布才动前两段**：`1.0` → `1.1` → `2.0` 由项目所有者决定；大范围更新才指定 `V2.0`。
2. **发布版第三段必须为 0**：`1.0.0` / `1.1.0` / `2.0.0`，界面显示成 `V1.0` / `V1.1` / `V2.0`。
3. **Beta 第三段从 1 起累加**：在最近一次发布号基础上 `1.0.1-Beta`、`1.0.2-Beta`…，末尾固定加 `-Beta`（不带数字后缀）；一旦发布，Beta 段归零重算。
4. **versionCode 只增不减**，与 versionName 无关；覆盖安装与升级清单裁决都只看它。转正要用户点头，未点头前一律停在 `-Beta`。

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

# 发布签名包（需 signing.properties 与 keystore/，见下节）
./gradlew assembleRelease

# 或使用本机已安装 Gradle
gradle clean :app:assembleDebug test detekt
```

### 打一个能装到别的手机上的签名包

仓库只存配置示例，密钥与口令不进版本库（`.gitignore` 已含 `keystore/`、`*.jks`、`signing.properties`、`*.apk`）：

1. 复制 `signing.properties.example` 为 `signing.properties`，填 `storeFile / storePassword / keyAlias / keyPassword`。
2. 密钥放 `keystore/`（缺失时按示例里的 `keytool` 命令生成一次，保存好，后续升级必须用同一把）。
3. `gradle :app:assembleRelease`，产物 `app/build/outputs/apk/release/app-release.apk`，拷到 `dist/` 改名存档。
4. 发布前三步校验（把文件名换成当前版本）：

```powershell
$bt = "D:\Program\android-sdk\build-tools\35.0.0"
$apk = "dist\StockPick-1.1.0-release.apk"
& "$bt\apksigner.bat" verify --print-certs --verbose $apk
& "$bt\aapt2.exe" dump badging $apk | Select-String "package|sdkVersion"
& "$bt\zipalign.exe" -c 4 $apk
```

5. 换版本时先改 `app/build.gradle.kts` 的 `versionCode` / `versionName`，**并删掉 `app/build/outputs/apk/release/*.apk` 再构建**——只改版本号时 Gradle 会把打包判为 UP-TO-DATE，留下旧 versionCode 的包。
6. 覆盖升级要求「同包名 + 同签名 + versionCode 不小于当前」，装上后 `firstInstallTime` 不变、`/data/data/com.stockpick.app` 保留；换签名或改包名只能卸载重装，配置会一起丢。
7. 想把升级清单地址内置进包：`gradle :app:assembleRelease -Pstockpick.updateManifestUrl=https://你的域名/update.json`。不传这个参数时默认地址为空——装上去不填地址就不会发起任何检查。

`signing.properties` 或 keystore 缺失时 Gradle 自动跳过签名配置，`assembleDebug` 不受影响，`assembleRelease` 会产出未签名包。

### 在模拟器上看运行效果（debug 自检页）

本机已建好 AVD `stockpick_api35`（API 35 `google_apis` x86_64，目录 `D:\Program\android-avd`）：

```powershell
& "D:\Program\android-sdk\emulator\emulator.exe" -avd stockpick_api35 -no-snapshot -gpu auto
& "D:\Program\android-sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
& "D:\Program\android-sdk\platform-tools\adb.exe" shell am start -n com.stockpick.app/.MainActivity
```

debug 构建底部四个页签：**行情 / 选股 / 持仓 / 我的**（自检页降级为「我的 → 行情自检」里的整页入口，仅 debug 可见）。

- 行情：自选行情（MyPool 为空时用 10 只默认自选），15s 刷新、涨红跌绿；持仓股带「持」标记与「持 @成本 +x.x%」；点开看日/周/月 K 线（含成交量与 MA5/20/60）。
- 选股：选池 → 选数量（50/100/200/全池）→ 可勾「仅缓存」→ 运行策略 → 入选数/用时/失败数/规则行/「较上次 新增 X · 掉出 Y」→ 结果表（得分↓ 或 涨幅↓ 排序，最多 300 行）→ 点行看详情（含成交额、60 日回撤与被条件淘汰的理由）。
- 持仓：建仓（代码 + 成本价）、改成本、删除；表头给出今日均涨跌与浮动盈亏，卖出规则直接用这里的成本判断止损止盈。
- 我的：持仓/自选/启用策略/可用数据源四宫格 + 最近一次运行 + 数据源/股票池/策略参数/持仓管理/交易缓存入口 + 页尾范围免责声明（整页可滚动）。
- 行情自检（仅 debug）：一次 bootstrap + 每 15s 自动报价（可关）+ 立即重算，把选源结果、各源样本/成功率/p95、四项分项得分、报价与切换事件全部摊在屏幕上。

![自选行情](docs/preview-m5-quote.png)

![选股结果](docs/preview-m5-result.png)

![整池运行](docs/preview-m5-fullpool.png)

![我的页尾声明](docs/preview-m5-profile-foot.png)

## 模块结构（现 18 个）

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
| `:domain:strategy` | JVM | 策略模型、日线 SPI、指标/因子/规则判定引擎（M4 新增，无 Android 依赖） |
| `:domain:score` | JVM | 评分用例接口 |
| `:domain:update` | JVM | 升级清单解析与版本裁决（M16 新增，手写 JSON 扫描，无第三方依赖） |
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

## 策略执行块速览（M4）

把「股票池 + 策略参数」真正跑成结果：

- 引擎：`:domain:strategy` 纯 Kotlin。选股=均线突破（close > ma20×1.03 且 ma5 > ma20）、买入=回踩（close ≤ ma5×0.97 且仍在 ma20 上方）、卖出=以 20 日前收盘模拟成本触发止损 8% / 止盈 15%；打分=趋势 35 / 动量 25 / 量能 20 / 位置 20，各自归一后加权。
- 日线：`CachingKlineSource(腾讯 → 东财 兜底 → 旧缓存)`，90 根前复权日线，`files/market/kline.json` 缓存 6 小时，失败重试 1 次；两源列序不同，用 `KlineColumns` 抽象统一解析。
- 运行器：`Semaphore(6)` 并发，单只失败只计数不中断，`RunReport` 带入选数、耗时、失败数与首条失败原因；`limit` 钳在 10..200。
- 实测（A股前 100 只，默认规则）：入选 8、用时 10.8s、失败 4（新股日线不足 47/62）；榜首盛合晶微 +20.00%、得分 88，信号「均线突破·触发止盈」；MyPool 3 只第二次运行 0.5s（缓存命中）。

![个股详情（K 线 + 指标）](docs/preview-pick-detail.png)

![自选行情 K 线详情](docs/preview-quote-detail.png)

## 交易缓存与条件筛选速览（M6）

把日线从「每次现抓」变成「一次落盘、之后读盘」，并让策略能在缓存上做多条件取舍：

- 缓存结构：`files/market/bars/<code>.json` 一票一文件 + `index.json` 索引，原子写；磁盘不限只数（全池 5565 只都能留），内存只保留最近 300 只（`LinkedHashMap` LRU），统计走索引不遍历文件。
- 读取语义：`load(code, ttl=6h)` 命中即不再请求；`loadAny` 无视 TTL 直接读盘，供「仅缓存」模式与网络失败兜底。
- 仅缓存模式：选股页勾「仅缓存」后完全离线，未覆盖的票记「缓存未覆盖」；实测同一批 100 只从 2.8s 降到 **0.02s**，零网络请求且结果与在线跑完全一致。
- 条件筛选：策略页新增「条件筛选」分组，内置「成交额与量能」（`成交额下限(亿)=1`、`量比下限=1.0`，出厂不启用）；可选条件还有成交额上限、涨幅上下限、回撤上限、均线多头。全部条件与选股命中取交集，被淘汰的票在详情里红字给出理由（如「条件筛选未通过：量比 0.8 < 1.0」）。
- 数据修正：腾讯成交量带小数（旧解析返回 0）、科创板与北交所按「股」报量（按手折算会虚高 100 倍）。现按板块把量统一折成「手」，成交额按 `收盘 × 手 × 100` 估算。
- 缓存管理：管理中心新增「缓存」页签（我的 → 交易缓存），显示覆盖只数 / 最新交易日 / 占用空间 / 本次命中·未命中，可刷新统计与清空（二次确认）。

![首次补抓](docs/preview-m6-cache-run1.png)

![二次跑命中](docs/preview-m6-cache-run2.png)

![仅缓存离线跑](docs/preview-m6-offline.png)

![条件筛选策略](docs/preview-m6-strategy.png)

![缓存管理页](docs/preview-m6-cache-page.png)

## 股票池搜索与条件筛选速览（M7）

内置池退场，股票池变成「自己攒」的清单，入池前可以按条件挑：

- 出厂不再有「A股」「深圳交易所上市股票」两个池：`ManageDefaults.pools()` 返回空，旧档里的 `pool-all-a` / `pool-szse` 在 `merge()` 时一次性清掉，自建池原样保留。股票池页无池时只显示引导 + 「新建股票池」。
- 搜索添加：每行「搜索添加」打开全屏弹窗，条件是**名称/代码关键词 + 价格≥/≤ + 市值≥/≤（亿）+ 行业含**，多条件取交集，结果最多 200 行、按市值降序、行内勾选，底部「全选当前 / 清空 / 加入股票池」。新建池可以先留空代码，之后再慢慢加。
- 个股档案：价格、总市值、流通市值、二级行业来自东财 `ulist.np/get`（一次 100 只），落 `files/market/profiles.json`，30 分钟 TTL；全市场首次约 56 批（45s），二次打开 0 请求。
- 清单四级兜底：东财 `clist`（每页 3 次重试）→ 新浪行情中心 → 随包出厂的 `assets/universe_seed.json`（5219 只快照）→ 旧缓存 → 报错。实测东财该接口会直接断流，靠种子兜底仍能 1 秒内列出 5219 只。
- 顺带修掉：价格/市值两列在长数字时粘连（≥10000 亿改「万亿」显示）；选股页「运行策略」被 5 个 chip 挤出屏幕（工具条改两行）。

![搜索添加（种子兜底 + 档案缓存）](docs/preview-m7-add-seed.png)

![代码搜索](docs/preview-m7-add-code.png)

![名称搜索](docs/preview-m7-add-name.png)

![价格与行业条件](docs/preview-m7-add-industry.png)

![市值条件与空结果](docs/preview-m7-add-cap-empty.png)

![勾选后加入股票池](docs/preview-m7-add-done.png)

![无池空态](docs/preview-m7-empty-pool.png)

![两行工具条](docs/preview-m7-strategy-2row.png)

## 股票数据落本地数据库速览（M8）

股票池用到的档案和全 A 清单不再只是「过期就重抓的缓存」，而是落进 SQLite 当数据存着，需求时先查库：

- 本地库：`databases/stockpick.db`，两张表 —— `profiles`（代码/名称/价格/总市值/流通市值/二级行业/写入时间）、`universe`（代码/名称/写入时间）。5000+ 条整表落盘不到 1 秒，批量读按 500 只一批走 `WHERE symbol IN (…)`。
- 档案读取（`DbProfileSource`）：**库里有的永不联网**，只抓缺的那几只；30 分钟 TTL 整个撤掉，价格靠弹窗里「刷新档案」（`force`）更新。全 A 第二次打开就是 0 请求，新增几只入池只抓这几只。
- 清单读取（`PersistentUniverse`）：库非空直接返回（深市按 `.SZ` 现筛），空库才走网络，成功后整表覆盖；网络链仍是 东财 → 新浪 → 出厂种子。
- 旧数据不丢：M7 遗留的 `profiles.json` / `universe.json` 首次建库时导入一次并改名 `.migrated`；清单为空时灌随包的 5219 只种子，**全新安装第一次打开就能按条件搜**，不用等网络。
- 界面可核对：弹窗提示 `本地库 X 只 · 补抓 Y 只 · 档案时间 MM-dd HH:mm`，「这次到底联网没有」一眼能看出来。

![迁移后首开：本地库 5219、补抓 0](docs/preview-m8-db-migrated.png)

![飞行模式下仍列出 5219 只，零请求](docs/preview-m8-db-offline.png)

![刷新档案：强制联网补抓 5219 只](docs/preview-m8-db-refresh.png)

![再次打开：本地库命中、补抓 0](docs/preview-m8-db-reopen.png)

![全新安装：种子直接建库](docs/preview-m8-db-first.png)

## 定时同步与分时/北向明细速览（M9）

M8 解决了「有本地库」，M9 解决「库里的数据会不会过时、够不够看」。四类数据各自定新鲜度，只补缺的：

- 定时更新：WorkManager 每 **15 分钟**（系统下限）跑一次同步，冷启动额外补跑一次；缓存页有「立即同步」。同步范围 = 全部自建池 ∪ 持仓 ∪ 默认自选，去重后上限 300 只。
- 行情明细：档案从 6 列扩到 **19 列**，一次请求就带回今开/昨收/最高/最低/涨跌幅/成交量/成交额/换手率/振幅/PE/PB/量比，不额外发请求。新鲜度窗口 15 分钟，过期才重抓。
- 分时数据：每只票落最近一个交易日的 **241 个分钟点**（价格/均价/量/额），入库 `intraday` 表；盘中 60 秒 TTL，收盘后当天永久命中，跨交易日才重抓，只保留最近 5 天。详情页默认就是分时图（现价线 + 均价线 + 昨收虚线 + 量柱）。
- 北向资金：交易所 2024-08 起**已停止披露**实时净买入与每日个股持股，`kamt`、`RPT_MUTUAL_DEAL_HISTORY` 全部返回 0/null。M9 改用仍有效的**季度持股比例**，界面写成 `7.87% (2026-09-30)`，任何展示位都带报告期；市场级净买入标「已停披」，不用成交额顶替。
- 已有数据不重复请求：重复点同步的提示是 `档案补 0 只 · 分时命中 17/新抓 0 · 北向命中 16/新抓 1 · 失败 0`；查过但无持股的票写空报告期标记，下次连请求都不发。
- 库升级不丢数据：SQLite 从 v1 升到 v2，用 12 条 `ALTER TABLE ADD COLUMN` 保留 M8 的 5219 条档案（顺带修了一个真问题：老行新列为 0 会被当成「已有数据」，靠 `hasQuoteDetail` 判缺失补抓一次）。
- 离线可用：飞行模式下重启，持仓页点开茅台详情，分时图与全部明细照常渲染，零网络。

![详情默认分时：曲线 + 均价线 + 昨收虚线 + 量柱，右侧明细含换手率/振幅/PE/PB/北向（带报告期）](docs/preview-m9-detail-intraday.png)

![同弹窗切日 K：蜡烛 + MA5/20/60 + 成交量](docs/preview-m9-detail-dayk.png)

![缓存页：档案 5219 / 清单 5219 / 分时 17 只 / 北向 16 只 / 库体积 / 上次同步](docs/preview-m9-db-page.png)

![首次立即同步：分时 17 只、北向 16 只，库 0.8 MB → 1.2 MB](docs/preview-m9-sync-done.png)

![再次同步：档案补 0、分时命中 17/新抓 0，证明已有数据不重复请求](docs/preview-m9-sync-report.png)

![飞行模式下茅台详情：分时图与明细全部来自本地库](docs/preview-m9-offline.png)

## 热门短线策略拆分与回测速览（M10）

短线打法的骨架是「放量突破买、快打快跑卖、按突破强度排序」，拆成四张规则表，出厂即用（每类只启用一条）：

- 选股「放量突破」：10 日新高 + 突破幅度 0.5%、量能 ≥2 倍、涨幅 2%~9.5%、**收盘分位 ≥0.85**（这一条把长上影的假突破剔掉）。
- 买入「突破买入」：次日开盘入场，开盘高于信号收盘 5% 以上就放弃（追不进的不追）。
- 卖出「短线快打」：止盈 +5.5%、硬止损 -8%、持仓 3 日、**跌破 5 日线离场**（真正的控亏手段，11 月破线 10 笔平均 -4.2%，硬止损只被打到 3 次）。
- 打分「突破强度」：突破 30 / 量能爆发 35 / 动量 20 / 位置 15，老的四因子加权仍可选。

回测引擎与 App 共用同一套规则判定，逐 bar 推进、次日开盘成交、双边成本 0.25%、涨停与高开都判放弃。2026 年 11 月（1012 只样本、20 个交易日）实测：

| 口径 | 笔数 | 收益 ≥5% 占比 | 胜率 | 平均收益 |
| --- | --- | --- | --- | --- |
| 出厂参数 | 34 | **47.1%** | 61.8% | +0.70% |
| 去掉收盘分位 | 110 | 41.8% | 50.0% | -0.57% |
| 只留新高 + 涨幅区间 | 240 | 33.8% | 42.5% | -0.67% |
| 同参数跑 10 月（样本外） | 24 | 25.0% | 37.5% | -0.85% |

**「90% 的操作收益 ≥5%」做不到，原因在价格本身**：这 34 个信号入场后，5 个交易日内最高价摸到过 +5% 的只有 16 个（47.1%），放到 20 日也只有 17 个（50.0%）。任何止盈规则都超不过「曾经涨到过」的比例，要做到 90% 只能靠放大亏损、拉长持有，期望值会转负（止损放宽到 20% 时占比 51.5%、平均 -3.51%）。可行的目标：**≥5% 占比 45%~50%、胜率 ≥55%、平均每笔 ≥+0.5%**，并接受样本外月份会掉到 25% 上下。

三步复现：

```powershell
gradle :domain:strategy:backtest -PbacktestArgs="--start 2026-11-02 --end 2026-11-30"
gradle :domain:strategy:backtest -PbacktestArgs="--start 2026-10-01 --end 2026-10-31"
gradle :domain:strategy:backtest -PbacktestArgs="--grid --start 2026-11-02 --end 2026-11-30"
```

![选股策略：放量突破六参数启用，均线突破自动停用](docs/preview-m10-pick.png)

![买入「突破买入」与卖出「短线快打」](docs/preview-m10-buy-sell.png)

![打分策略：突破强度启用，四因子加权停用](docs/preview-m10-strategy.png)

![运行结果：规则文案与得分按突破/爆发展开](docs/preview-m10-run.png)

## 筛选三维度、池级本地数据与北向每日刷新速览（M11）

- **换手率 / PE / PB 可筛**：条件筛选新增 6 个边界（0 = 不启用），参数键中英别名都给（`turnover` / `peMax` / `pbMax` …）。`quoteCondition` 只在三维度真的用到时才批量读档案库，运行策略不会因此触发联网；档案缺字段时理由写「换手率缺失」，与「不满足」分开。
- **分时只同步「保留本地数据」的池**：`SyncScope.plan()` 把「抓哪些、清哪些」算成纯函数——保留池的代码去重截断为抓取清单，关闭池中不被任何保留池覆盖的代码进清理清单。实测关闭后分时 17 → 7 只，重新打开只抓 1 个池。
- **北向每天一轮**：新鲜度从「报告期」改成「`fetchedAt` 是否为今天（Asia/Shanghai）」，`meta.northbound_day` 记当日首轮；同一天再同步显示「今日已刷新」，不再重复请求。

![条件筛选参数框下方的键说明](docs/preview-m11-filter-hint.png)

![筛选摘要出现换手率≥5%/PE≤20/PB≤3](docs/preview-m11-filter-summary.png)

![详情底部给出三维度淘汰理由：换手率 0.5% < 5.0%；PE 22.0 > 20.0；PB 6.97 > 3.00](docs/preview-m11-filter-reason.png)

![池卡片「保留本地数据」开关：关闭后提示库里已有分时会被清掉](docs/preview-m11-pool-off.png)

![关闭池后同步：分时覆盖 17 → 7 只](docs/preview-m11-sync-purge.png)

![北向当日首次刷新：命中 0/新抓 17](docs/preview-m11-north-first.png)

![同日再同步：命中 16/新抓 1（今日已刷新）](docs/preview-m11-north-cached.png)
## 分时落库随池、多源兜底与策略扩窗速览（M12）

- **关池就是不落库**：`DbIntradaySource` 先算 `persist = keep(symbol)`，关掉的池既不读旧库（避免展示马上要被清掉的数据）、抓成功也不写库。实测：清掉茅台分时（库内 3856 行、茅台 0 行）→ 关池 → 打开详情，分时照常画出但库里仍是 0 行；开池再看，241 行写回。
- **日线源链**：`CachingKlineSource` 收一个源列表（腾讯 → 新浪 → 东财），命中即落盘，全失败才退回盘上旧数据，并按源统计命中/未命中。新浪需要 `Referer`，量按「股」报，解析时除以 100 转手。
- **回测扩到 29 个月**：腾讯 `fqkline` 一次可取 640 根，抓出 2024-04 ~ 2026-12、1012 只、633,982 行。原 `klines_2026.csv` 的 6~8 月其实因 62 根预热不可用，这是 M10 结论偏薄的原因。
- **策略重标**：新增量能上限（3~6 倍）与距 MA20 窗口（6~15%）、收盘价止损（盘中插针不扫损）、追高 0%、持有 30 日、不破线。29 个月 149 笔：**71.8% 的操作 ≥5%**、胜率 71.8%、平均 **+1.59%**（M10 的 11 月口径为 47.1% / +0.70%）。
- **90% 为什么达不到**：同一批 252 个信号里，入场后 20 日内最高价触及 +5% 的只有 177 个（70.2%）——价格没到过的部分，任何止盈规则都变不出收益。71.8% 已贴着这个上界（超出部分来自 20 日之后才止盈的单）。
- **一处口径修复**：回测的追高闸门原来读 `BacktestConfig.maxGapPct`（默认 5%），不是买入规则的 0%，导致 Kotlin 243 笔 vs Python 149 笔；改读 `rules.buy.maxGapPct` 后两侧完全一致。

![策略页：量能上限=6.0、距MA20下限=6、距MA20上限=15](docs/preview-m12-strategy.png)

![卖出策略：止盈+5.5%、止损-6%、持仓天数=30、跌破均线=0](docs/preview-m12-sell.png)

![运行摘要：量能3~6倍 · 涨幅3~7% · 距MA20 6~15% · 持有≤30日](docs/preview-m12-run.png)

![缓存页：源链「腾讯 → 新浪 → 东财」，分时 17 只、命中 10/未命中 0](docs/preview-m12-cache.png)

![关池后详情页仍显示完整分时，但库里没有该票数据](docs/preview-m12-detail-nopool.png)

![重新打开开关后再看，分时写回本地库](docs/preview-m12-detail-persist.png)

## 收益归因、亏单过滤与 1~4 日短线速览（M13）

- **赢单和亏单差在哪**：把 143 笔出厂交易拆开对比，差别最大的不是「涨得多不多」，而是**已经有几个连涨**（亏单 3.62 天 vs 赢单 2.94 天）和**开盘给不给折价**（亏单 −1.10% vs 赢单 −1.23%）。宽松样本（1864 笔）上放大到 `amount_yi` 71.07 vs 36.30、`ret5` 17.96 vs 21.79、`dist20` 18.88 vs 22.08——结论是「别追涨飞的、别在连涨尾部接」。
- **两条硬过滤**：选股加「连涨 ≤4 日」，买入加「次日必须低开 ≥1% 才买」（低开要求是放弃这一笔，不是延后买）。全窗 **51 笔 / 82.4% 的操作 ≥5% / 平均 +2.93% / 持有 3.6 日**（M12 是 149 笔 / 71.8% / +1.59%）。两条规则各自的贡献：不限低开 125 笔 75.2%、去连涨上限 64 笔 76.6%。
- **1~4 日短线**：新出厂第 10 条策略「1~4日短线」（止盈 2.5 / 止损 3 / 持有 4，默认停用）。同一批选股 **78.4% 的交易为正**、平均 +0.80%、平均持有 0.7 日。短线口径下「≥5% 占比」必然为 0——止盈位就在 2.5%，别拿这个指标考核短线。
- **评分公式一个数都没改**：改权重、改因子形状、加质量评分、800 组随机搜索，四次都出现「训练集升、验证集反转」。评分只做同屏排序，能不能进场交给硬过滤。
- **90% 仍不可达，且这次能说清为什么**：20 日内最高价触及 +5% 的信号占比 71.5%（全窗）/ 64.8%（2026 段）。82.4% 之所以能超过这个上界，是因为「低开才买」把入场价压到了当日更低的位置，而不是止盈调松了。

![策略页：放量突破尾部新增「连涨上限=4」](docs/preview-m13-pick.png)

![买入策略：方式=次日开盘、最大高开=0%、低开幅度=-1%](docs/preview-m13-buy.png)

![卖出策略：新增「1~4日短线」，参数 2.5/-3/4，默认停用](docs/preview-m13-sell.png)

![运行摘要：连涨≤4日 … 低开≥1%才买 … 止损6%/止盈5.5% 持有≤30](docs/preview-m13-run.png)

## 参数输入框与按策略并行提示速览（M14）

- **每个参数一个输入框**：原来是一个多行 `键=值` 文本框，现在按类别铺成 40 个字段（选股 12、筛选 13、打分 6、买入 5、卖出 4），左列是「键(单位) + 灰字说明」，右侧单行输入框；留空即不启用该条件，不会凭空写入空值。
- **历史别名自动归位**：真实档里 `turnover=5 / peMax=20 / pbMax=3`、自建策略的 `stop=-6 / take=10` 这些自由文本时代的键，打开弹窗即落到「换手率下限 / PE上限 / PB上限 / 止损 / 止盈」，保存后键名统一归一、值不变、判定结果不变——不会出现「同一个参数两个框」。
- **按策略并行提示**：引擎合并规则时每类只取第一条启用策略，所以以前只能看到合并后的一条结论。现在每条启用策略单独判一遍——选股说「量能 0.9 倍 < 3.0 倍」，打分说「动量6.8/位置12.0/突破0.0/爆发0.0 · 差 41.1 分到 60」，卖出说「成本 1700.00 · 止损 1598.00 · 止盈 1793.50 · 现价 1525.00(-10.3%)」。
- **两条卖出策略的差异终于看得见**：茅台上「短线快打」和自建「MySell」都触发止损，但止盈线分别是 1793.50 与 1870.00。
- **提示不参与判定**：只读同一份指标与规则，不改合并结论、评分与入选数；停用的策略不出现。

![策略参数编辑：每个参数一个输入框，带单位与说明](docs/preview-m14-params.png)

![条件筛选弹窗：换手率下限=5 来自别名 turnover，保存后键名归一](docs/preview-m14-filter.png)

![选股结果：第二行显示「策略 6 条 · 命中 2 条」](docs/preview-m14-run.png)

![详情页底部：6 条生效策略逐条结论与理由](docs/preview-m14-hints.png)

## 应用图标与通用安装包速览（M15）

- **图标手绘而非文生图**：深墨底 `#14171C` 上三根阶梯走高的红蜡烛（渐变 `#FF5B60 → #D3242A`、带上影线）+ 一条白折线收进实心三角箭头，直接对应「选股 → 走高」。试过 4 版文生图，模型对「白折线 + 箭头」的线宽与交点不可控，48px 下糊成方块，最终改成矢量坐标手绘。
- **三套图层齐全**：`mipmap-anydpi` 的 adaptive 图标（背景取 `@color`、前景 + monochrome），加 `mipmap-mdpi~xxxhdpi` 的 48/72/96/144/192 位图兜底老启动器；minSdk 26 下把目录从 `mipmap-anydpi-v26` 改回 `mipmap-anydpi`，去掉 lint 的冗余限定符告警。
- **安全圆内构图**：图形整体按 0.88 收到 66dp 安全圆里，圆形遮罩下柱体和箭头都完整；Android 13+ 主题图标开启时走 monochrome，由系统着色。
- **通用安装包**：`keystore/stockpick-release.jks`（RSA 4096 / PKCS12 / 30 年）签出 `dist/StockPick-1.0.0-release.apk`，7.83 MB，`versionCode 2` / `versionName 1.0.0` / minSdk 26 / targetSdk 35，v2 + v3 签名与 zipalign 均通过，Android 8.0 以上可直接安装。
- **实机已验证**：Android 15 模拟器卸载 debug 后装 release、启动进行情页正常，应用抽屉图标显示正常；验收后已把 debug 包与原数据（`manage.json`、`stockpick.db`）原样装回。

![图标方形圆角 1024 预览](docs/preview-m15-icon-1024.png)

![图标圆形遮罩 1024 预览](docs/preview-m15-icon-round-1024.png)

![应用抽屉实机截图：StockPick 深底红柱图标](docs/preview-m15-launcher.png)

![release 包启动后的行情页](docs/preview-m15-release-home.png)

## 股票池交互重整与覆盖升级速览（M16）

- **卡片只留一行数**：池卡片现在就是「池名 + 共 N 只 + 设置」，`builtIn` 后缀保留以区分内置池；「保留本地数据」开关从卡面移进设置弹窗，池多了也能一屏扫完。
- **设置弹窗收纳低频操作**：改名、编辑代码、保留本地数据 Switch、删除股票池都进弹窗；改名/编辑需要输入时先把设置弹窗关掉再开输入框，避免两个 `AlertDialog` 抢焦点。
- **点池名进池内页**：每行显示名称、代码、现价、涨跌幅与单只「移除」，工具条给「搜索添加」「清空」；报价每 15 秒一轮、只取前 200 只（页脚写明）。单只移除走新增的 `ManageRepository.removePoolSymbol`，只动一只。
- **多选添加的静默失败已修**：根因是写盘协程跑在弹窗自己的 `rememberCoroutineScope()` 上，点「加入」后 `onDismiss()` 立刻把协程取消——勾得越多越必然失败，且没有任何提示。现在作用域提升到管理页，成功提示「已加入 5 只（新增 4 只），池内共 14 只」，失败文案留在窗内、勾选不清空。
- **应用内覆盖升级**：新增 `:domain:update`（清单解析 + 版本裁决，纯 JVM，14 条单测），app 侧 `UpdateManager` 负责取清单、下载、摘要校验、包名/签名/版本三项体检，最后经 `FileProvider` 拉起系统安装器。「我的 → 软件升级」可填清单地址、检查更新、下载安装，也支持从本地文件安装。
- **覆盖安装保留配置**：签名一致时系统安装器的语义就是升级——实测 1.1.0 → 1.1.1，`firstInstallTime` 停在 18:10:23、`lastUpdateTime` 变 18:24:32，`manage.json`（2,671 B）与 `stockpick.db`（1,687,552 B）的时间戳和大小都没动，自选 10 只与贵州茅台持仓原样在。
- **代价与取舍**：为支持内网/本机 http 升级源，manifest 开了 `usesCleartextTraffic`（行情源仍走 https）；池内报价超出 200 只的只显示名称与代码。
- **质量门**：38 个测试类 / 289 条用例 0 失败，detekt 通过，lintRelease 0 errors / 5 warnings（存量）；交付包 `dist/StockPick-1.1.0-release.apk`（8,261,268 B / 7.88 MB）。

![池列表：卡片只剩池名与股票数](docs/preview-m16-pool-list.png)

![设置弹窗：改名、编辑代码、保留本地数据、删除](docs/preview-m16-pool-settings.png)

![池内股票管理页](docs/preview-m16-pool-detail.png)

![多选提交后的提示：已加入 5 只（新增 4 只），池内共 14 只](docs/preview-m16-add-new.png)

![升级页：发现新版本、下载与摘要校验](docs/preview-m16-update-downloaded.png)

![覆盖升级后首屏：版本 1.1.1，自选与持仓完整](docs/preview-m16-upgraded-home.png)

## 升级默认地址与启动静默检查速览（M17）

- **地址两层**：用户填在 SharedPreferences 的优先；没填过就用构建期内置的 `DEFAULT_MANIFEST_URL`（`gradle :app:assembleRelease -Pstockpick.updateManifestUrl=https://…/update.json`）。交付包不传这个参数，默认地址为空——装上去不填地址就完全不联网。
- **启动静默检查**：冷启动 `LaunchedEffect` 跑一次，节流规则抽成纯 JVM 的 `AutoCheckPolicy`：开关开着、有地址、距上次 ≥24 小时才发请求；时钟回拨按「已过期」处理，宁可多查一次也不会因为时间倒退永久不查。
- **三条克制**：只拉清单不下载、不弹窗（结果只落在「我的 → 软件升级」一行红字）、失败静默且不写检查时间（下次启动再试）。
- **升级页三处变化**：有默认地址时多一行「默认地址 …」+「恢复默认」；新增「启动时自动检查」开关与「上次检查：MM-dd HH:mm / 尚未检查」；手动点「检查更新」也会刷新节流时间。
- **实机证据**：演示包（默认地址指向本机源）首次冷启动时服务端日志出现 `GET /update.json 200`，进「我的」页显示红字「发现新版本 1.3.0 (6)，点开查看」；24 小时内再启动日志无新增；关掉开关后即使清空 `last_check_at` 也不请求，重新打开又恢复请求。
- **顺带修掉两个 M16 遗留**：`PackageInfo#getLongVersionCode` 需 API 28（minSdk 26，Android 8.x 会 `NoSuchMethodError`）已改为按版本分支；M16 报告里的「lint 0 errors」不成立，实为 3 个 `NewApi`，已修并在 M17 报告里更正。
- **质量门**：39 个测试类 / 296 条用例 0 失败，detekt 通过，lintRelease 0 errors / 6 warnings（均存量）；交付包 `dist/StockPick-1.2.0-release.apk`（8,262,240 B）。

![我的页：发现新版本提示（红字）](docs/preview-m17-profile-badge.png)

![升级页：默认地址回填与自动检查开关](docs/preview-m17-update-default.png)

![手动检查仍可用：发现新版本 1.3.0 (6)](docs/preview-m17-update-check.png)

![关闭自动检查后的开关状态](docs/preview-m17-autocheck-off.png)

![交付包（默认地址为空）的升级页](docs/preview-m17-release-update.png)

## 行情范围选择与界面紧凑速览（M18）

- **行情页可选范围**：顶部三个以上 chip——「全部A股」「默认自选」+ 每个股票池。以前只接一个池或内置 10 只，所以永远「显示不全」。
- **全部A股怎么刷**：报价接口单次上限 50 个代码，因此首屏铺 4 批（200 只），滚到列表底部附近自动补下一批；刷新周期 60s 且只刷已加载的前段。池范围一次全量、15s 刷新。分批窗口的纯计算抽到 `:domain:market` 的 `QuotePagingPolicy`，带 9 条单测。
- **选股页两行标签**：自绘 22dp 的 `CompactChip`（替代 32dp 的 Material `FilterChip`），池 chip 一行、数量档位与「运行」按钮一行，顶部从约 90dp 压到约 56dp。
- **选池即预览**：选中股票池后下方自动出现「池名 · 池内 N 只 · 上次 MM-dd HH:mm 入选 x/y」+ 前 8 只带现价与涨跌幅 + 「上次运行 x.xxxs ▸ 入选名单」。历史按池留存（`pool-runs.json`，最多 20 个池），换池会清空上一池结果再重载。
- **结果只看概况**：默认两行——「入选 N / M 只 + 用时 + ▾ 详情」与一行概况（池名·范围·缓存命中/补抓·较上次）；规则全文、数据口径、名单变化点开才出现，节省一屏。
- **管理中心同样收口**：数据源一行「名称 + 状态 + 开关 + ▾ 详情」，策略卡一行「开关 + ▾ 参数 · 摘要」，缓存统计压成 20dp 一行的紧凑行、长口径收进「▾ 说明」。
- **顺带修两处**：「我的 → 最近运行」改为每次进入重读（此前启动读一次，跑完仍显示「还没有运行记录」）；行情与选股的空态、失败态都给了可操作文案与重试入口。
- **质量门**：40 个测试类 / 305 条用例 0 失败，detekt 0 issues，lintRelease 0 errors / 6 warnings（均存量）；交付包 `dist/StockPick-1.3.0-release.apk`（8,311,392 B），1.2.0 覆盖升级后配置与数据库完整。

![行情页：全部A股范围，首屏 200 只](docs/preview-m18-quotes-all.png)

![行情页：切到自建池 MyPool，10 只带持仓标记](docs/preview-m18-quotes-pool.png)

![选股页：池 chip 与数量档位两行，选池即预览](docs/preview-m18-strategy-pool.png)

![运行结果：默认只显示概况与一行口径](docs/preview-m18-strategy-run.png)

![点「详情」展开规则与数据口径](docs/preview-m18-strategy-details.png)

![管理中心·数据源：一屏五个源，详情收起](docs/preview-m18-manage-source.png)

![管理中心·策略：分类行 + 参数摘要](docs/preview-m18-manage-strategy.png)

![管理中心·缓存：统计压缩成紧凑行](docs/preview-m18-manage-cache.png)

![我的页：最近运行随最新一次运行刷新](docs/preview-m18-profile-lastrun.png)


## 全池选股与逐票快照速览（M20）

- **一次跑完所有池**：选股页顶部 chip 首枚是「所有股票池 N」（只在有自建池时出现），默认选中；合并口径只取自建池股票并去重，不把内置全市场池卷进来（要全市场仍走「单池 + 全池」档位）。池头改读当前范围名，显示「所有股票池（2 个池） · 池内 11 只 · 上次 12-24 23:40 入选 0/11」。
- **逐票结论落盘**：新增 `files/strategy/symbol-results.json`，一只票一条（代码/名称/运行时间/所属范围/得分/是否入选/现价涨幅/命中信号/筛选说明/命中提示/持仓成本与盈亏），按运行时间倒序最多留 2000 只，原子写、坏文件按无历史处理。跑「所有股票池」与跑单池的记录各自独立，互不覆盖。
- **两页默认回显**：选股页每行副标题「上次 MM-dd HH:mm」+ 得分/信号；行情页每行副标题「MM-dd HH:mm N分」，持仓股仍优先显示「持 @成本 ±%」。杀进程重启、覆盖升级后都直接从磁盘重读，不用再跑一次。
- **只有快照也能看明细**：本轮没跑但库里有快照时，点行弹出轻量明细（运行时间与范围、得分与结论、当时报价、持仓、命中信号、筛选说明、命中提示），并注明「重新点运行可看完整评分构成与 K 线」。
- **指数条单行化**：上证/深成/创业板三列等宽、每列「名称 点位 涨跌幅」严格一行，5 位数点位（如深成 10478.06）不再折行把整条撑高；取不到报价时显示 `--`，条高不变。
- **质量门**：40 个测试类 / 310 条用例 0 失败，detekt 0 issues，lintRelease 0 errors / 6 warnings（均存量）；交付包 `dist/StockPick-1.5.0-release.apk`（8,327,776 B），1.4.0 覆盖升级后股票池、持仓与历史快照完整。

![选股页：「所有股票池」合并 11 只并逐票给分](docs/preview-m20-strategy-allpools.png)

![杀进程重启后：仍显示上次运行时间与各票得分](docs/preview-m20-strategy-restart.png)

![行情页：每行副标题为上次策略摘要，顶部指数条单行](docs/preview-m20-quotes-snap.png)

![只有快照时的轻量明细弹窗](docs/preview-m20-snapshot-detail.png)


## 尾盘战法速览（M21）

- **三段策略各自成型**：选股（涨幅 2~5%、换手 4~12%、量比 ≥1、流通市值 30~300 亿、近 10 日有涨停、均价线上方 ≥50%、距高点回撤 ≤3%、成交额 ≥1 亿）→ 买入打分（分时强度 30 / 量能 25 / 动量 25 / 市值 20，可买线 60）→ 次日处置（缩量涨停可持有 / 高开先走一半 / 止盈 2.5% / 低开走弱 / 跌破止损 2%，其余 10:00 前处理完）。
- **买入按 14:35~14:55 分三笔**：首笔 40%，其余均分；追高上限 1%、成交额复核 1 亿，末笔留 3 分钟余量——对应用户口径「避免最后几分钟急拉」。
- **到点自动跑**：两条唯一排队的 `OneTimeWorkRequest`（扫描 14:30 / 处置次日 09:30），跑完自续期到下一交易日，关掉开关即撤销；不用周期任务，因为周期最短 15 分钟且不准点。
- **结果弹通知，点通知回本页**：通道「尾盘战法提示」，扫描通知给「入选 N 只 / 没有可买的票」+ 逐票摘要，处置通知给「名称 成本 → 现价 · 动作」；Android 13+ 首次进页面申请通知权限，未授权时页面上有提示。
- **参数全是输入框**：选股/评分/买入/卖出四组折叠，字段「左标签 + 右输入框」行高 34dp，一屏 11 个字段，改完点「保存参数」落 `files/tail/tail-config.json`；扫描结果落 `files/tail/tail-picks.json`（含今开，供次日高开/低开判定）。
- **质量门**：43 个测试类 / 343 条用例 0 失败（尾盘 33 条），detekt 0 issues，lintRelease 0 errors；交付包 `dist/StockPick-1.6.0-release.apk`（8,410,342 B），1.5.0 覆盖升级后股票池、持仓、历史快照与尾盘批次完整。

![尾盘页：范围、定时、四组参数与上次扫描结论](docs/preview-m21-tail-page.png)

![选股组展开：左标签 + 右输入框，一屏 11 个字段](docs/preview-m21-tail-params.png)

![逐票展开：四段得分与八条判定理由](docs/preview-m21-tail-detail.png)

![通知栏：尾盘扫描结论与次日处置建议](docs/preview-m21-tail-notify.png)


## 界面一致性与紧凑度速览（M22）

- **指数条不再怕系统字体**：`IndexBar` 内把字体缩放钉在 `1.0`（`CompositionLocalProvider(LocalDensity …)`），字号收紧到 9/11/8、列间只留 2dp；系统字体调到 1.3 时仍是 `上证 3583.72 +0.14% 深成 10478.06 +0.39% 创业板 2238.04 +0.48%` 一整行，点位不再被裁成 `10478.`。
- **选股页状态上移到 Activity**：`StrategyUiState` 从页面内部的 `remember` 提到 `MainActivity`，只在启动时 `load()` 一次。运行完切行情页再切回来，概况、逐票得分、信号、明细全都还在，页面不重跑（实测两次截图 SHA-256 相同）。
- **两页口径一致**：运行结束 `SymbolResultStore.merge` 写盘，行情页进入时重读，副标题 `12-25 00:55 24分` 与选股页的 24 分逐只对齐。
- **概览列压成一行**：行高 40dp → 36dp（`heightIn(min=36)`）、名称/副标题显式 `lineHeight` 14/11；右侧从上下两行改成单行 `未入选·量比0.9<1.0`、`未入选·触发止盈`，原因自收口只留第一条条件，完整八条仍点行进明细。
- **数字列钉缩放**：现价/涨幅/得分/信号同样钉 `1.0`，系统字体 1.3 时 `1526.75`、`104.27` 照样完整；名称列仍跟随系统设置。
- **质量门**：43 个测试类 / 343 条用例 0 失败，detekt 0 issues，lintRelease 0 errors；交付包 `dist/StockPick-1.6.1-release.apk`（8,410,339 B），1.6.0 覆盖升级后股票池、持仓、历史快照与尾盘批次完整。

![选股页：行高 36dp，右侧概览单行「未入选·量比0.9<1.0」](docs/preview-m22-select-run.png)

![行情页：逐票副标题为同一次运行的时间与得分，与选股页一致](docs/preview-m22-market.png)

![系统字体 1.3：指数条仍单行，表格数字不被裁](docs/preview-m22-font13.png)


## 指数条双行与逐票明细速览（M23）

- **指数条改两行三列**：第一行只放 `上证 / 深成 / 创业板`（三个 `weight(1f)` 居中、单行），第二行放 `3557.74 -0.72%` 这类点位+涨跌幅（同样三等分、单行、`Clip` 兜底）。两行合计比旧单行只高一行小字，点位与百分比不再抢同一列宽，`10310.05 -1.60%` 能完整显示。
- **逐票快照扩容并落盘**：`symbol-results.json` 每票新增 `metrics`（13 个指标：MA5/20/60、量比、60 日位置、5 日动量、趋势、成交额、回撤、前高、20 日均量、收盘位置、收盘价）与 `hints`（生效策略的逐条判定，带命中标记）。旧文件只有信号文案时按「命中」兼容读入。
- **行情页每票三行、点开看全量**：行内是「名称 / `12-25 20:39 29分 未选` / `量比0.9 · 距高4.6%`」；弹窗里依次给出综合得分、结论、持仓、MA5/MA20/MA60/5 日动量/60 日位置/60 日回撤、命中信号、筛选说明、**生效策略逐条判定（命中 X / 共 Y，✔/✘ 逐条）**。重启进程后内容仍在，不需重跑策略。
- **搜索添加不再卡 200**：候选上限 200→1000，「全选当前」跟着放开；弹窗高度收到 0.94 屏并加 `windowInsetsPadding(navigationBars)`，页脚按钮离开手势导航热区（此前 y≈2283 的点击被系统吞掉）；加入结果改为「已选 N 只：新增 M 只，池内共 T 只；跳过 K 个无法识别的代码（样例…）」。
- **行距收紧到自然行高**：主题层用 `LocalTextStyle` 提供 `CompactTextStyle`（不钉 `lineHeight`），二级文字两行时不再继承 `bodyLarge` 的 24sp 行高；行情行、我的页条目明显变紧。
- **质量门**：43 个测试类 / 343 条用例 0 失败，detekt 0 issues（本轮 9 条 weighted issue 全部按拆函数/提常量/带理由 suppress 消解），lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.6.2-release.apk`（8,426,730 B），1.6.1 覆盖升级后股票池、持仓、快照与策略参数完整。

![指数条两行三列：第一行交易所名称，第二行点位与涨跌幅三列均分](docs/preview-m23-index.png)

![行情页：每票三行摘要，时间与得分来自同一次运行](docs/preview-m23-market.png)

![点开明细：得分、均线、动量、位置、回撤与逐条策略判定](docs/preview-m23-detail.png)

![搜索添加：命中 1000 只、全选 1000 只，页脚按钮避开手势热区](docs/preview-m23-add.png)

![选股页：全池运行 11 只，得分与行情页逐只一致](docs/preview-m23-select-run.png)


## 尾盘并入策略与逐策略判定速览（M24）

- **尾盘不再是一页，而是一套策略**：底部 tab 回到四项（行情 / 选股 / 持仓 / 我的）。选股页工具条第二行是「策略 综合选股 / 尾盘战法」，切到尾盘后第三行变成「定时 14:30 · 仅缓存 · 参数 · 运行」，运行结果、逐票明细、参数与定时全在这一页完成。
- **范围跟着池走**：手动运行按选股页当前选中的池扫（`TailScreenModel.scanIn(poolId, offline)`），定时任务仍按配置里保存的范围跑，两者不再互相干扰。
- **通知直达**：尾盘定时扫描的通知点开 → 选股页 + 自动切到尾盘模式（`openTail` 消费时 `page = STRATEGY_PAGE` 且 `selectMode(TAIL)`），不再指向已删除的尾盘 tab。
- **详情按类别分组**：`ui/HintGrouping.kt` 把生效策略的逐条判定按 选股→筛选→打分→买入→卖出 固定顺序归组，组标题形如「卖出 · 2 条启用 · 采用「短线快打」」，组内逐条 `✔/✘ 名称 + 结论 + 明细`；单条类别不显示「采用」，未命中明细用淡红。
- **两处同口径**：个股面板（实时 `StockHintSection`）与落盘快照（后来的 `SnapshotStockDialog`）都走同一个 `groupHints`，选股页与行情页看到的分组、条数、结论一致。
- **质量门**：43 个测试类 / 343 条用例 0 失败，detekt 0 issues（本轮 8 条 weighted issue 全部按拆函数/拆文件/长行拆分/带理由 suppress 消解），lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.7.0-release.apk`（8,426,720 B），1.6.2 覆盖升级后股票池、持仓、逐票快照与尾盘配置完整。

![行情页：底部只剩四个 tab，指数两行三列、逐票三行摘要](docs/preview-m24-market.png)

![选股页：池 chips 下方新增「策略 综合选股 | 尾盘战法」](docs/preview-m24-strategy.png)

![尾盘战法模式：定时、参数入口与上次扫描的逐票结论](docs/preview-m24-tail-mode.png)

![尾盘仅缓存运行完成：11 只、0.1 秒、可买 0 / 观察 0 / 淘汰 11](docs/preview-m24-tail-run.png)

![尾盘逐票明细：事实、四维得分与八条判定理由](docs/preview-m24-tail-detail.png)

![参数与定时：定时开关、下次扫描/处置时点、四组折叠参数](docs/preview-m24-tail-settings.png)

![详情按类分组：卖出 · 2 条启用 · 采用「短线快打」，逐条 ✔/✘](docs/preview-m24-group.png)

![行情页个股面板：同一套分组（生效策略逐条判定 6 条 · 命中 0 条）](docs/preview-m24-market-detail.png)

## 池绑定策略与历史回测速览（M25）

- **点票只有一个面板**：选股页「本次运行结果」与「只有上次快照」两条入口合并到同一个 `StockDetailDialog`——上半部分是股票本身（分时、日周月 K、13 项指标），下半部分是得分、信号与逐条判定；新增 `strategy/SnapshotStockDialog.kt` 把快照转成面板数据，并在判定区上方写一行灰字「上次运行 12-25 21:40 · 所有股票池」，M4 起的纯文本 `SnapshotDialog` 下线。
- **池可以绑策略**：`StockPool.strategyIds`（上限 8 条，空列表 = 跟随全局）；`StrategyRulesBuilder.effective()` 的口径是「绑定的策略在该池强制视为启用，同类未绑的在该池完全不参与」，引擎「每类取第一条」的合并规则不变；老数据无该键即跟随全局，不需要迁移。
- **按池差异运行**：`StrategyRunner.run()` 改为 `planBatches` → 逐批 `analyzeAll` → 合并结果与分池结论。范围选「所有股票池」时一池一批、各用各的规则与逐条 specs，`limit` 作为总量预算按池顺序累减，进度跨池累计；详情区给出「按池绑定分别运行：MyPool（绑定 2 条）· TechPool（跟随全局）」与逐池入选/分析数。
- **池内真实历史回测**：复用 M10 的 `BacktestEngine`，参数与 App 内选股同源（同 `StrategyRulesBuilder`、同 `BacktestConfig` 口径）。难点在日线根数：常规缓存只有 90 根，而回测要 `62 + 窗口 + 2`，因此 `PoolBacktester` 按需强制补抓到 260 根（缓存对选股只有好处）；窗口取所有样本日期的**并集**最后 N 段，停牌/次新不会把窗口算短；结论按池落 `files/backtest/pool-backtest.json`（每池一次、最多 30 池，只存摘要）。
- **实测（MyPool 10 只 · 60 个交易日）**：181 笔交易，胜率 65%，≥5% 占 59%，平均 +1.44%，平均持有 15.9 日，出场分布 止盈 107 / 数据截断 38 / 止损 35 / 到期 1；同一池换「放量突破」跑 90 天为 0 笔（3 倍量能 + 涨幅 3~7% 对银行股过严），换「均线突破」即出 181 笔——绑定切换确实作用于回测。
- **质量门**：43 个测试类 / 348 条用例 0 失败，detekt 0 issues，lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.8.0-release.apk`（8,459,497 B），1.7.0 覆盖升级后股票池、绑定、持仓与逐票快照完整。

![股票池列表：MyPool 共 10 只 · 绑定 2 条，TechPool 跟随全局](docs/preview-m25-pools.png)

![池设置弹窗：改名 / 编辑代码 / 策略绑定 / 保留本地数据 / 删除](docs/preview-m25-poolsettings.png)

![绑定弹窗：五类逐条勾选，已选 2 / 8 条，勾中项标「本池启用」](docs/preview-m25-binding.png)

![所有股票池差异运行：按池绑定分别运行，分池给出入选/分析数](docs/preview-m25-groups.png)

![选股页点票：统一股票面板 + 生效策略逐条判定](docs/preview-m25-stock.png)

![只有上次快照时：同一面板 + 「上次运行 时间 · 池名」灰字](docs/preview-m25-snapshot.png)

![池内页：共 10 只 · 回测 181 笔 · 胜率 65% · ≥5% 59%](docs/preview-m25-pooldetail.png)

![池内回测：60 个交易日、10 只样本、181 笔、出场分布](docs/preview-m25-backtest.png)


## 尾盘归位与三页尺寸重排速览（M26）

- **尾盘进策略管理**：管理中心 ▸ 策略页在选股/条件筛选/打分/买入/卖出五类之后新增「尾盘战法 · 独立战法」卡片（`app/.../tail/TailManageCard.kt`）。卡片自带定时开关、扫描/次日处置时点、上次扫描摘要、`参数与定时` 弹窗入口和 `去选股页运行 ›` 跳转；**运行入口仍在选股页**（那里有池选择、批量与进度条），两处共用同一份 `files/tail/tail-config.json`。
- **为什么尾盘不拆进五类**：`StrategyRulesBuilder.from()` 的合并口径是「每类取第一条启用项」，五类是同一时点的一套口径；尾盘是另一套时间窗（14:30 扫描 / 14:35~14:55 买入 / 次日 9:30~10:00 处置），塞进任何一类都会污染盘中结果。要让两套共存得给引擎加"按时点分组"的第二维，代价远大于收益。
- **定时范围终于可改**：`TailScreenModel.setScope()` 早在 M21 就有，但界面上没有任何入口，范围只能读不能改。本轮把它做成卡片上的一行 chip（`所有股票池` + 各池），点一下即落盘并重排 `TailScheduler`，回执「已保存，定时生效」直接显示在卡片里；定时范围与选股页手动运行的范围互不改写。
- **指数条放大**：名称 9→11sp、点位 11→14sp、涨跌幅 8→11sp，列间隙 2→3、竖向内边距 4→5。上限按最坏串算：`10310.05`（8 字符 14sp）+ `-1.60%`（6 字符 11sp）在三列各约 116dp 的预算内仍单行，实机三列横向范围 17~365 / 365~714 / 714~1063，等宽无错行。
- **行情页**：`CompactChip` 全局 11sp/3dp → 13sp/5dp（高约 28dp）；`ScopeBar` 补 8dp 上留白，不再贴着卡片上边线；标题 15sp、表头 12sp、副行 11sp，列表行 48→52dp。
- **选股页**：工具条三行统一 8dp 行距，chip 28dp 与运行按钮 34dp 只差 6dp（原来 22 / 30 / 34dp 三种高度参差）；池表 36→52dp，名称 14sp、现价 15sp、信号 10sp，列权重按"1531.49 这类 7 字符现价"和"未入选·触发止损 这类 8 字信号"反推为 `1.35 / 1.15 / 0.75 / 1.6`；池头由一行改两行，`所有股票池（2 个池）` 与 `池内 11 只 · 上次 12-25 21:40 入选 0/11` 都不再被截断。
- **质量门**：43 个测试类 / 348 条用例 0 失败，detekt 0 issues，lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.9.0-release.apk`（8,475,886 B），1.8.0 覆盖升级后股票池、策略、持仓与逐票快照完整。

![策略管理页：五类之后新增「尾盘战法 · 独立战法」分组](docs/preview-m26-manage.png)

![尾盘卡片：定时开关、扫描/处置时点、定时范围 chip、上次扫描与两个动作](docs/preview-m26-tailcard.png)

![尾盘战法设置：定时开关 + 四组参数各带「调整」+ 保存参数](docs/preview-m26-tailparams.png)

![从「去选股页运行」直达选股页尾盘模式，保留上次扫描的逐票结论](docs/preview-m26-tailrun.png)

![行情页：指数条放大仍单行、选池条与上边框留白、行高 52dp](docs/preview-m26-market.png)

![选股页：工具条等高、池表 52dp、池头两行、1531.49 完整](docs/preview-m26-strategy.png)


## 小字得分与尾盘独立条目速览（M27）

- **得分进名称行**：`ui/QuoteRows.kt` 删掉 `verdictLine()`，名称行改成 `名称（weight 1f，单行省略）+ 持标 + ScoreBadge`；`ScoreBadge` 11sp，入选取强调色并带 `★`（如 `★46分`），未入选只有灰数字。行情页每只票从"三行"回到"两行"，运行时间搬进股票弹窗的 `上次运行 MM-dd HH:mm · 池名`。
- **尾盘成为真条目**：`StrategyCategory` 新增 `TAIL`，`ManageDefaults` 新增 `stg-tail` 出厂条目（`enabled = true`、`builtIn`、`params` 为空）。`merge()` 按 id 缺失补齐，所以 1.9.0 老档升上来策略条数自动 11 → 12，「我的」页统计同步。
- **为什么必须是真条目**：`StockPool.strategyIds` 是任意字符串集合，塞一个不存在的 id 会让 `StrategyRulesBuilder.effective()` 过滤后返回空清单，把该池的五类规则一起清空。做成真条目后 `merge()` 能补种，`effective()` 也能安全地把尾盘只当"启用的独立战法"处理。
- **五类归属不被尾盘污染**：`StrategyCategory` 加 `val inCombined get() = this != TAIL`；`effective()` 只取 `strategyIds` 里属于五类的项，为空则跟随全局；尾盘条目只为文案计数，不参与五类判定。`StrategyParamSchema.fields(TAIL)` 返回空表，尾盘参数与定时仍在 `files/tail/tail-config.json`。
- **绑定语义**：池里勾「尾盘战法」= 该池参与尾盘扫描，不改变五类归属；「所有股票池」定时范围 = 绑了尾盘的池 + 未绑定任何策略的池，只绑五类的池不参与尾盘。
- **卡片闭环**：`TailManageCard` 重写为「两个开关（启用 / 定时，定时用淡色轨道区分）→ 三行摘要（时点·范围·扫描点 / 绑定情况 / 上次扫描）→ 定时范围 chips → 参数与定时 / 立即扫描 / 查看结果 › → 回执与口径说明」；`查看结果` 弹窗内复用 `TailPanel(showSettingsAction = false)`，逐票给得分与淘汰首因。
- **停用即全停**：`TailRunner.scan()` 与 `TailScanWorker` 都先校验启用状态；停用只 reschedule 不发通知，手动点「立即扫描」给引导文案，不进运行态。
- **选股页只跑五类**：删掉 `StrategyMode`、`ModeChips`、`TailControls` 与 `StrategyUiState.tail` 一整套状态，工具条由三行变两行，池表上移约 34dp。
- **质量门**：43 个测试类 / 350 条用例 0 失败，detekt 0 issues，lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.10.0-release.apk`（8,475,895 B，versionCode 15 / 1.10.0），1.9.0 覆盖升级后股票池、策略（含 stg-tail）、持仓、逐票快照与尾盘配置完整。

![行情页：得分压进名称行右侧 11sp 小字，入选带 ★，原来那行结论消失](docs/preview-m27-market.png)

![策略页底部：尾盘战法作为独立条目，启用开关 + 定时开 + 绑定 + 定时范围 + 三个动作](docs/preview-m27-tailcard.png)

![尾盘扫描结果：逐票得分 + 淘汰首因（涨幅 / 换手未达区间）](docs/preview-m27-tailresult.png)

![选股页：顶部只剩池 chips、工具条与池表，策略分类按钮行已删除](docs/preview-m27-strategy.png)


## 尾盘范围与通知直达速览（M28）

- **范围口径改成字面意思**：`domain/manage/model/TailScope.kt` 新增 `tailScopePools()`，只留 `PoolKind.CUSTOM`。「所有股票池」= 全部自建池并集，不再出现「（参与 1/2 个池）」。实测同一份配置在 1.10.0 上「分析 1 只」，1.10.1 上「分析 11 只」。
- **为什么旧口径是隐式开关**：M24 起 `tailPools()` 用 `strategyIds` 过滤，只绑盘中五类的池被静默排除。用户看到 2 个池只扫 1 个，且绑定弹窗只写「勾了表示参与」，没写「不勾就不扫」——一个开关藏在另一个语义里。
- **绑定降级为标记**：勾「尾盘战法」只表示「这个池也想按尾盘口径看」，不改变五类归属、不收窄扫描范围；卡片第二行写明「绑定 1 个池：MyPool · 不缩小扫描范围」，未绑定时写「定时范围仍是全部 N 个自选池」，页脚写「默认扫描全部自选池」。要只扫一个池，用「定时范围」chip。
- **范围只剩一处定义**：`TailConfig.poolId` + chip 决定扫谁；`mergedPool()` 删掉 `snapshot` 参数与「参与 x/y」分支，名字固定「所有股票池」。
- **通知直达结果**：`TailNotifier` 的 PendingIntent 现在同时放 `open_tail` 与 `open_tail_result`，经 `MainActivity.openTailResult` → `ManagerRoute(openTailResults, onTailResultsShown)` → `StrategyTab` → `TailManageSection(openResults)` 五段下传；卡片里的 `LaunchedEffect` 先 `model.load()` 读盘上批次再弹窗，弹完立刻回调清标记，所以切页签不会二次弹。
- **为什么不把标记留在 Activity**：弹窗状态是卡片的局部 `remember`，Activity 只负责"要不要弹一次"这一件事；清标记不影响已打开的弹窗。
- **质量门**：44 个测试集 / 354 条用例 0 失败，detekt 0 issues，lintRelease 0 error / 6 warning；交付包 `dist/StockPick-1.10.1-release.apk`（8,475,887 B，versionCode 16 / 1.10.1），1.10.0 覆盖升级后池、策略、持仓、快照与尾盘配置全部保留。

![尾盘卡片：范围只剩「所有股票池」，绑定行说明不缩小范围，摘要「分析 11 只」](docs/preview-m28-tailcard.png)

![通知点开直达的结果弹窗：一次到「策略页 + 逐票结论」两个状态](docs/preview-m28-result.png)

![绑定态：勾了 MyPool 仍写「所有股票池」，第二行「不缩小扫描范围」](docs/preview-m28-binding.png)


## 个股专属策略与四只票模式策略速览（M35）

- **策略多了「适用股票」**：编辑弹窗新增「适用股票（留空 = 全部）」，输入 `002281.SZ` 这类代码即可把这条策略限定给某只票。命中专属条目时，**同类全局条目对该股让位**（替换而非叠加），卡片第二行显示「适用 002281.SZ · 同类全局对它让位」。
- **两层各自替换、互不叠加**：池绑定（M25）决定这个池跑哪几条，策略级范围（M35）在已生效的同类里再按股票替换。实测 MyPool 绑了「均线突破」→ 池内个股走均线突破；光迅在 TechPool（跟随全局）→ 走自己的专属条目。
- **入参清洗**：`^\d{6}\.(SH|SZ|BJ)$`、大写去重、全角逗号/分号/空格都当分隔符、上限 200 条；老档缺 `symbols` 按空处理（等价全局），策略内容与历史运行快照不丢。
- **四只票的模式策略是回测挖出来的，不是拍出来的**：先按年分段抓 5 年前复权日线（腾讯 `fqkline` 单次上限 640 根）+ 新浪沪深300，再用「A 段挑条件 / B 段复筛 / C 段只检验」三段法做特征提取，最后套进 App 真实规则（站上 MA20 且 MA5 > MA20）复核。

| 股票 | 条件（App 字段口径） | 样本外 C 段（2025-01~2026-12） | 出厂 |
| --- | --- | --- | --- |
| 002281 光迅科技 | 大盘距 MA20 ≥ 2.33 | 56 笔 / 64.3% / **+0.87%** / ≥5% 64% | 启用 |
| 600498 烽火通信 | 距 MA20 ≥ 6.13、涨幅 ≤ 1.17 | 54 笔 / 57.4% / -0.29% | 停用 |
| 600036 招商银行 | 量能 0.91~1.01、涨幅 -1.48~0.34 | 20 笔 / 60.0% / +0.66% / ≥5% 10% | 停用 |
| 002268 电科网安 | 大盘距 MA20 ≥ 2.33、涨幅 ≤ 0.53 | 18 笔 / 33.3% / -2.29% | 停用（名称标「样本外失效」） |

- **只启用一只的理由**：光迅与电科条件几乎相同（都是「沪深300 距 MA20 ≥ 2.33」），前两段都赚、第三段一正一负 —— 挖到的是「市场状态型」规律而非个股 alpha。招行样本外为正但 ≥5% 只占 10%。另三条不是删掉，而是带名字留档、可随时开。
- **质量门**：49 测试集 / 377 条 0 失败，detekt 0 issues，lint 0 error / 6 warning；包 `dist/StockPick-1.0.3-Beta.apk`（8,508,657 B，versionCode 23），1.0.2-Beta 覆盖升级后 2 池 / 11 只 / 20 条策略 / 持仓 1 全部保留。

![策略管理页：四条个股专属选股策略，各带「适用 00xxxx · 同类全局对它让位」](docs/preview-m35-strategy.png)

![光迅科技弹窗：选股分组只列专属策略并给出真实失败原因](docs/preview-m35-pick-detail.png)

![选股页运行后逐票结果与运行时间](docs/preview-m35-pick.png)

![升级页：当前版本 V1.0 Beta3 (build 23)](docs/preview-m35-version.png)


## 策略条目行高与开关（M32）

- **行高 42→52dp**：一行只装三项后如果还沿用 42dp，白卡片会挤成"表格线"，读起来比两行版更累。现在每行 `heightIn(min = 52.dp)`，与行情列表同一把尺子。
- **开关视觉 0.82**：`graphicsLayer` 只缩绘制、不动布局，触控区域仍是原来那 52×32——看得见的小开关，点起来还是原来的大小。
- **左右内边距 12dp**：比 M31 的 10/10 各多 2dp，配合更高的行，卡片不再显得横向贴着字。
- **质量门**：44 测试集 / 354 条 0 失败，detekt 0 issues（首轮 `LongMethod 47/40`，抽出 `StrategySwitch` 后归零），lint 0 error / 6 warning；包 `dist/StockPick-1.0.0-release.apk`（8,475,881 B，versionCode 20 / 1.0.0），1.10.4 覆盖升级后 2 池 / 11 只 / 12 条策略 / 持仓 1 全部保留。

![策略列表：条目行高 52dp、开关缩到 0.82，一屏仍能看到四类条目](docs/preview-m32-strategy.png)


## 策略卡片速览（M31）

- **一行一条**：策略卡片只剩「名称 + 启用/停用 + 开关」。原来第二行的 `▾ 参数` 折叠入口、「编辑」「删除」按钮和参数摘要全部取消——一屏从"两个类别块"变成"五类都看得见"。
- **点名称即编辑**：整段名称区（到「启用」文字之前）都是热区，上下各留 8dp 撑到约 42dp。点开关只切启用态，不会误开弹窗。
- **删除挪进弹窗**：自定义策略的编辑弹窗底部有一行红色「删除这条策略」，点了先关弹窗再弹二次确认（带策略名与类别）；内置策略不出现这一行。
- **排列**：类别内条目之间 4dp 缝（原来白卡贴白卡），类别块之间 6dp 不变；名称左边缘统一、开关右边缘统一，卡片右边留 10dp——首版留 6dp 时开关轨道贴到了卡片圆角上。
- **质量门**：44 测试集 / 354 条 0 失败，detekt 0 issues，lint 0 error / 6 warning；包 `dist/StockPick-1.10.4-release.apk`（8,475,883 B，versionCode 19 / 1.10.4），1.10.3 覆盖升级后 2 池 / 11 只 / 12 条策略 / 持仓 1 全部保留。

![策略列表：一行一条，四类条目加第五类块头同屏可见](docs/preview-m31-strategy-list.png)

![内置策略：点名称进「编辑选股策略」，底部无删除](docs/preview-m31-edit-builtin.png)

![自定义策略：弹窗底部多一行「删除这条策略」](docs/preview-m31-edit-custom.png)


## 行情页六列速览（M30）

- **得分独立成列、落在最右**：M27 把得分做成名称右侧的小字，名字长短一变，得分列的左边缘就跟着锯齿。现在得分是第六列，固定 38dp、不参与权重、右对齐，逐行右边缘落在同一条线（1047px），与表头「得分」同框。
- **文字信息进第二列**：代码、持仓成本、量比与距高这些文字统一搬到名称之后的第二列，名称列只回答"这是哪只票"。四列数字与得分各自成栏。
- **六列起点逐行一致**：名称 33 / 信息 253 / 现价 445 / 涨跌 643 / 涨跌幅 787 / 得分 942（px，392dp 屏），每行都落在同一条竖线上。
- **字号一个没动**：名称 14、信息 11、现价 15、涨跌与涨跌幅 14、得分 11、表头 11；宽度靠权重重排：名称 1.56 / 信息 1.36 / 现价 1.40 / 涨跌 1.02 / 涨跌幅 1.10 + 得分固定 38dp。
- **三行信息必须写在同一个 Text 里**：拆成三个 Text 时每块按字体固有高度 16dp 排，`lineHeight` 不生效，三行 48dp 把行高从 52dp 顶到 60dp；一个 Text 换行 + `includeFontPadding = false` 后三行 39dp，实机 150px vs 143px，差 2.5dp。
- **两处实机截断已修**：首轮「贵州茅… 持」与「1531.4」——名称列 74→80dp、现价 67→72dp、信息列 82→70dp。
- **质量门**：44 测试集 / 354 条 0 失败，detekt 0 issues（首轮 `TooManyFunctions 16/15` 已修），lint 0 error / 6 warning；包 `dist/StockPick-1.10.3-release.apk`（8,475,880 B，versionCode 18 / 1.10.3），1.10.2 覆盖升级后 2 池 / 11 只 / 12 条策略 / 持仓 1 全部保留。

![行情页六列：名称 / 信息 / 现价 / 涨跌 / 涨跌幅 / 得分，得分固定在最右](docs/preview-m30-market.png)

![单池 MyPool：六列位置与所有股票池视图完全相同](docs/preview-m30-market-pool.png)

![点开个股：列表里省掉的持仓盈亏百分比在弹窗里](docs/preview-m30-detail.png)


## 行情页版式对齐速览（M29）

- **不再各写一套数**：行情页原来 chips 贴边（10/8/2）、列表 10/4、表头 12sp，选股页是 10/10/6 + 12/6 + 11sp。两页切来切时文字像左右跳。本轮行情页直接抄选股页的尺子：工具条 10/10/6、池头 12/7、表头与行 12/6、表头 11sp、行高 52dp、页脚 12/4。
- **补上缺的那一层**：行情页原来只有"chips + 一行塞满小字的标题 + 表头"三层，选股页是"工具条卡片 + 池头两行 + 表格"。现在行情页也有池头卡片：第一行 `所有股票池（2 个池）` + 右侧 `15s 刷新`，第二行 `共 11 只 · 已显示全部 · 持仓 1 只`。四段并列的旧标题（`共 11 只 · 已出 · 持仓 · 15s 刷新`）按"要不要现在看"重排过了。
- **chips 带只数**：`所有股票池 2` / `MyPool 10` / `TechPool 1`，与选股页同口径；内置范围池没有静态成分，只写名字。
- **得分与现价分列**：得分小字按 M27 定案留在名称右侧，但名称列尾补了 6dp 留白——首轮截图里没有这口气，「46分」和「7.69」糊成「46分7.69」。**M30 已把得分改为独立列，此条仅作历史记录。**
- **数字列锁字号**：`fontScale` 钉 1.0 + 4dp 尾距，系统字体放大时 `1531.49` 与 `+2.12%` 不再互相侵入。
- **质量门**：44 测试集 / 354 条 0 失败，detekt 0 issues（首轮 4 条已修，见设计文档第 5 节），lint 0 error / 6 warning；包 `dist/StockPick-1.10.2-release.apk`（8,475,891 B，versionCode 17 / 1.10.2），1.10.1 覆盖升级后 2 池 / 11 只 / 12 条策略 / 持仓 1 全部保留。

![行情页：工具条卡片 + 两行池头 + 12/6 表格，与选股页同一条竖线](docs/preview-m29-market.png)

![单池 MyPool：标题只写池名，页脚只剩只数与 K 线提示](docs/preview-m29-market-pool.png)

![对照基准：选股页同一套 12dp 左边缘、11sp 表头、52dp 行](docs/preview-m29-strategy.png)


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
| 策略执行块（已实现） | `docs/系统设计/08-策略执行块.md` |
| M1 设计 | `docs/design/DS-20261120-01-M1工程骨架.md` |
| M2 设计 | `docs/design/DS-20261121-02-M2行情数据块.md` |
| M3A 设计 | `docs/design/DS-20261127-01-M3A管理功能块.md` |
| M3B 设计 | `docs/design/DS-20261127-02-M3B管理配置增强.md` |
| M4 设计 | `docs/design/DS-20261129-01-M4策略执行块.md` |
| M5 设计 | `docs/design/DS-20261130-01-M5策略深化与界面2.0.md` |
| M6 设计 | `docs/design/DS-20261201-01-M6交易缓存与条件筛选.md` |
| M7 设计 | `docs/design/DS-20261202-01-M7股票池搜索与条件筛选.md` |
| M8 设计 | `docs/design/DS-20261202-02-M8本地股票数据库.md` |
| M9 设计 | `docs/design/DS-20261203-01-M9定时同步与分时北向明细.md` |
| M10 设计 | `docs/design/DS-20261205-01-M10热门短线策略拆分与回测验证.md` |
| M11 设计 | `docs/design/DS-20261205-02-M11筛选维度池开关与北向每日刷新.md` |
| M12 设计 | `docs/design/DS-20261205-03-M12分时落库随池多源兜底与策略扩窗再寻优.md` |
| M13 设计 | `docs/design/DS-20261206-01-M13收益归因与短线过滤寻优.md` |
| M14 设计 | `docs/design/DS-20261216-01-M14策略参数输入框与并行提示.md` |
| M15 设计 | `docs/design/DS-20261219-01-M15应用图标与通用安装包.md` |
| M16 设计 | `docs/design/DS-20261220-01-M16股票池交互重整与覆盖升级.md` |
| M17 设计 | `docs/design/DS-20261220-02-M17内置默认地址与启动静默检查.md` |
| M18 设计 | `docs/design/DS-20261223-01-M18-界面紧凑与行情范围选择.md` |
| M19 设计 | `docs/design/DS-20261224-01-M19-行情收敛与搜索兜底.md` |
| M20 设计 | `docs/design/DS-20261224-02-M20-全池选股与逐票快照.md` |
| M21 设计 | `docs/design/DS-20261225-01-M21-尾盘战法.md` |
| M22 设计 | `docs/design/DS-20261225-02-M22-界面一致性与紧凑度.md` |
| M23 设计 | `docs/design/DS-20261225-03-M23-指数条双行与逐票明细.md` |
| M24 设计 | `docs/design/DS-20261225-04-M24-尾盘并入策略与逐策略判定.md` |
| M25 设计 | `docs/design/DS-20261225-05-M25-池绑定策略与历史回测.md` |
| M33 设计 | `docs/design/DS-20261227-07-M33-版本规则三段式与Beta段.md` |
| M32 设计 | `docs/design/DS-20261227-06-M32-策略条目行高与1.0.0定版.md` |
| M31 设计 | `docs/design/DS-20261227-05-M31-策略卡片单行化与点名称编辑.md` |
| M30 设计 | `docs/design/DS-20261227-04-M30-行情页得分独立成列与信息列.md` |
| M29 设计 | `docs/design/DS-20261227-03-M29-行情页版式对齐选股页.md` |
| M28 设计 | `docs/design/DS-20261227-02-M28-尾盘范围改全部自选池与通知直达结果.md` |
| M27 设计 | `docs/design/DS-20261227-01-M27-行情页小字得分与尾盘独立策略条目.md` |
| M26 设计 | `docs/design/DS-20261226-01-M26-尾盘归位与三页尺寸重排.md` |
| M34 设计 | `docs/design/DS-20261230-01-M34-全市场回测与大盘环境.md` |
| M35 设计 | `docs/design/DS-20261230-02-M35-个股专属策略与四只票模式策略.md` |
| 界面截图 | `docs/preview-m35-strategy.png`（四条个股专属策略）<br>`docs/preview-m35-pick-detail.png`（光迅弹窗只列专属）<br>`docs/preview-m35-pick.png`（选股页逐票结果）<br>`docs/preview-m35-version.png`（V1.0 Beta3 / build 23）<br>`docs/preview-m34-regime.png`（大盘环境行）<br>`docs/preview-m33-version.png`（升级页 V1.0 Beta1）<br>`docs/preview-m32-strategy.png`（策略条目行高 52dp、开关 0.82）<br>`docs/preview-m31-strategy-list.png`（策略列表单行）<br>`docs/preview-m31-edit-builtin.png`（内置策略编辑弹窗）<br>`docs/preview-m31-edit-custom.png`（自定义策略弹窗含删除）<br>`docs/preview-m30-market.png`（行情页六列版式）<br>`docs/preview-m30-market-pool.png`（单池视图）<br>`docs/preview-m30-detail.png`（详情弹窗）<br>`docs/preview-m29-market.png`（行情页 M29 版式）<br>`docs/preview-m29-market-pool.png`（单池视图）<br>`docs/preview-m29-strategy.png`（选股页对照）<br>`docs/preview-m28-tailcard.png`（尾盘范围=全部自选池、分析 11 只）<br>`docs/preview-m28-result.png`（通知直达结果弹窗）<br>`docs/preview-m28-binding.png`（绑定只做标记）<br>`docs/preview-m27-market.png`（行情页：得分小字进名称行）<br>`docs/preview-m27-tailcard.png`（策略页尾盘独立条目与绑定）<br>`docs/preview-m27-tailresult.png`（尾盘扫描结果弹窗）<br>`docs/preview-m27-strategy.png`（选股页去模式行）<br>`docs/preview-m26-manage.png`（策略管理页：五类 + 尾盘分组）<br>`docs/preview-m26-tailcard.png`（尾盘卡片：定时、范围 chip、上次扫描）<br>`docs/preview-m26-tailparams.png`（尾盘战法设置：四组参数）<br>`docs/preview-m26-tailrun.png`（去选股页运行：直达尾盘模式）<br>`docs/preview-m26-market.png`（行情页：指数条放大、选池条留白）<br>`docs/preview-m26-strategy.png`（选股页：工具条等高、池头两行）<br>`docs/preview-m25-pools.png`（池卡片：绑定 2 条 / 跟随全局）<br>`docs/preview-m25-poolsettings.png`（池设置弹窗含「策略绑定」）<br>`docs/preview-m25-binding.png`（绑定弹窗：五类逐条勾选、已选 2/8）<br>`docs/preview-m25-groups.png`（所有股票池：按池绑定分别运行与分池结论）<br>`docs/preview-m25-stock.png`（点票统一面板：指标 + 逐条判定）<br>`docs/preview-m25-snapshot.png`（仅快照：同一面板 + 「上次运行」灰字）<br>`docs/preview-m25-pooldetail.png`（池内页：回测 181 笔 · 胜率 65%）<br>`docs/preview-m25-backtest.png`（回测弹窗：窗口、样本、出场分布）<br>`docs/preview-m24-market.png`（底部四 tab、指数两行三列）<br>`docs/preview-m24-strategy.png`（策略 综合选股 / 尾盘战法）<br>`docs/preview-m24-tail-mode.png`（尾盘模式与上次扫描）<br>`docs/preview-m24-tail-run.png`（尾盘仅缓存运行完成）<br>`docs/preview-m24-tail-detail.png`（尾盘逐票明细）<br>`docs/preview-m24-tail-settings.png`（参数与定时）<br>`docs/preview-m24-group.png`（按类分组 · 采用标注）<br>`docs/preview-m24-market-detail.png`（行情页同口径分组）<br>`docs/preview-m23-index.png`（指数条两行三列）<br>`docs/preview-m23-market.png`（行情页每票三行摘要）<br>`docs/preview-m23-detail.png`（明细弹窗：指标与逐条判定）<br>`docs/preview-m23-add.png`（搜索添加 1000 只）<br>`docs/preview-m23-select-run.png`（全池运行 11 只）<br>`docs/preview-m22-select-run.png`（选股页：行高 36dp，右侧概览单行）<br>`docs/preview-m22-market.png`（行情页：逐票副标题与选股页同一次运行）<br>`docs/preview-m22-font13.png`（系统字体 1.3：指数条单行、数字不被裁）<br>`docs/preview-m21-tail-page.png`（尾盘页：范围、定时、四组参数与上次扫描结论）<br>`docs/preview-m21-tail-params.png`（选股组展开：左标签 + 右输入框，一屏 11 个字段）<br>`docs/preview-m21-tail-detail.png`（逐票展开：四段得分与八条判定理由）<br>`docs/preview-m21-tail-notify.png`（通知栏：尾盘扫描结论与次日处置建议）<br>`docs/preview-m20-strategy-allpools.png`（选股页「所有股票池」合并 11 只并逐票给分）<br>`docs/preview-m20-strategy-restart.png`（杀进程重启后仍显示上次运行时间与得分）<br>`docs/preview-m20-quotes-snap.png`（行情页每行副标题为上次策略摘要、指数条单行）<br>`docs/preview-m20-snapshot-detail.png`（只有快照时的轻量明细弹窗）<br>`docs/preview-m19-quotes.png`（行情页只剩「所有股票池 / 单池」两类范围）<br>`docs/preview-m19-strategy-idle.png`（选股页选中池即列池内股票）<br>`docs/preview-m19-strategy.png`（运行后每行补得分与信号）<br>`docs/preview-m19-profile.png`（我的页四项统计单行四格）<br>`docs/preview-m19-add-online.png`（拼音搜到光迅科技，在线兜底）<br>`docs/preview-m18-quotes-all.png`（行情页全部A股首屏 200 只）<br>`docs/preview-m18-quotes-pool.png`（行情页切到自建池）<br>`docs/preview-m18-strategy-pool.png`（选股页紧凑标签与选池预览）<br>`docs/preview-m18-strategy-run.png`（运行结果默认概况）<br>`docs/preview-m18-strategy-details.png`（详情展开）<br>`docs/preview-m18-manage-source.png`（管理中心·数据源紧凑）<br>`docs/preview-m18-manage-strategy.png`（管理中心·策略折叠）<br>`docs/preview-m18-manage-cache.png`（管理中心·缓存紧凑统计）<br>`docs/preview-m18-profile-lastrun.png`（我的页最近运行即时刷新）<br>`docs/preview-m17-profile-badge.png`（我的页「发现新版本」提示）<br>`docs/preview-m17-update-default.png`（默认地址回填与自动检查开关）<br>`docs/preview-m17-update-check.png`（手动检查发现新版本）<br>`docs/preview-m17-autocheck-off.png`（关闭自动检查）<br>`docs/preview-m17-release-update.png`（交付包升级页，地址为空）<br>`docs/preview-m16-pool-list.png`（池卡片极简）<br>`docs/preview-m16-pool-settings.png`（池设置弹窗）<br>`docs/preview-m16-pool-detail.png`（池内页）<br>`docs/preview-m16-add-new.png`（多选添加提示）<br>`docs/preview-m16-update-page.png`（升级页）<br>`docs/preview-m16-update-found.png`（发现新版本）<br>`docs/preview-m16-update-downloaded.png`（下载并校验摘要）<br>`docs/preview-m16-system-installer.png`（系统「更新此应用」确认）<br>`docs/preview-m16-upgraded-home.png`（覆盖升级后数据完整）<br>`docs/preview-m15-icon-1024.png`（应用图标方版）<br>`docs/preview-m15-icon-round-1024.png`（应用图标圆版）<br>`docs/preview-m15-launcher.png`（应用抽屉实机）<br>`docs/preview-m15-release-home.png`（release 包行情页）<br>`docs/preview-home-quote.png`（自选行情）<br>`docs/preview-quote-detail.png`（行情 K 线详情）<br>`docs/preview-pick-list.png`（选股结果）<br>`docs/preview-pick-detail.png`（个股详情）<br>`docs/preview-pick-only.png`（只看入选）<br>`docs/preview-market-debug.png`（行情自检）<br>`docs/preview-manage-source.png`（数据源页）<br>`docs/preview-manage-pool.png`（股票池）<br>`docs/preview-manage-strategy.png`（策略）<br>`docs/preview-market-custom.png`（自定义源接管报价）<br>`docs/preview-manage-source-json.png`（JSON 协议源）<br>`docs/preview-manage-cookie.png`（雪球凭证）<br>`docs/preview-manage-confirm.png`（删除确认） |
| 系统测试用例库 | `tests/system/cases/INDEX.md` |
| 系统测试报告 | `tests/system/reports/STR-20261230-09-M35.md`（M35）<br>`tests/system/reports/STR-20261230-08-M34.md`（M34）<br>`tests/system/reports/STR-20261227-07-M33.md`（M33）<br>`tests/system/reports/STR-20261227-06-M32.md`（M32）<br>`tests/system/reports/STR-20261227-05-M31.md`（M31）<br>`tests/system/reports/STR-20261227-04-M30.md`（M30）<br>`tests/system/reports/STR-20261227-03-M29.md`（M29）<br>`tests/system/reports/STR-20261227-02-M28.md`（M28）<br>`tests/system/reports/STR-20261227-01-M27.md`（M27） |<br>`tests/system/reports/STR-20261225-05-M25.md`（M25）<br>`tests/system/reports/STR-20261225-04-M24.md`（M24）<br>`tests/system/reports/STR-20261225-03-M23.md`（M23）<br>`tests/system/reports/STR-20261225-02-M22.md`（M22）<br>`tests/system/reports/STR-20261225-01-M21.md`（M21）<br>`tests/system/reports/STR-20261224-02-M20.md`（M20）<br>`tests/system/reports/STR-20261224-01-M19.md`（M19）<br>`tests/system/reports/STR-20261223-01-M18.md`（M18）<br>`tests/system/reports/STR-20261220-02-M17.md`（M17）<br>`tests/system/reports/STR-20261220-01-M16.md`（M16）<br>`tests/system/reports/STR-20261219-01-M15.md`（M15）<br>`tests/system/reports/STR-20261216-01-M14.md`（M14）<br>`tests/system/reports/STR-20261206-01-M13.md`（M13）<br>`tests/system/reports/STR-20261205-03-M12.md`（M12）<br>`tests/system/reports/STR-20261205-02-M11.md`（M11）<br>`tests/system/reports/STR-20261205-01-M10.md`（M10）<br>`tests/system/reports/STR-20261203-01-M9.md`（M9）<br>`tests/system/reports/STR-20261202-02-M8.md`（M8）<br>`tests/system/reports/STR-20261202-01-M7.md`（M7）<br>`tests/system/reports/STR-20261201-01-M6.md`（M6）<br>`tests/system/reports/STR-20261130-01-M5.md`（M5）<br>`tests/system/reports/STR-20261129-01-M4.md`（M4）<br>`tests/system/reports/STR-20261127-02-M3B.md`（M3B）<br>`tests/system/reports/STR-20261127-01-M3A.md`（M3A）<br>`tests/system/reports/STR-20261125-01-M2R.md`（M2 修订）<br>`tests/system/reports/STR-20261123-01-M2.md`（M2）<br>`tests/system/reports/STR-20261121-01-M1.md`（M1） |

## 下一步

1. **策略可解释性**：把个股四因子权重开放到管理页「打分策略」，并与数据源质量权重在 UI 上显式区分。
2. **真实持仓**：卖出规则接入手工持仓（成本价/持仓日），当前用 `holdingDays` 前收盘模拟。
3. **跑全池与定时**：自建池合并跑已在 M20 落地（「所有股票池」一次覆盖全部自建池）；全 A 5565 只分批跑 + 盘后定时执行仍待做，结果落盘做历史对比（同步已按 15 分钟跑池内，策略仍手动触发）。
4. **行情块补强**：雪球 Cookie 真机联调、跨网络延迟样本、WebSocket 推送；分时图已在 M9 落地。
5. **管理页同花顺化**：管理中心三页签目前仍是 Material 观感。
6. **发布工程化**：应用内覆盖升级已在 M16 落地（清单 + 摘要校验 + 系统安装器）。R8 / 资源压缩按当前体积（约 7.9 MB、资源量很小）**暂不做**，等资源或依赖明显变多再评估，`isMinifyEnabled` 保持 `false`；启动页与 CI 出包留待后续。
7. **上次结果的深度**：逐票快照已在 M23 把 13 个指标与生效策略逐条判定一起落盘（`metrics` + `hints`），离线复盘够用；K 线仍不入快照，需要时从日线缓存按需画。
8. **尾盘的归位方式**：M24 把尾盘做成选股页的策略模式而非策略条目，管理中心「策略」列表里看不到尾盘、也不能单独开关。若后续需要在策略管理页统一开关与按类混排（例如把尾盘的选股/买入/卖出拆成四条挂进现有五类），需要改 `StrategyRulesBuilder.from()` 的「每类取第一条」合并规则。
9. **池绑定的粒度**：M25 的绑定语义是「该池全部生效策略」，未勾类别等于关闭，不支持"只覆盖某几类、其余跟随全局"。若需要混合语义，`effective()` 要区分「显式覆盖」与「继承」，同时界面要标出哪些类别是继承来的。
10. **回测的口径开放**：窗口 30/60/90、成本 0.25%、止损按收盘目前是 `BacktestRequest` 里的默认值。若要把"盘中触及即止损""涨跌停不可成交"等更接近实盘的假设纳入，需要 `BacktestEngine` 补分时或涨跌停判断，而不只是改参数。
11. **回测与选股共用缓存**：首次回测会把日线缓存补到 260 根（对选股有益但占空间）。若池子变多，需要给缓存加容量上限或按池 LRU（当前未做）。




