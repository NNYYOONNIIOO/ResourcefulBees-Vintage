# Forge Nether Wastes：零区块 scout 交接

**主窗 R40b 已实测并复放，状态 `SCOUTED`。** 本入口只验证 Normal Nether 的真实初始化与可勘察选框，不抽样目标、不请求区块、不看方块或巢。`SCOUTED` 不是 `observed`，无普查分子、分母或跨端对照。冻结 [`protocol.json`](protocol.json) 的 SHA-256 为 `7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922`。

主窗 R40 Forge 回执 `nether-scout-ffd171-r40.json`（SHA-256 `718f7043595103813908aa89f580a7c866a96d176d54eff59625b9b55ddce4ac`）退出 1、收回槽，`scout:null`。同 stem 的 `.forge.log`（SHA-256 `80681c0746f0c9f9cc3ebb9234ec2a4634a211fe044922f19236dc6df5bc075f`）记录 `NetherScoutProbe.runtimeIdentity:216` 的 `IllegalArgumentException: URI is not hierarchical`。固定 LaunchWrapper 1.12 按资源连接 URL 建立 `CodeSource`，因此可能是 `jar:file:…!/<class entry>`，不能直接传给 `File(URI)`。R40b 只做 URL 解包，仍要求本机 canonical file 恰是已钉住的暂存 FFD JAR；只接受 JAR 根或对应 class entry，不读取任何远程 URL。三类来源、加载的 mod 来源、版本、SHA 和采样规则均未放宽。

## 命令：先离线核验，再由主窗合批

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$b = "$v\port-build\build"
$s = "$repo\src\openWorldNetherSmoke"
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
$g = "$env:USERPROFILE\.gradle"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"

python -B "$s\verify.py" pins --validation-root $v
python -B -m unittest discover -s $s -p 'test_*.py' -v
python -B "$s\check-scout.py" --jdk $jdk --gradle-home $g --build $b
```

**现有证据：** `offline_pins_match`（`runtime_observed:false`），22/22 Python 合约通过；JDK 8 编译、SpecialSource SRG 重映射通过。缓存的 2859 provider 字节在 SRG 名下验证四个栈无变化的首指令计数点（含 Forge `loadChunk(x,z,Runnable)`）；删掉该重载的反例和用 MCP JAR 当 SRG 的反例均被拒绝。CodeSource 离线检查重放普通 `file:`、JAR 根、LaunchWrapper class-entry URL（含空格和转义路径），以及同名异路径、错误 entry/嵌套、远程和无来源的反例。回执重放自测的帧、marker 和日志全部是内存构造，不是游戏输出。编译器、remapper 与 ASM 检查只用一个 `$v\tmp\nether-scout-offline-*` 临时项，已清理；没有保留离线 JAR/类或发布运行回执。这不证明当轮实际 LaunchClassLoader 接线、Normal 启动或选框大小。

主窗现有离线合批**只需添加** `-I "$s\run.init.gradle"` 和任务 `openWorldNetherScoutSrgProbeJar`。产物是 `$b\open-world-nether-scout\srg\rb-open-world-nether-scout.jar`，不要传同目录上一级的 MCP JAR。若要单独给出完整合批调用（仅主窗执行；有冻结生产 JAR 时可省 `reobfJar`）：

```powershell
$env:JAVA_HOME = $jdk
$env:GRADLE_USER_HOME = $g
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$s\run.init.gradle")
.\gradlew.bat @flags reobfJar openWorldNetherScoutSrgProbeJar
```

## 唯一 scout 实机入口（仅主窗确认槽空闲并授权后）

以下用尚未占用的回执名；如果候选产物已封存到别处，替换 `--port-jar` 为那个绝对路径。运行中不要替换 production、probe 或 FFD JAR。`--scratch` 传现有**父目录** `$v\run`，runner 自行租用唯一 `rb-active-instance`；不准备另一实例/世界，不放入 marker、region 或存档。只使用官方 FFD `1.7.1` 文件 `9983436`（SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）。

```powershell
$r = 'nether-scout-ffd171-r40b.json'
python -B "$s\run-scout.py" --java "$jdk\bin\java.exe" --gradle-home $g `
  --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --probe-jar "$b\open-world-nether-scout\srg\rb-open-world-nether-scout.jar" `
  --ffd-jar $ffd --scratch "$v\run" --receipt-name $r
# 子进程退出且回执发布后可独立重放（不查槽、不启动 JVM）；FAIL 回执请直接查阅日志。
python -B "$s\run-scout.py" --verify-receipt "$v\receipts\$r"
```

- FML 专用服 bootstrap 上实际创建新的 Normal `WorldServer` 与 `WorldServerMulti(-1)`，停在出生区准备/常规 server loop 之前。核验 `WorldProviderHell`、实际 `ChunkProviderServer.chunkGenerator` 的 FFD 类型、当次 `AUTO` 和同一对象的 XYZ 源（`generator.biomes == NetherGeneration.source(world)`，无 Nether API），以及 seed/结构/RB 配置、128 terrain 与 256 build 高度。没有新建独立 biome source；没有 block/terrain/entity 查询或显式存档。
- 只观察、不拦截或替代原生 provider 入口。四个 SRG 入口、chunk load / disk load / population 事件、两世界已加载数、tick 时钟和人数必须为零（入口与事件计数持续到收尾）。`SCOUTED` 附当次引擎 marker 和 lock 的原始字节；世界目录不得有 `.mca`，哪怕仅有空头。验证重放只校验档案绑定与合同，不能替代当时的目录审计或活 JVM。
- `.raw.json` 在干净窗口时含 9,216 行（`cz → cx`），每行三层、每层 16 个原始 FFD 生境索引及掩码，合计 442,368 次 XYZ 查询，另有 palette 和可复算的候选 `frame`。`SCOUTED` 只表示候选框达 128；`UNAVAILABLE/short_frame` 保留格点、不补抽；`UNAVAILABLE/preloaded_or_requested` 不发布 raw frame。两种均可退出 0，**以回执 `status/reason` 为准**。缺观察器、ABI/设置/footprint 错误或 JVM 非零为 `FAIL`，不是实测零。
- 按名在 `$v\receipts` 留主回执与 `<stem>.protocol.json`、`<stem>.witness.json`、`<stem>.raw.json`（如产生）、`<stem>.forge.log`（完整 stdout/stderr，如启动到该步），以 SHA-256 绑定；日志正常收尾行为 `[nether scout] COMPLETE <run_id> <status>`。端点前置输入校验失败不租槽，可能无回执。已确认子 JVM 退出才封存并回收；未确认退出或无法安全发布则保留槽，先处理诊断，不重跑。JVM 等待上限 360 秒，超时终止再等至多 30 秒；不是已测耗时。

## 后续正式 census：可在本目录接，当前没有入口

保留本 scout 命令/格式，另建 Forge census 入口和 `reference/` 端。在各自**同一 fresh JVM / 同一世界**中先重复原生零加载 scout，并独占写入、刷盘、绑定 SHA：原始 XYZ、候选框、SHA 排前 128 目标及 `cz → cx` 的一圈 halo 并集。必须早于首请求；本次 scout 归档不能直接作为下一世界的计划见证。两端保留原生 RNG 和物种目录；不足、预加载、未完成或归属不明则 `unavailable`，不是零。

| 侧 | 可复用思路与尚须实证的接点 |
| --- | --- |
| Forge 2859 / FFD 1.7.1 | 复用本 scout 的实际 provider/源身份、入口观察和 footprint。计划落盘后才提交原生 provider 请求；先证实 FFD 首次 `PopulateChunkEvent.Pre/Post` 和后续 `GameRegistry` 的 RB generator 已对每个目标完成、目标 `isTerrainPopulated`，并旁听实际成功放置归属（与最终位置/初始 BE 关联，排除结构）。`Post` 单独不够。halo 只作依赖；普查从已完成目标读取，不再请求或保存区块。 |
| 固定 `source-rebuild-26.3` | 可复用现有离线输入审计/独占启动 helper、自然写入观察思路，不动 Plains 或 LooseBee。先证实真实 Nether 的零 holder 窗口；必须核验当次 `NoiseBasedChunkGenerator` / Nether multi-noise 和同一 world 的 `RandomState`，以原生 block-position zoom + uncached resolver 作 XYZ 勘察。Plains 的 Overworld 加载时序不是 Nether 证据。冻结后原生 provider 才推进目标 fresh `FULL`、halo 至少 `FEATURES`，关联原生成功巢写入与最终存活/初始 BE；无可用的零 holder 时序不强拆或预造生境。 |

仅双侧真实完成后才给 `tools/world_distribution.py` 两份同协议的 `rb-world-distribution/v1`。每侧显式保留 128 个落点目标行（含真正空行）；非 Wastes 落点保留在总数/原始分布，焦点分母不变。不做坐标配对、全局率、parity 或 LooseBee/End 推论。

## 本次文件（全在本目录）

- `README.md`、`FORGE_SCOUT.md`；`verify.py`、`test_verify.py`（只额外允许原生空 `DIM-1/data` 目录，无新增允许文件；共享协议不变）。
- `run.init.gradle`、`run-scout.py`、`check-scout.py`、`scout_contract.py`、`test_scout_contract.py`、`offline/CheckProviderFence.java`、`offline/CheckStagedJarOrigin.java`。
- `java/com/teamresourceful/resourcefulbees/smoke/openworldnether/` 下 `NetherScoutProbe.java`、`ProviderRequests.java`、`StagedJarOrigin.java`、`launch/NetherScoutTweaker.java`、`launch/ProviderRequestAgent.java`。

## R40b 正式包的原生 scout

入口 R40 到达 `CodeSource` 身份检查后失败，无数据。R40b 处理 LaunchWrapper 的本地 `jar:file:…!/` CodeSource（仍验证实际生效的 JAR），使用候选 `594d2284a843af98fa88ba095d02b55ad044ba82b2d866d3569c7c385bd814ec`、scout `c407f0e791878f73ae947c3762b619de5f1ccae58b2bb03e9a5c0bf8c9408670` 与官方 FFD 1.7.1。真实 `AUTO` 启用了 FFD 原生 generator 与同一个 XYZ 源；**442,368 次**查询得到 **2,906** 个符合门槛的候选 chunk。四种 provider 入口、区块事件、已加载数和世界时钟始终为零，没有 `.mca`。主窗复放证词、原始选框和真写盘引擎标记后确认退出 `0` 并收回唯一槽。22 项离线测试通过。

[R40b 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-scout-ffd171-r40b.json) SHA-256 `d15258d3b29a0faf35f3cb6c008bffb3685dc8698cb787b06df102e298de624e`；[R40 失败回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-scout-ffd171-r40.json)另保留。只证明能用这份固定输入勘察，**未加载任何选定区块、未计巢，也没有现代端结果**。
