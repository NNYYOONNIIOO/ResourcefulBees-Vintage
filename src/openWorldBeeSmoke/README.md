# Forge 2859 Normal 主世界：Plains 自然巢普查 pilot

**R34 的 Forge 单次主世界 Plains 自然巢普查已观测并离线复验。** 已用缓存 JDK 8 / Forge 2859 MCP / mapped FFD 编译，完成 ForgeGradle 3 SRG 探针打包；对生产 SRG JAR 的巢类通过 ASM 栈验证与三个反例。27 项 Python 合约通过。采集结论仅限这个种子和层，不能据此判定频率相等。

## 固定共用输入

Forge 与现代 Lovelace 入口都读取本目录的同一份 [`protocol.json`](protocol.json)，原始字节 SHA-256 为 `597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01`，不重新序列化。两侧均为世界种子 `1313166164` (`0x4e455354`)、Normal 原生主世界、新世界、Normal 难度、开结构、开自然巢、初始居民上限 2、默认开发/支持者蜂均开。已对照 [`reference/README.md`](reference/README.md) 和其计划常量。Forge 环境只有 1.12.2、Forge `14.23.5.2859`、本批 RB release 和官方 FFD `1.7.1`（Curse 文件 `9983436`，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）；正常保留 FFD 默认世界生成与现代村庄设定，不声称是无 FFD 的 vanilla 地形。

1. 按 z 外层、x 内层走 `[-48,47]²` 的 9,216 个候选 chunk。Forge 使用 `BiomeProvider` 原生二维列索引，与 Overworld 生成的存储 biome 数组同源；不加载 chunk，不检查地形结果、结构、巢或实体。每个候选查 `[2,6,10,14]²` 上的 16 个点，至少 12 个精确 `minecraft:plains` 才入框；保留全部 16 位 mask。现代端使用自身未加载区块的原生噪声表面与三维 biome，**选框坐标可以不同**。
2. 用固定 draw seed `23153817885429061`（`0x52424652414d45`）按共用 `rb-world-distribution/v1/census` SHA-256 排序无放回抽 128 个目标。少于 128 则结束为 `UNAVAILABLE`，不扩窗、不部分抽样、不换 seed。计划用独占创建、刷盘并记录字节 SHA，发生在 `PROVIDER_BEGIN` 之前。
3. 仅按冻结的 z-major 顺序，请求目标与其最小一圈 Chebyshev halo（`ChunkProviderServer.provideChunk`）；区块天然推进生成和 population，由引擎决定额外依赖。没有直接调用装饰、结构、自然巢生成或刷怪结果方法。只普查入选的完整目标，邻居、halo、依赖块不补分母。
4. 逐目标验证原生 Forge population `Pre`→`Post`→RB generator 入口，`terrainPopulated=true`、`wasTicked=false`，并核对存储 biome mask。无玩家、无世界/entity tick，扫描每目标全部 65,536 个方块位置；按实际位置记录原始巢方块注册名、Y、biome、朝向及活动前居民 ID/计时。即使零巢也必须有 128 个完整目标行。

### 诊断及归属边界

- `-javaagent` 只在本次探针 JVM 内、LaunchWrapper 之后给 **RB `NaturalBeeNests.generate`** 增加两个只读观察点：入口，以及真实 `WorldTerrain.set` 成功路径上的原生 `seedOccupants(World, BlockPos, Random)` 返回之后。原方法仍只调用一次、传原 `Random`，观察器不取 RNG、不改任何返回值/事件/NBT、不放块或插入蜂。**不修改 FFD transformer、Minecraft 类、生产 JAR 或 `src/main`。** FFD 仍自行加载官方的 coremod。release 中两个 placement 类及实际村庄模板字节分别有固定哈希，变动先审阅，不跳过 pin；原样未重映射的开发探针也会被拒绝。
- 只有与成功观测处同一方块状态、同一 tile 实例、同一 NBT 的存活巢才计入自然巢。未留存的真实写入另记，不当作实存巢。官方接法的 RB 养蜂人房屋模板也含 `resourcefulbees:nest/oak/1`。Forge 侧仅接受该模板相容的未追踪空巢形态，标为 `untraced_empty_village_template` 单列排除，不把它宣称为逐块证实的村庄来源；其它来源不明的 tier-one 形态使整批失败。现代侧的结构来源判据见其独立 README。
- 不保存世界。Forge 对首次读取区域会经 `RegionFileCache` 打开 `RegionFile`，空文件即获两个零扇区；收尾只清理句柄。审计仅接受原生目录（包括空的 `data/functions`、`data/advancements`）、新鲜 8 字节 `session.lock` 和（仅有生成时）规范文件名、恰好 8,192 个零字节的 region 查询占位文件。位置表、时间戳、第三个扇区、`level.dat`、玩家数据或任何实际区块写入都拒绝。
- 这是**真实 native 生成、预先固定的抽样**，不是 R16 驻块合成夹具，也不是 R22/R25 野蜂 pack/cap 见证。此 pilot 没有真实玩家、世界 tick 窗口或可确认的 ambient spawner 暴露，故野蜂明确为 `unavailable`，不是零到达；Nether 和 End 未提交。两引擎的噪声、垂直生境、结构、依赖阶段及 RNG 派生不同；同种子协调条件，不约束块坐标、单巢 ID、物种、Y 或计数逐项一致。一侧或两侧的样本都仅可描述此 seed / 此 strata，不检验全世界概率相等或证明开放世界分布 parity。

## 主窗构建与运行小抄

只由主窗合批构建与串行使用现有 `run\rb-active-instance`。已有合批命令时，只添加 `-I src/openWorldBeeSmoke/run.init.gradle` 和任务 `openWorldBeeSrgProbeJar`，不必另起一次 Gradle。仅修探针时不加 `reobfJar`，复用并核对现有冻结生产 JAR。完整独立示例如下（需同时产生生产包时适用，复用已准备的离线输入目录，不下载）：

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$b = "$v\port-build\build"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', 'src/openWorldBeeSmoke/run.init.gradle')
.\gradlew.bat @flags reobfJar openWorldBeeSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Open-world probe build failed' }
```

**以下不是构建的一部分：仅收到共享槽授权且槽空闲后**，用一个尚未使用的回执名（示例 `r31-exitjava-r2`），冻结的 release 和 probe JAR 在运行中不得被替换：

```powershell
$receipt = 'open-world-forge-plains-r31-exitjava-r2.json'
python -B "$repo\src\openWorldBeeSmoke\run.py" run `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$b\open-world-bee-probe\srg\rb-open-world-bee-probe.jar" `
    --ffd-jar $ffd --scratch "$v\run" --receipt-name $receipt
if ($LASTEXITCODE -ne 0) { throw 'Forge pilot failed; inspect receipt/retained slot' }
python -B "$repo\src\openWorldBeeSmoke\run.py" verify --receipt "$v\receipts\$receipt"
```

估时（未在实机测量）：合批只新增一次 sidecar 编译、打包与重映射，构建总时取决于其它任务；单次 Forge 采集先排 **5–10 分钟** 槽位预算，最多 1,152 个直接 provider 请求、另有原生级联加载，普查上限 8,388,608 个目标位置。JVM 主采集硬等待 900 秒，结束确认另给最多 30 秒，此外有版本检查、写证据和清理开销。超时未能确认 JVM 退出时不回收槽、不读/哈希/链接仍可变化的日志及证词，只在永久目录写失败回执。没有授权不要重试或清槽。

### 回执、预期分支和两侧汇总

`$v\receipts\open-world-forge-plains-r31-exitjava-r2` 为下列六个文件的示例共同 basename：

| 扩展 | 证据 |
| --- | --- |
| `.json` | JVM 退出与身份、输入及 sidecar 哈希、只读世界审计、计数/错误 |
| `.protocol.json` | 两侧共同协议原始字节 |
| `.plan.json` | 原始列 mask、frame、draw、halo 脚印；生成前冻结 |
| `.witness.json` | JVM 原始见证、实际模组/端/时钟、每块原生事件及完整普查 |
| `.forge.log` | `PLAN_FROZEN` → `PROVIDER_BEGIN` → `COMPLETE OBSERVED`；短 frame 不出现 `PROVIDER_BEGIN` |
| `.manifest.json` | 统一 `rb-world-distribution/v1` 清单，带计划/回执 SHA；仅正常观测或确认短 frame 时发布 |

`OBSERVED` = 完整实测（128 个目标，可为零巢），`UNAVAILABLE` = 确认短 frame（没有抽样分母），两者 JVM/runner 均可退出 0。错 pin、错设置、破坏顺序/覆盖率、缺 trace、归属不明、实写世界或未确认退出皆不是零样本，必须失败，不出 manifest。离线 `verify` 核对 sidecar 哈希、序列和重新生成的清单字节，不重跑 JVM，也不是签名或全局保证。等 Lovelace 的真实同协议 manifest 也交付后再做描述性汇总；示例（两路径按主窗实际命名）：

```powershell
python -B "$repo\tools\world_distribution.py" `
    --forge "$v\receipts\open-world-forge-plains-r31-exitjava-r2.manifest.json" `
    --reference "$v\receipts\rb26-open-world-plains-pilot-01\manifest.json"
```

### 已归档失败：R31 首轮退出被拦

`$v\receipts\open-world-forge-plains-r31.json` 是 `FAIL`：JVM 打印 `COMPLETE OBSERVED` 并写出原始见证后，直接 `System.exit` 被 Forge `TerminalTransformer` 拦截。按运行 UUID、进程、命令和启动时间核对后只终止该 JVM，原 runner 确认退出（Windows 退出码 `4294967295`）、发布四份原始 sidecar 并回收槽。`verify` 拒绝该回执，无 manifest，不计采样分母；原始计划/见证不作自然巢或野蜂观测签收。后续探针改用 `FMLCommonHandler.instance().exitJava(code, false)`，SecurityManager 保持启用；只需重建 SRG 探针，不覆盖旧回执，不自行重跑。

### 离线重验（不占槽）

```powershell
python -B -m unittest discover -s "$repo\src\openWorldBeeSmoke" -p 'test_contract.py' -v
python -B "$repo\src\openWorldBeeSmoke\offline\check_java.py" `
    --jdk "$env:JAVA_HOME" --gradle-home "$env:GRADLE_USER_HOME" --build $b `
    --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
```

Python 3.10+。27 项测试数据完全合成，只验证合约（零、原生归属与排除、短 frame、缺失/错序/篡改、非法 region 和未退出子进程处理），不发布任何实测证据。Java 检查只读已建缓存和 release。离线编译与合约测试只写既有 `$v\tmp` 下独占的 `open-world-bee-offline-*` 子目录，正常或失败均校验身份后清理，不留仓内 `.offline-*`，不发布测试产物。不占共享构建/运行槽、不使用系统 TEMP。

### 通过：Forge R34 真实观测

`work/forge-validation/receipts/open-world-forge-plains-r34.json` 为 `OBSERVED`，JVM 退出 `0` 且已确认退出，主窗另执行了 `verify`，单槽回收。1,511 个合资格候选中冻结抽取 128 个目标；原生 provider 收到 921 个请求，实际加载 929 块。**128 个目标都走到原生 population 并完整普查**，自然巢、原生放置见证、初始巢内蜂、未归属空巢均为 0。存档审计只记录 12 个两扇区全零查询头和 `session.lock`，没有实际保存区块或玩家。R32/R33 的 JVM 退出为 `0`，但分别因原生 `data/functions`、`data/advancements` 未在审计白名单而拒绝；这两个历史回执仍不计入分母。修补不更换生产 JAR 或探针，只接受这两个**空目录**；存在函数、进度文件、未知目录或其他存档内容仍失败。

- 生产 JAR `0c8b3b544dd868125460438cfbd7d28718cdde33f2eeead9ad9e03f3126b2cc1`，Forge SRG 探针 `695fb2aa9848de5013be8678c745c4f1d8983fdafc29dbc441b69289dc95b8c7`。
- 冻结计划 `79f83fd43ee47d05cddbf5d2657a8f10055323c2e2219841138592e85c6a8b1b`，回执 `fb4ff5ecae07e46825c692a8ac68be7bd873dd263df187c104c4c4df4cc39960`，清单 `7b42439125a72bed92d1e1f2408023b4a826792cc7066eeefa1872cbc60194dc`（SHA-256）。
- 现代侧用同协议独立选框，观测到 2 巢、3 只初始巢内蜂。对比结果及剩余边界见[开放世界分布证据](../../docs/OPEN_WORLD_BEE_DISTRIBUTION.md#已观测单种子主世界-plains)。
