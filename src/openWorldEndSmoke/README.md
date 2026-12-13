# 末地原生地形盲勘察

Forge 2859 与 FFD 1.7.1 已完成一次原生地形盲勘察。此专项交付冻结的双端协议、独立 SRG 探针及只读回执复放。巢与野生蜂的实际到达、生成和普查仍待验收。

## 冻结选框

[protocol.json](protocol.json) 的 LF 原始字节 SHA-256 为 `fcc44c31fd51e1f86c102ea7e71bf918ea774c206ebf76440470d313ee714a9a`。全新 Normal 世界 `1313166164`，生存、普通、开启原生结构、无奖励箱。平台分别用自己的真实 End。每个候选按 chunk Z 再 X 顺序，对 `(2,6,10,14) × (2,6,10,14)` 按局部 Z 再 X 顺序记录 16 组 `[原生生境, 基础地形最高 Y]`。生境在固定方块 Y=64 采，基础地形查 Y=0–127，最高非空气须是末地石，空列保留 `-1`。发现其他最高方块或不符高度边界时终止采集。两个值是同一 X/Z 的独立读数。

| 层 | 固定几何候选 | 如何使用 |
| --- | --- | --- |
| `central_end` | 736 个。chunk 坐标轴 `[-16,15]`，整个整数方块足迹在原点半径 256 内 | 同一格点同时有基础末地石、且命中该端中央生境，至少 12/16 才收入框。Forge 目标是 `minecraft:sky`，26.3 目标是 `minecraft:the_end`。中央框至少 64 个才返回 `SCOUTED`。 |
| `outer_geometry` | 506 个。坐标轴 `[-96,96]`，在 4 chunk 格网上，整个足迹处于原点半径 1,280–1,536 的闭环内 | 仅记录原生生境和基础岛面/空列，另复算 12/16 基础岛面覆盖。没有外环选框、抽签或生境配对。 |

几何数由离线规则得出。Forge 运行将逐行补齐两个范围共 1,242 次基础地形调用及 19,872 个格点。不得看到巢或蜂后挑行、移中心或换 seed。协议把中央两端定义为同一地理分层，生成结果及合资格坐标各用各端原生数据。外环诊断是本专项预先选定的有界范围，不能作为 `end_midlands` 等价层或代表全 End。

## Forge 实机证词

- FML 在逻辑 SERVER 线程启动专用服生命周期，建立同一个 fresh `AnvilSaveHandler` 的 Normal Overworld 和原生 `WorldServerMulti(1)`。`DimensionManager` 与当前 server 必须指向实际实例。探针只查询从该世界挂载的 `ChunkProviderServer.chunkGenerator` 和 provider 的生境源。前置检查要求 `WorldProviderEnd`、`ChunkGeneratorEnd`、`BiomeProviderSingle`、原生噪声类型和 `Biomes.SKY`，并核实 provider、generator 的私有 world 引用仍是这一实例。
- 固定 Forge 2859 MCP 源码里，`WorldProviderEnd#init` 安装 `BiomeProviderSingle(Biomes.SKY)`，`createChunkGenerator` 用该 world 与 seed 构造 End 生成器。`ChunkGeneratorEnd#setBlocksInChunk` 给私有 `ChunkPrimer` 填空气/末地石，只更新生成器的噪声工作缓冲区。`#getHeights` 仍发布 Forge `InitNoiseField`。每个候选都检查 `getGenerator()` 是原有实例、噪声位置与尺寸正确且结果 `DEFAULT`。只调用这一基础段，不调用 `#generateChunk`、`#populate`、结构/装饰、chunk 提供入口或放置平台。原生柱没有提供生成后小岛、结构、黑曜石抵达平台、传送门或栖位信息。
- 被动计数在实际 LaunchClassLoader 的 4 个 SRG provider 请求入口、End `generateChunk` / `populate` 入口累加。另观察 chunk load、磁盘 load 和 population 事件。所有这些计数在 before、after、shutdown 皆为零，两世界在 before/after 的加载数、玩家数和时钟为零。落盘只接受 native `session.lock` 和空的初始化目录。JVM 不启动常规 serve 或准备出生区。
- Forge `minecraft:sky` 同样覆盖中央岛、外岛和虚空，因而需要地形列区分。龙管理器存在，但新存档无 `DragonFight`，世界未 tick。Forge `DragonFightManager` 的初始布尔值早于原生 legacy scan，不能据此归为击杀、存活或玩家已可达。

## 固定 26.3 端待采集

已在固定 26.3 原版嵌套 server JAR 的 `worldgen/world_preset/normal.json` 和公开签名核对入口。对侧须在自身实际 fresh `ServerLevel` 的 End，取其 `ServerChunkCache#getGenerator()` 和 `#randomState()`。要求 `NoiseBasedChunkGenerator#stable(NoiseGeneratorSettings.END)`，实际 `getBiomeSource()` 为 `TheEndBiomeSource`，噪声范围 `getMinY()==0`、`getGenDepth()==128`。对各格点分别用下述公开 API，并另存启动、源身份和区块未被请求/加载的独立证词：

1. 用原生源 `createUncachedResolver(cache.randomState())`，对 X/64/Z 分别 `QuartPos.fromBlock` 后调用 `BiomeResolver#getNoiseBiome(qx,qy,qz)`，保存 holder 注册 ID。这里取的是原生 quart 源，不查询生成后 block biome 或用随手挑的外岛坐标。负坐标保留引擎的 quart 换算。
2. 使用 `generator.getBaseColumn(x, z, level, cache.randomState())`，从 `NoiseColumn#getBlock(y)` 取基础最高非空气，保留空列。26.3 fixed Normal End noise 以末地石为默认实心块、空气为默认流体。先验证有效变体与高度。保持真实 `Resourceful Bees 2.0.1-alpha.1`、`NeoForge 26.3.0.46-beta`、Olympus、实际 patched 工件的哈希和来源。源码重建的 patched 工件单列其 provenance。
3. 原始格式 `rb-end-blind-scout/v1`，顶层 `schema, platform, run_id, protocol_sha256, world_seed, central_end, outer_geometry`。`platform` 分别是 `forge-2859-ffd171` 与 `rb-26.3`。两层 `rows` 每项为 `[cx, cz, [[biome, top_y], ...]]`，中央层额外 `frame:[[cx,cz],...]`。同目录 `scout_contract.validate_raw` 可复算双端原始表几何和选框。Forge 回执复放另验证 Forge 独有的启动/计数证词。合格的原始 JSON 本身无法证明运行路径。

上游 `data/resourcefulbees/neoforge/biome_modifier/end_nests.json` 与 `end.json` 分别给自然巢和 Ender 蜂选 `#minecraft:is_end`。26.3 的原版标签含 `the_end`、`end_highlands`、`end_midlands`、`small_end_islands` 和 `end_barrens`。这个标签解释玩法覆盖域，不能把 Forge 旧生境细分，也不能用未生成的基础岛面证明放置。后续若进行自然巢普查，需先冻结各侧选框、64 目标和生成次序，再走各端真实首次生成/装饰，保留空目标。玩家固定点、龙状态、安全、野蜂到达和任何分布对照都需要各自的实证。本专项只发布盲勘察。

## 离线复放和主窗口命令

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$b = "$v\port-build\build"
$s = "$repo\src\openWorldEndSmoke"
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
$g = "$env:USERPROFILE\.gradle"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"

python -B -m unittest discover -s $s -p 'test_*.py' -v
python -B "$s\check-scout.py" --jdk $jdk --gradle-home $g
```

12 项 Python 合约通过，几何、自身附着读取 seam 的 JDK 8 编译、已有映射的 SpecialSource SRG 重映射、已缓存 SRG host 的 4+2 入口注入字节和 MCP 反例均通过。用缓存的 release port 和离线 SRG probe 验过 runner 的 Forge、原版服、FFD 及独立产物预检，未领取运行槽。离线校验只有 `work/forge-validation/tmp/end-scout-offline-*` 的独占短暂编译产物，已清理。Python 的样点、状态、启动日志和回执重放全是内存反例/样例。

主窗口在已有离线合批追加 `-I "$s\run.init.gradle"` 与 `openWorldEndScoutSrgProbeJar`，沿用冻结 FFD 9983436。完整合批例（已有冻结 production 成品时可省 `reobfJar`）：

```powershell
$env:JAVA_HOME = $jdk
$env:GRADLE_USER_HOME = $g
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline','--no-daemon','--console=plain','--max-workers=3','-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false','--project-cache-dir',"$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven","-PportWorkDir=$v\port-build",
    '-I',"$v\use-verified-ffd.init.gradle",'-I',"$s\run.init.gradle")
.\gradlew.bat @flags reobfJar openWorldEndScoutSrgProbeJar
```

探针包位于 `$b\open-world-end-scout\srg\rb-open-world-end-scout.jar`。以下只由主窗口在获知共享槽空闲后执行。使用独立、未占用的回执名。两份 SRG JAR 与 pinned FFD 在运行全程保持稳定：

```powershell
$r = 'end-scout-ffd171-pilot-01.json'
python -B "$s\run-scout.py" --java "$jdk\bin\java.exe" --gradle-home $g `
  --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --probe-jar "$b\open-world-end-scout\srg\rb-open-world-end-scout.jar" `
  --ffd-jar $ffd --scratch "$v\run" --receipt-name $r
python -B "$s\run-scout.py" --verify-receipt "$v\receipts\$r"
```

- `SCOUTED` 与 `UNAVAILABLE(short_central_frame)` 均须有 JVM 退出码 0、完整原始表、有效计数和被绑定的日志。`FAIL` 退出码 1，例如实际 generator/source 偏离、发生 chunk 工作、证词缺失或正常服务启动。诊断读相同 stem 的 `.forge.log`。可复放的 archive 带 `.protocol.json`、`.witness.json`、`.raw.json`、`.forge.log` 及各 SHA-256。真实 `SCOUTED` 只表明中央候选框达到门槛和外环完成盲读。
- Runner 验证固定 Forge installer、universal、1.12.2 dedicated server、FFD 9983436，以及独立 SRG probe/port。使用 `$v\run\rb-active-instance`，退出确认且证据发布后才删除自己的槽目录。碰到旧证据或已存在的实例会拒绝，证据无法归档或 JVM 未确认退出时保留槽。`--verify-receipt` 只读档案。


## Forge 单槽实测

`end-scout-ffd171-pilot-04` 用 SRG 发布包 `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`、Forge `14.23.5.2859`、官方 FFD `1.7.1 / 9983436` 和 Java 8u202。JVM 退出 `0`，归档复放为 `SCOUTED`，回执 SHA-256 为 `46e53489e827f63c17a41fe5f4971c804859ae75f407d68c905a90df314980fa`。[运行回执](../../../../work/forge-validation/receipts/end-scout-ffd171-pilot-04.json)

| 地理层 | 候选区块 | 格点 | 空列 | 末地石列 | 达 12/16 的区块 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 中央 | 736 | 11,776 | 9,782 | 1,994 | 113 |
| 外环 | 506 | 8,096 | 4,475 | 3,621 | 210 |

两层的 19,872 个原生生境值全是 `minecraft:sky`。请求入口、区块加载、磁盘读取及填充事件、两个维度的已加载区块和世界时钟均保持零。原生构造写入 `session.lock`，并留下六个空目录，其中 `DIM1/data` 与 `data/functions` 来自专用世界初始化。现代端有独立回执入口。外环 210 个值只用于地形覆盖诊断。


## Forge 中央岛自然巢普查

在同一正式命令中给 `run-scout.py` 追加 `--census` 并换用新的 `--receipt-name`。仍在 fresh End 零区块时盲读并落盘整个中央框，然后按原框顺序请求全部目标和原生 2×2 填充所需邻块。只调用 `ChunkProviderServer.provideChunk`，不直接调用模组生成器、指定随机门槛、回填巢或手建瓦片。每个目标必须实际收到 End `PopulateChunkEvent.Post`，仍保持未 tick；最终块列与初始巢内 NBT 从现成区块内存只读，空目标保留。脚本复算分母、区块坐标、原生事件及归档 SHA；空的 Anvil 查询头不构成旧区块来源。外环绝不计入。

[主窗 R53 回执](../../../../work/forge-validation/receipts/end-census-ffd171-r53-02.json) SHA-256 `0fc456545a77402fab8dc75dccac9dff8910d56dc8db821a26641423eb92d4e3`，复放 `OBSERVED`、JVM 退出 `0`。141 个直接目标和邻块请求对应 141 个新块，113 个目标均实际完成原生填充；7 个紫颂巢和 11 只初始末影蜜蜂。磁盘区块加载、玩家与世界 tick 为零。近 983 万次 provider *入口* 计数包含已在内存的方块和光照查询，不等于近 983 万个区块，接受条件另核对唯一加载和填充分母。现代对端按自己的 fresh 世界复查同一中央框后才能比较；不用于证明末地全图频率。

## Forge 中央岛多种子复验

只使用以下两个已冻协议，顺序固定；不因短框、失败或零命中换 seed。`protocol.json`、无新参数的原 pilot 运行和复放不变。可选模式只接受相对 pilot 原始字节替换 `world.world_seed` 整数的文件；Python 预检及 JVM 各自核验指定 SHA-256，实际 Overworld/End seed 也须吻合。新回执复放只读归档中的协议与证词，必须给出下面独立预冻的 SHA，不能信任回执自报的 SHA。

| 顺序 | seed | 协议 | SHA-256 | 新回执名 |
| --- | ---: | --- | --- | --- |
| 1 | `0` | [`protocol-seed-0.json`](protocol-seed-0.json) | `022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148` | `end-census-ffd171-ms01.json` |
| 2 | `-7046029254386353131` | [`protocol-seed--7046029254386353131.json`](protocol-seed--7046029254386353131.json) | `4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59` | `end-census-ffd171-ms02.json` |

主窗沿用上面的 `-I "$s\run.init.gradle" openWorldEndScoutSrgProbeJar` 合批任务，使用更新的 SRG probe、同一份已核验的 SRG 生产包 `$port`、官方 FFD 1.7.1 `9983436`。在已有单槽内执行以下命令；先用第 1 组，只在确认子 JVM 已退出、证词已保存且槽已回收后才用第 2 组。例中的路径变量沿用前节。

```powershell
$launch = @('--java', "$jdk\bin\java.exe", '--gradle-home', $g,
    '--port-jar', $port, '--probe-jar', "$b\open-world-end-scout\srg\rb-open-world-end-scout.jar",
    '--ffd-jar', $ffd, '--scratch', "$v\run", '--census')

# 第 1 组。执行下方两条命令，再按需要切到第 2 组。
$seed = '0'; $sha = '022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148'; $r = 'end-census-ffd171-ms01.json'
# 第 2 组（只在轮到此 seed 时替换上述三变量）：
# $seed = '-7046029254386353131'; $sha = '4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59'; $r = 'end-census-ffd171-ms02.json'
python -B "$s\run-scout.py" @launch --protocol "$s\protocol-seed-$seed.json" --expected-protocol-sha256 $sha --receipt-name $r
python -B "$s\run-scout.py" --verify-receipt "$v\receipts\$r" --expected-protocol-sha256 $sha
```

`--protocol` 与 `--expected-protocol-sha256` 必须同时用于启动；复放只传 SHA，不传外部协议文件。`--census` 继续在同一 fresh 世界先冻结盲读完整中央框，再走原生填充及空行/居民核验。若中央框小于 64，`UNAVAILABLE(short_central_frame)` 不是零巢；其它失败也不补抽、不放宽足迹或超时。CLI 不实现新模式之外的自动批量运行。

**离线验证（不是实机样本）：** 本目录 21 项 Python 合约通过；JDK 8 `check-scout.py` 使用已有 mapped port classpath 只读编译、SRG 重映射并检查两个种子的 Java 协议、几何及原生计数入口。原 pilot scout-04 和 R53-02 census 用无新参数只读复放通过，R53-02 配新 seed SHA 被拒。未启动游戏、Gradle 或占槽。

两份新 seed 已由主窗运行并复放，见[末地多种子实测](../../docs/NATURAL_NEST_MULTISEED_RECHECK.md#2026-12-08-实测两组新-seed)。
