# 固定 26.3 普通主世界：Plains 自然巢普查 pilot

状态：**固定 26.3 的授权单次 pilot 已实跑，回执 `rb26-open-world-plains-pilot-01` 为 `observed`；唯一槽已回收。** 此目录不属于生产构建。只读复用 Controller 的固定客户端输入审计和私有桌面启动器，不载入其入口/世界，不修改其脚本、构建或输入。没有独立运行槽。

## 预先固定

- 共同协议：`../protocol.json` 原始字节 SHA-256 `597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01`，与相邻 Forge pilot 相同。世界 seed `0x4e455354`；各侧自己的 Normal 主世界、Normal 难度、结构开启、自然巢开启、占用上限 2、开发及支持者蜂均开启。不为对齐两张地图而改生境、seed、名单或开关。协议字节变更会阻止运行，不可拿事后补抽替代原计划。
- 现代端只接受 `source-rebuild-26.3`（不是历史 patched 引擎）；patched JAR SHA-256 `c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c`，RB `2.0.1-alpha.1`、NeoForge `26.3.0.46-beta`、Olympus `1.9.5`。本地官方 Mojang client 仅用于版本来源校验，不作为启动类路径。审计固定 source-rebuild 的 argfiles、JDK、类和资源、依赖及资源对象；无需联网或重建上游。
- 服务端 Overworld `LevelEvent.Load` 在原版出生点初始化之前触发。断言未初始化、没有玩家、世界和服务端时钟均为 0，且勘察前后 chunk holder 数为 0。以原生噪声 `WORLD_SURFACE_WG` 顶层方块和原生 uncached zoomed biome 查询做勘察，不加载区块、不读出生候选、结构/巢、方块实体或蜂。原生噪声表面不是最终装饰后表面；Forge 的原生 2D 生境索引也不是现代 3D 取样。
- 在 `[-48,47]²` 按 z 后 x（外层 z）扫描，偏移 `[2,6,10,14]²`，16 格中至少 12 格为 `minecraft:plains` 才入框。`plains_masks` 逐块保留原始 16 位命中图（低位起，外层 dz、内层 dx）。固定 draw seed `0x52424652414d45`，按共用 SHA-256 排序无放回取 128 个目标。勘察不够就记 `unavailable`；不扩大搜索、不重抽。`plains-plan.json` 先独占创建、刷盘并打印哈希，然后才提交第一个原生区块请求。
- 仅通过 `ServerChunkCache.getChunk` 提交已冻结请求（目标要求 `FULL`，最小一圈 Chebyshev halo 的非目标要求 `FEATURES`，均按 z 后 x）。引擎自行推进阶段和其余依赖。不直接调用 decoration/feature/structure/place，不构造巢或居民，不改 RNG，不编辑地形。目标须各有 `ChunkEvent.Load(isNewChunk=true)` 的同一 `LevelChunk`；只有等全部目标与 halo 返回相应阶段后才读取。不会以邻块、启动出生区或依赖块补分母。
- 旁听 `WorldGenRegion` 原生写入成功返回及该路径原本读取的方块实体。只依赖 `ChunkStatusTasks.generateFeatures → BeeNestFeature` 的成功写入及最终同一状态/BE；明确的 `StructureStart → StructureTemplate` 落地单列、排除。同 ID 或无法确认的现存巢不猜来源；后者使整层 `unavailable`。观察器不调用原方法、不替换返回值、不提供方块或 NBT。逐块记录空行、实存自然巢的原始注册块 ID（`material`）、实际 Y/生境及活动前 RB 蜂种列表。近邻生境从已完成区块读取，不在普查中补载。收尾再次确认尚未到 tick 1，随后正常关闭客户端。启动之后的其他区块活动不参与证据。

## 离线重验（不占槽）

Windows x64、Python 3.11+、该固定 Java 25 JDK。编译只在现有的 `work/forge-validation/tmp` 下独占创建一个临时项；无论成功或编译失败，结束时都清理其中的 JAR、类文件、参数文件与构建日志。不写仓库或系统临时目录，不运行 Gradle 或 Minecraft。

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$ref = "$repo\src\openWorldBeeSmoke\reference"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
python -B "$ref\run-reference.py" --compile-only --client-jar $client --java-home 'D:\java25'
python -B -m unittest discover -s $ref -p 'test_contract.py' -v
```

验证根只保留一份最新的 `work/forge-validation/rb26-open-world-plains-compile-only.json`（原子替换，含状态、时间、成功时的 sidecar SHA-256、失败原因和最多 4096 字节的编译日志尾部）。若进程被强制结束而无法自行清理，须确认编译器已退出后才处理该次专属临时项。

已离线验证：固定客户端输入审核、实际启动参数渲染、Java 25 编译/打包、两个 observer 目标描述符及 14 个合约测试（含离线编译清理的成功、失败与临时根缺失情形）。合约测试中的零样本、自然巢和结构行是合成数据；下方单次实跑回执才是自然巢观测。

## 唯一正式入口（仅主窗授权、确认槽空闲后）

以下是已封存的首轮调用，`pilot-01` 不得重用。后续须由主窗授权并指定新回执名。

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$ref = "$repo\src\openWorldBeeSmoke\reference"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
python -B "$ref\run-reference.py" --client-jar $client --java-home 'D:\java25' `
  --receipt-name 'rb26-open-world-plains-pilot-01'
```

只用 `$v\run\rb-active-instance`，其 `game` 是本次临时世界路径。自动编译独立 sidecar，切勿执行 Controller 启动命令或另建一槽。既有私有桌面工具给客户端 **420 秒**（含启动、勘察、推进、退出），上层监护 480 秒；改用验证 `tmp` 后的离线审核及编译为 5.2 秒；首轮实机端到端 116.0 秒，不是后续运行的时间保证。runner 记录 UTC 起止、Java 开始及耗时。超时/启动失败没有分布数据，不要以修改预算或自动换名重跑来补零；先看证据并由主窗决定。子 JVM 未确认退出时保留槽，切勿另起实例。

### 回执与复算

首轮证据目录 `$v\receipts\rb26-open-world-plains-pilot-01`：

- `preflight.json`、`protocol.json`、`java.args`、`spec.json` 记录固定输入和实际启动参数；`client.log`、`desktop.txt`、适用时崩溃日志保留完整，`receipt.json` 绑定这些字节、探针 SHA、起止时刻和退出状态。
- `plains-plan.json` 是采集前冻结的原始选区；`client.log` 应先出现 `RB26OPENWORLD PLAN_FROZEN <sha> ...`，再有 `RB26OPENWORLD CENSUS_CLOSED observed|unavailable`。`plains-source.json` 是 JVM 原始回执，含两侧零时钟、实际载入版本/来源、状态请求记录、结构排除、原始指标。`failed` 或日志/证据不完整不出 manifest。
- `manifest.json` 直接符合 `rb-world-distribution/v1`。`observed` 恰好 128 个目标行，包括零命中的块；`unavailable` 没有分子或分母。可交给 `tools/world_distribution.py --reference <manifest.json> --forge <Peirce 的 manifest.json>`，要求共同 protocol 的 SHA 一致。结果是选区描述，不是全世界概率、公平性或逐坐标相等的验收。

### 首轮实机签收

2026-12-07 09:03:26–09:05:22 UTC，进程退出码 0，子进程退出已确认；`rb-active-instance` 已回收。`client.log` 依序留下 `PLAN_FROZEN` 与 `CENSUS_CLOSED observed`。1,433 个符合 Plains 阈值的候选块中预抽 128 个目标；共 891 个原生 provider 请求（含邻圈），128 个目标均收到原生新 `FULL` 事件并完成普查。前后服务端与世界时钟均为 0、无玩家。

- 128 个目标中 126 个空行；2 个巢均为已归因的原生 feature 写入，无结构巢、无来源不明巢：`resourcefulbees:nest/red_mushroom/1` 在 `[-25,64,573]`（zombee、iron），`resourcefulbees:nest/dark_oak/1` 在 `[-455,64,279]`（beeper）。实际巢位均为 `minecraft:plains`。
- 冻结原始选区 SHA-256：`979b1674bac68fa778a01eaba170bd50a7da8e10c7f2c66ca415a56e4d187133`。原始选区含 `run_id`，不能以字节哈希要求不同运行相同。
- 原始普查 `plains-source.json` SHA-256：`39cbb32f961473172f7c679d35b2fac02e6989ff776d912543ac9960f2eb49a0`。
- `receipt.json` SHA-256：`fde10826524ed030c6619b5f9d0400efbffac7acd04527a3406a74d80d0e9bf4`；归一化 `manifest.json` SHA-256：`7c1bd01b6f6ef8946123e75697bf064269214e8beddb59d8a423fc3479db86db`。

此 pilot **仅巢、仅 Overworld/Plains、仅一个 seed**。不测野蜂 tick 到达、Nether、End、概率收敛、重复世界、生成失败次数或游戏内客户端显示。部分地块本可自然生成也不等于目标地块已经生成；只接受原生加载事件和完整 census，不以预先装填、方块 ID 或源码预测替代结果。
