# Forge / FFD Nether Wastes：自然巢 census

本入口只做 Forge 2859 + 官方 Farmers Future Delight 1.7.1（Curse 文件 `9983436`）。它在**同一 fresh Normal 世界、同一逻辑服务端线程、同一 FFD Nether** 中先做零请求 XYZ 选框，再用原生 provider 普查，不读取 R40b 的旧帧或旧世界。固定 26.3 使用独立入口，两端各自完成并回放取证后可以汇总。有效普查以主窗可回放的 `OBSERVED` 回执为准。

## 主窗：编译、独占槽运行、回放

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$b = "$v\port-build\build"
$s = "$repo\src\openWorldNetherCensus\forge"
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
$g = "$env:USERPROFILE\.gradle"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
```

现有离线合批追加 `-I "$s\run.init.gradle" openWorldNetherCensusSrgProbeJar`。独立合编时也用同一验证根和 Gradle 缓存。

```powershell
$env:JAVA_HOME = $jdk
$env:GRADLE_USER_HOME = $g
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-XX:-UsePerfData -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$v\tmp -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$s\run.init.gradle")
.\gradlew.bat @flags openWorldNetherCensusSrgProbeJar
```

运行使用 `srg` 下的产物 `$b\open-world-nether-census\srg\rb-open-world-nether-census.jar` 和主窗已封存的生产包。

`$port` 为本轮选用的已冻结发布 JAR 的绝对路径，`$portSha` 为该包封存时记录的 SHA-256。主窗确认唯一槽空闲后运行；若示例回执名已使用，换一个未使用的 stem。不要在运行中覆盖任何输入。

```powershell
$r = 'nether-census-ffd171-r53.json'
python -B "$s\run-census.py" --java "$jdk\bin\java.exe" --gradle-home $g `
  --port-jar $port --expected-port-sha256 $portSha `
  --probe-jar "$b\open-world-nether-census\srg\rb-open-world-nether-census.jar" `
  --ffd-jar $ffd --scratch "$v\run" --receipt-name $r
python -B "$s\run-census.py" --verify-receipt "$v\receipts\$r"
```

runner 复用 stock classpath、pin/stage 和唯一 `rb-active-instance`。JVM 有 900 秒边界。槽回收要求确认进程退出以及完成回执和适用的 manifest 发布。回执旁的 `.protocol.json`、`.plan.json`、`.rows.json`、`.witness.json`、`.forge.log` 逐一哈希，缺失件不补造；验证回执不访问槽。只有 `OBSERVED` 才有分母与计数。`UNAVAILABLE` 可退出 0，但不代表观察到零；`FAIL` 先查完整 `.forge.log` 和 witness。无显式 save、常规服循环、玩家、tick 或网络监听。出具 `OBSERVED` 前检查下述 native footprint，回放时用 provider 分账复算允许的 region 坐标。

## 两个预冻结 seed（只换世界种子）

省略多种子参数仍使用原 pilot `1313166164` 和原回放规则，不改共享 `protocol.json`。新增两案复用 End 的 seed 顺序；runner 由 **Nether** pilot 的确切字节仅替换顶层 `world_seed`，不用 End 的协议文件，也不用任何旧帧、巢数或地形结果选种。

| 案 | 世界 seed | Nether 协议 SHA-256 |
| --- | ---: | --- |
| pilot（默认） | `1313166164` | `7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922` |
| ms01 | `0` | `919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc` |
| ms02 | `-7046029254386353131` | `7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d` |

`--world-seed` 和 `--expected-protocol-sha256` 必须成对。预检在占槽前校验 pilot、派生字节及指定 SHA；Java 从 JVM 参数取得期望 SHA，独立核对 staged bytes，并把 seed 改回 pilot 后重新核对原 SHA，任何其它字节改动都失败。仍校验正式包 SHA、原生 RB 类 entry/插桩和官方 FFD。回执、witness、plan（含 raw scout）、rows、manifest 均绑定选定协议，回放非 pilot 必须显式给同一 SHA。

使用原范围 `[-48,47]` 的候选、原生 FFD XYZ biome 源、同一个 fresh Normal 世界、零玩家和零 tick、原 draw/有限 provider 预算；128 个有效目标须逐行完整（合法的零结果是 128 个空行）。短帧、未完成或预算耗尽仍是 `UNAVAILABLE`，无分母、不能算零，也不换去第三个 seed 或扩大/重抽候选。

**主窗运行（依次复用唯一槽）**：沿用上节的 `$s`、`$v`、`$jdk`、`$g`、`$ffd`、`$port` 和 `$portSha`。可直接用下面的缓存 Java 8 离线 SRG sidecar；若该临时产物已经回收，用相同源码和上节 `openWorldNetherCensusSrgProbeJar` 重建并改用其产物。每案用新 receipt name，不覆盖现有回执。

```powershell
$probe = "$v/tmp/nether-census-forge-offline-6h2zq5t_/census-srg.jar"
if ((Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash -ne '7146a1210049932070ac18cbfba33b3bcada4887c19ac69a3073e75f0fd7e295') {
    throw 'Unexpected frozen Nether Forge sidecar digest'
}
$cases = @(
    @{ seed='0'; pin='919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc'; receipt='nether-census-ffd171-ms01-forge.json' }
    @{ seed='-7046029254386353131'; pin='7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d'; receipt='nether-census-ffd171-ms02-forge.json' }
)
foreach ($case in $cases) {
    python -B "$s/run-census.py" --java "$jdk/bin/java.exe" --gradle-home $g `
      --port-jar $port --expected-port-sha256 $portSha --probe-jar $probe --ffd-jar $ffd `
      --scratch "$v/run" --receipt-name $case.receipt "--world-seed=$($case.seed)" --expected-protocol-sha256 $case.pin
    if ($LASTEXITCODE -ne 0) { throw "Forge census failed: $($case.receipt)" }
    python -B "$s/run-census.py" --verify-receipt "$v/receipts/$($case.receipt)" --expected-protocol-sha256 $case.pin
    if ($LASTEXITCODE -ne 0) { throw "Forge replay failed: $($case.receipt)" }
}
```

**离线已验证，未运行新 seed 普查。** 31 条 Python 合约通过，含两案的合成 128 空行、交叉 seed/侧车替换拒绝和证据一致性；Java 8 编译、SRG 重混淆及原生 Forge/FFD/RB ABI 验证通过，实际 probe 协议校验能按 `long` 读取三个种子并拒绝错误 SHA、重哈希后的改规则/未冻结 seed。三案使用实际 R54 发布包、FFD 1.7.1 和新 sidecar 的 runner 只读预检均通过，既有 R54 pilot 回执仍可回放。无新 seed 的实际候选数、巢数或普查结果。

## Forge manifest 与两端汇总

`OBSERVED` 回执另发布同 stem 的 `.manifest.json`，例如 `nether-census-ffd171-r53.manifest.json`。manifest 采用 `rb-world-distribution/v1`，保留 Forge 原生帧、冻结 draw seed/count，以及按抽样顺序排列的全部 128 个目标区块（含空行）。每个现存巢保留 `pos`、legacy `biome`、去掉命名空间的 `ffd_biome`、原始块 ID `material`，以及按原顺序保存的 `occupants` 种类（含重复）。`transient_placements` 与初始计时仍在 `.rows.json`。

`--verify-receipt` 核对归档证据 SHA-256，复算冻结计划与读数，再以回执文件的实际字节 SHA-256 和计划 SHA-256 重建 manifest 并逐字节比较。正常回执本身继续记录原始文件哈希，manifest 单向绑定回执。`OBSERVED` 缺 manifest 或内容有改动会拒绝验证。`UNAVAILABLE` 和 `FAIL` 只出回执与已有原始证据，旁边出现 manifest 同样会被拒绝。

等 Forge 回放显示 `OBSERVED`，且现代端回放显示 `observed`，再运行共享汇总器。下例使用上面的 `$r`。

```powershell
$modern = "$v\receipts\rb26-nether-wastes-census-02"
python -B "$repo\src\openWorldNetherCensus\reference\run-reference.py" --verify-receipt "$modern\receipt.json"
$forgeManifest = [IO.Path]::ChangeExtension("$v\receipts\$r", '.manifest.json')
python -B "$repo\tools\world_distribution.py" --forge $forgeManifest --reference "$modern\manifest.json"
```

两端各用自身的原生生境帧。汇总分别按每 100 个已完成区块报告所有着陆和 Wastes 着陆的计率。这是单种子、首轮原生生成的描述性对照。

## 取证边界

- 使用冻结的 [`protocol.json`](../../openWorldNetherSmoke/protocol.json)，SHA-256 `7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922`。同目录外的原 scout、R34、生产源保持不变；编译 sidecar 时原样纳入 scout Java。采样只读生成器所在的同一 `NetherBiomeSource`：FFD `AUTO` 真实选 `modern_nether_v1`，没有 Nether API、列生境或新造源。进入 provider 前独占写入并 flush 计划，契约重算 9,216 块的全部 XYZ 原始掩码、阈值、SHA-256 排名及 Z-major 的 128 目标 + 去重 halo；计划字节哈希绑定读数和回执。
- 只直调计划内的原生 `ChunkProviderServer.provideChunk`，让 Forge 触发原生 population 和 RB 生产放置。四条 provider 入口均带坐标和类型分账，包括计划内和原生外溢区块。128 个目标各自须验证新载入及两段生成；任何 Anvil 读入、覆盖缺失或读表期间的 provider 调用都使 census 无效。
- 从固定 FFD `ChunkGeneratorNether.populate` 的 `Pre → fortress/bastion/ruined portal/decoration → Post`、以及 Forge `Chunk.populate` 的后续 `GameRegistry.generateWorld` 回调，逐目标关联 fresh `ChunkEvent.Load`、真实 FFD Pre/Post、生产 `NaturalBeeNests.generate` 的入口与完整返回。Sidecar 复用 R40b 的 `StagedJarOrigin` 检查 `NaturalBeeNests` 的 `CodeSource`，并从该 staged JAR 读取原始 class entry 复核 SHA。runner 启动前和退出后核对整包哈希。挂钩不消耗 RNG、不写方块或 BE。
- 成功写入分支在 `seedOccupants` 返回后记录原现场，最终从已加载块直接扫描每目标 `[0,256)` 的 65,536 位置，读现有 tile map，不再次请求 provider。FFD **terrain 128 ≠ build 256**；生产搜索窗 `[10,245)` 不改。输出每目标一行（包括无巢），记录原块 ID、XYZ、实际 FFD 着陆生境及 legacy 注册投影、初始居民与 timing。非 Wastes 着陆保留在原始表和全着陆总数，只有实际 Wastes 着陆进 focal 分子；初始放置后消失的记录单列，不计现存巢。
- 不从栅内位置、同名块、空 BE 或结构距离推断归属。静态扫描官方 FFD 中 1,026 份内置结构 NBT 未找到 RB tier-nest ID，所核发布 JAR 唯一含该 ID 的模板是 Overworld 村屋；这不是实机结构不存在的证明。若现场出现不能归属的现存巢、目标未完成或原始 BE 不匹配，本入口不给有效 census，不猜测排除、不报零。

## R48 插桩校正

R48 在 provider 请求前退出 1。已加载类来自 staged RB JAR，原始 `NaturalBeeNests.class` 的 SHA-256 为 `5d6d03023c8b4196e364b31dff64a1d7eba108f0f269f500ccaa5b896e3dd486`，JVM agent 收到 LaunchWrapper/FML 处理后的字节 SHA-256 为 `29e36475ed6764dc53289bff190a5a55426fc9c2e5d363059ef77872d0663b67`。两者在旧探针中被误当作同一份字节。R48 没有进入普查。

修复后的 witness 和 `RB_TRACE` 日志分别保留 `rb_jar_entry_sha256`、`rb_trace_input_sha256`。探针读取已定义类上只有成功插桩才会生成的 synthetic 字段来确认挂钩，字段名绑定实际 transform 输入 SHA。观察到 `OBSERVED` 仍要求每个目标存在 FFD Pre/Post 和 RB 实际入口及返回。回放检查原 entry SHA 对应回执的 `rb_generate_class_sha256`，同时核对 witness 和日志的两份 SHA。

独立 Java 8 检查使用 R48 同一发布包及缓存中的真实 Forge 2859 字节转换器，复现了完整的 `29e36475…` 输入 SHA。该输入经新 agent 织入和 ASM 校验后，还用实际 `LaunchClassLoader`、新 `-javaagent` 和 `-Xverify:all` 验证了已定义的类、synthetic 字段与 JAR `CodeSource`。此检查未初始化生成器、未启动游戏或请求区块。

## R52 预算修复与文件足迹

R52 封存为 `receipts/nether-census-ffd171-r49.*`。实机以 442,368 次 XYZ 查询得到 2,906 个候选，冻结 128 个目标与合计 980 个直接请求；冻结前 provider、载入、population、tick 均为零。正式阶段在第 42 个请求 `(33,-45)` 命中旧的 200 万入口上限。失败栈显示 FFD 1.7.1 的 `NetherFeaturePlacement.Context.get` 先通过已加载检查，再经 `World.getBlockState → ChunkProviderServer.provideChunk → loadChunk(int,int) → loadChunk(int,int,Runnable)`。固定 Forge 2859 的 null-callback 已加载分支照样经过这三层，随后直接返回已有块。另由固定字节码可见，FFD `Context.set` 走 `World.setBlockState`，Forge 的光照重算反复调用 `getBlockState` 及通过已加载检查的 `getLightFor`。R52 的失败栈定位在装饰取块，未按用途采集光照占比。

- 仍观察原四个入口并保留 8,192 个坐标和 200 万次工作入口上限。只有同一服务端线程、同一 provider、已见该坐标的 fresh `ChunkEvent.Load` 且 `chunkExists` 确认仍在 map 内的无回调入口，才可能计入单独的 1.92 亿命中上限。直接首入口、非空回调、未载入路径和 `loadChunkFromFile` 仍计工作。观察使用纯 `containsKey` 分支，原生 `getLoadedChunk` 继续负责其原有的 `unloadQueued` 行为。JVM 时限仍为 900 秒。
- 回执重算按坐标与入口的两类合计，并与独立 provider 总计数、每个计划请求和 fresh load 序号对齐。外溢依赖单列。128 个目标仍逐一要求 FFD Pre/Post、RB 实际调用和完整返回，最终巢和居民仍需原始成功放置证据。
- 文件白名单沿用 scout 的 stock `session.lock`、`data/ffd_nether_generation.dat`（`modern_nether_v1`）与预期空目录。census 另允许 `DIM-1/region/r.<chunkX >> 5>.<chunkZ >> 5>.mca`，每个须恰好 8,192 个零字节，且坐标对应有计费的 native Anvil load/lookup 入口。两个零扇区是每个文件的长度，R52 冻结计划已横跨 16 个 region。多一扇区、任意非零字节、其他维度或无入口证据的 region，以及实际 chunk 数据均拒绝。空查询头只证明创建了 Anvil 空文件，population 另由运行见证核验。
- 离线正例直接调用缓存中固定 Forge 的 `RegionFileCache.getChunkInputStream` 查询 `(33,-45)`，得到 `null` 和 `DIM-1/region/r.1.-2.mca`，实际文件为 8,192 个零字节，SHA-256 `9f1dcbc35c350d6027f98be0f5c8b43b42ca52b7604459c0c42be3aa88913d47`。配合 R40b 归档的原生 lock/marker，实际文件扫描与回放白名单均接受；同一正例在 scout 阶段或无 region 入口证据时拒绝。证据在验证根 `tmp/nether-census-forge-offline-e79ue3om/native-region-footprint.json`。此检查只加载 RegionFileCache，无世界启动。

## 离线证据（不租槽）

```powershell
python -B -m unittest discover -s $s -p 'test_*.py' -v
python -B "$s\check-offline.py" --jdk $jdk --gradle-home $g --build $b --port-jar $port `
  --scout-raw "$v\receipts\nether-scout-ffd171-r40b.raw.json"
```

已通过 27 条离线合约，包含完整抽样、全空结果、原始块与有序居民、非 Wastes 着陆和 transient 排除，以及回执改字节、manifest 改计量明细或计划绑定、缺失侧车、非 `OBSERVED` 误带侧车等反例。Java 8 用现有 Forge 2859 / FFD 9983436 MCP 缓存编译、SpecialSource 转 SRG、拒绝 MCP sidecar。ASM 验证四条 Forge provider 入口和 RB 成功分支/每个返回；在先改变 class 的源文件元数据、使输入 SHA 与原 entry SHA 不同的条件下，RB 插桩、synthetic 字段和 ASM 验证通过。破坏 Forge 回调 ABI、改变 RB 成功分支或重复插桩均被拒绝。固定 FFD 和 Forge 字节码验证上述调用顺序。`FFDHeightHooks` 的兼容层仍委托同一个 Forge `GameRegistry.generateWorld`，因此原生回调的栈检查保留。R40b 的 scout 回执已独立复放（SHA-256 `d15258d3b29a0faf35f3cb6c008bffb3685dc8698cb787b06df102e298de624e`）。以其归档原始帧离线核对 Java draw 和 Python 复算，两者得到 2,906 候选、128 目标和 980 请求。R52 的归档仍复放为 `UNAVAILABLE/native_budget`。预算分账候选的实机复测见下节。离线产物只在验证根的 `tmp/nether-census-forge-offline-*`。未使用共享 Gradle 或游戏槽自跑。

## R53 正式包实测

以归档 R53 发布包 `c46c324e3f75567a2bb817e17ffcca85d9d2f04f70378521b857ca22134fd982` 和官方 FFD 1.7.1 运行。442,368 次 XYZ 查询给出 2,906 个候选；128 个目标的原生生成均完成，980 次计划直接请求外另见 11 个原生外溢区块。原生入口共 87,543,603 次，其中 87,540,630 次是已加载区块命中，仅 2,973 次计工作；16 个 Anvil 文件均为零头，无实际区块写入。JVM 退出 `0`，回放后回收唯一槽。

| 平台 | 原生候选区块 | 完成的目标区块 | 荒地巢 | 有巢目标区块 | 初始居民 | 每 100 区块巢数 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Forge 2859 + FFD 1.7.1 | 2,906 | 128 | 35 | 33 | 50 | 27.34375 |
| 固定 26.3 | 2,905 | 128 | 25 | 25 | 37 | 19.53125 |

Forge 的居民为猪人蜂 18、下界石英蜂 18、金蜂 14；固定 26.3 为 11、14、12。两端都没有空巢，Forge 无 transient 放置。此表从各自的原生抽样帧（世界种子 `1313166164`）计算，区块不是配对样本；不据此认定概率相同或调整生成率。现代端 `census-01` 的 `unavailable` 不是零；入表的是 `census-02` 的完整结果。

- `receipts/nether-census-ffd171-r53.json`：`8049b7ddbe92e3419da1b5c273b3f414fa7e995bcf6ba0aaa611ef6423c0fac2`，独立回放 `OBSERVED`。
- `receipts/rb26-nether-wastes-census-02/receipt.json`：`a9539f413a14908c9bfdc763798f767637f0a68c4c8b41a2a4d52d168abc078d`，独立回放 `observed`。
- `receipts/nether-census-r53-vs-rb26-02.json`：`4bcc62f6cf0002e48a19e408da968f0a5907b346bff0092b5b8ad0c4a82aa2b7`，从两端 manifest 重算同表。

## R54 RNG 修正后的正式包回归

同探针、同 Forge / 官方 FFD、相同协议对 R54 发布包 `6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149` 再采 128 目标，仍为 35 巢／50 蜂，JVM 退出 `0`。主窗对比两次归档，除 run ID 和依赖于该 ID 的 plan SHA，原始证据的所有目标记录、居民时间、provider 账目和实际载入顺序均相同。它是 [RNG 顺序修复](../../../docs/NATURAL_NEST_RNG_PARITY.md) 的下界回归，不证明固定 26.3 同率。`receipts/nether-census-ffd171-r54-01.json` SHA-256 `df9065f23e9dcde60056c251a33d9b448689fa3295246348e9794a6f632269a0`，已独立复放并回收唯一槽。

## R54：两个预选 seed 的 Forge 实测

Forge `14.23.5.2859`、官方 FFD `1.7.1 / 9983436`，同一冻结 R54（`6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149`）和 [Java 8 SRG sidecar](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/nether-census-forge-offline-6h2zq5t_/census-srg.jar)（`7146a1210049932070ac18cbfba33b3bcada4887c19ac69a3073e75f0fd7e295`）。两次原生世界运行正常退出、SHA 回放为 `OBSERVED` 并回收唯一槽。各有 128 个完整目标区块；右侧零行与初始居民数从原始落点行复核，不把跨入灵魂沙峡谷的巢计作荒地巢。

| 案 | 原始目标数 | 最终落点为荒地：零行／巢／初始蜂 | 所有原生落点：零行／巢／初始蜂 | 回执 SHA-256 |
| --- | ---: | ---: | ---: | --- |
| `ms01` | 128 | 97 / 37 / 50 | 96 / 38 / 52 | [4501e356ae9fbcbc5e81ae865d82d6948a4d3ad07042c1520a93ed9d0610e649](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-census-ffd171-ms01.json) |
| `ms02` | 128 | 100 / 29 / 41 | 100 / 29 / 41 | [769190caa2255a340a97911a533751523f081430f520d53e73878e47fc693c41](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-census-ffd171-ms02.json) |

这里只签 Forge。现代端用自己原生的地形和生境选框；不将这两份 Forge 普查或旧单 seed 对照当作新两端数据。
