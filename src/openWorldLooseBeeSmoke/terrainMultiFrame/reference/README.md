# 固定 26.3 · Plains multiframe 地形探针

**只批准离线制品和协议，尚未启动、未调查任何新 lane。** 本入口只有 `build`、`check`、`verify`，没有 `run`、stager、slot 操作或玩家观察器。不改老 81 点 / ring320 源码、协议、制品与回执。使用父目录冻结的 4 seed × N/M/F ×12 点；每个现代 lane 独立 fresh Normal 主世界，按共同顺序使用主窗唯一槽，不能把三层合并成一次 JVM。`check` 也不检查或预留 slot；真实上槽许可永远在本工具之外。

## 缓存构建和离线复核

```powershell
$a = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke\terrainMultiFrame\reference'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$j = 'D:\java25'
$c = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$probe = "$v\tools\rb26-open-world-loose-bee-multiframe-terrain.jar"

python -B -m unittest discover -s $a -v
python -B "$a\run.py" build --java-home $j --client-jar $c
# 仅在目标不存在时导出；初次交付已导出。绝不覆盖或删除现成制品。
# python -B "$a\run.py" build --java-home $j --client-jar $c --jar-out $probe
Get-FileHash -Algorithm SHA256 -LiteralPath $probe
```

本次缓存重建与导出两次 SHA-256 均为 `4593c56ed1ac21d87d33bded3d2ecb3ed34be3b51c5a94cc06f787860f436680`。`frame.json` 和内嵌 `META-INF/rb-loose-bee-multiframe.json` 均为 `2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89`。固定前置为 `source-rebuild-26.3` 的预检/JDK 25/官方 client、NeoForge `26.3.0.46-beta`、RB `2.0.1-alpha.1`、Olympus `1.9.5` 及已审 runtime classpath/assets；核对 RB 的整个 exploded classes/resources 与固定 RB JAR。无 Gradle、下载、重建现代原仓、系统 TEMP 或额外实例。离线 JVM 只运行 ASM 及无 Minecraft 引用的协议夹具，专属 scratch 在既有 `$v\tmp` 内，运行完回收。

实际 `check` 要主窗提供**已独立固定 SHA 的双端 pinset**，不是从本次输出自签，也不代表运行授权。以下 `$pinset` 和 `$pinsetSha` 由主窗传入；目前只核验了参考包及真实缓存预检、12 格输入派生，未代建 pinset：

```powershell
python -B "$a\run.py" check --java-home $j --client-jar $c --probe-jar $probe `
  --seed-index 1 --band N --pinset $pinset --pinset-sha256 $pinsetSha
```

## 原生采样，不是世界分布/到达观察

- `MultiFrameScout` 用既有 integrated client 的 `createFreshLevel`，选 Normal、Survival、Normal 难度、结构启用、无 bonus chest/hardcore/commands。严格要求同一 canonical guard、固定 frame/旧公共 protocol 原字节、空 `saves`、三个 raw 输出均不存在。实际 Overworld 原生载入时核对 `ServerLevel.getSeed()` 和 `WorldOptions.seed()` 的 **signed long**，以及 integrated、未公开、同 server thread、固定 Normal noise generator 与 Overworld biome source。采样前后均须 `server_tick=0`、`game_time=0`、`chunk_holders=0`、`initialized=false`。
- 只从旧已实测 probe `1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8` 提取并**逐字节复用** `NativeTerrain.class` (`4ea873ebebe8b09d527f7dca5396d7de7028ca558f094025e68fe61b3f2fe806`) 与 `NativeTerrain$ColumnView.class` (`9c68a371292479b2d47bd96bc4666705655c03ba22d1eb13b6ce98bc9ae1a1b2`)。新的 `BlindTerrain.java` 只是两个 record/interface 及高度扫描的 ABI 小壳，不带旧种子、候选、选择器或旧入口类。以 `getBaseColumn` 的实际状态搜索地表，中心核实干燥全块支撑及脚/头两格的净空（邻列或越界上下文拒绝），`BiomeManager` 保留实际 zoom seed，经 level 的 uncached resolver 测中心脚与围窗列地表生境。ASM 检查固定引擎的 `LevelEvent.Load` 先于 spawn init、采样调用路径/计数/写入顺序，以及探针无 chunk 加载、spawn/实体读取和地形写入的直接调用。
- `FrameRequest` 驱动角色白名单及冻结顺序。一候选无论中心是否合格都读完整 52 列；`dry_clear`、中心精确 `minecraft:plains`、至少 39/52 才首选停止。12×52 全部实读且未合格才是 `UNAVAILABLE`；启动/边界/列读取等失败不是耗尽。现代高度是 pre-init base noise，不含完成后的铺面、结构、植被、玩家路径或可达性，不能把锚直接当到达证据。没有巢/蜂读取、到达/零到达结论，更没有玩家窗口或同窗正控输出。
- **零 holder 的边界仅覆盖采样。** 结束请求是原版 `Minecraft.stop()`；既有 ring 日志在 `COMPLETE` 后仍见 stock spawn-area preparation / saving。不能声称整个 JVM 无存档、零后续 chunk 或零 tick。在未来单槽接线前，主窗要确认允许这种**采样以后**的临时原版世界收尾；若要求整个 JVM 不得有后续世界写入，本制品不能证明该要求，不应签收或复用世界。

## 将来已有真实归档时的 host 交接（不是可运行入口）

`run.py` 的 `staged_files(report, lane, run_id, probe_sha, frame_raw, protocol)` 是纯字节推导，可供主窗后续接线，不创建目录或启动。它只从已审 `compact` preflight 去掉三条 Controller 属性，加入 `-Drb26.multiTerrain.{game,run,probeSha,seedIndex,band}`，用户名换成 `RB26_Terrain`。主窗拥有全局调度、fresh slot、重复尝试禁止、审计及实际退出确认。以后若另批：

- 同一现有 `...\forge-validation\run\rb-active-instance` 下，`java.args`/`spec.json`/`frame.json`/`protocol.json` 在槽根；`game/options.txt` 与 `game/.rb26-loose-multiframe` 按 `staged_files`，探针按固定 basename 放 `game/mods`，只此一个 diagnostic mod。guard 四行分别为 canonical UUID、frame SHA、`<seed_index> <band> <signed seed>`、外部 pinset 里的参考端 probe SHA，ASCII LF、末尾 LF。不传入任意坐标、seed 或旧默认种子。
- `MultiFrameScout` 从同一 `game` 以 `CREATE_NEW` 输出 `terrain.json`、`terrain-source.json`（均按共同格式）和 `terrain-runtime.json`（本端专属，含 active mods、准确 code-source 路径、count、两个实际 seed readback，与前两个 raw SHA 绑定）。须归档合流的 stdout/stderr 原字节为 `jvm.log`。一条 `RB26_MULTI_TERRAIN_RUNTIME <run-id> <runtime-raw-sha>` 必须夹在两个共同 marker 之间；出现任何 `RB26_MULTI_TERRAIN_ERROR` 则拒绝。只凭 `COMPLETE` 不得签收；主窗必须从实际 launcher 确认同一进程正 PID、exit 0，并先归档再回收槽。
- 一格用 `$v\receipts\<campaign>\<lane_id>\receipt.json` 及共同附件。`platform-receipt.json` **仅**含共同六个 identity 字段、`schema: rb26-loose-multiframe-platform/v1`、`child_pid`、`jvm_exit`、`files`。`files` 为下列相邻原字节的 SHA-256：`terrain-runtime.json`、`preflight.json`（原完整预检对象）、`java.args`、`spec.json`、`desktop.txt`（real private launcher 的 banner/PID/exit）、`frame.json`、`protocol.json`、`.rb26-loose-multiframe`、`options.txt`（已提交给 JVM 的 staged options 原字节，不是 shutdown 重写文件）。`jvm.log` 和两份共同 raw 由共同回执直接绑定，不重复放入 `files`。
- `verify` 在本机用同一固定 cache 路径和 Python/JDK 重新核对完整预检与真实包，重演共同 envelope，检查正确 lane、按字节的启动文件、精确 RB exploded code source、所载组件、读数、顺序及真实 desktop 退出记录。冷回放证明数据/字节互相约束，不提供宿主签名，不能代替主窗实际受管进程/槽审计。失败回执不能变为地形数据，也不会显示 platform pass。

批准并实际产生归档之后才有可执行的回放输入（示例首格只指定预定名称，不创建该目录）：

```powershell
$receipt = "$v\receipts\rb-loose-bee-terrain-multiframe-01\s01-n-reference\receipt.json"
python -B "$a\run.py" verify --java-home $j --client-jar $c --probe-jar $probe `
  --receipt $receipt --pinset $pinset --pinset-sha256 $pinsetSha
```

离线证据：参考端 17 项内存合约（精确前缀/耗尽、native 字节与 frame、计数和 seed、路径/模块、启动参数、guard、raw SHA、PID/退出与错误 marker 拒绝）通过；缓存构建的 ASM / 打包纯 Java 夹具通过。额外复跑共同 18 项及 JDK 8/25 测试通过。没有任何新地形、巢或蜂计数，没有伪造现场回执。
