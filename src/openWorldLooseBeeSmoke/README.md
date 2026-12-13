# Forge 2859 原生野蜂窗口：只读 observer

**可离线合批；尚未启动客户端，也没有野蜂分布样本。** 仅提供独立 SRG 诊断模组、冻结计划/原始见证合约和离线检查。范围是 **Forge 1.12.2-14.23.5.2859 + 官方 FFD 1.7.1 Curse 9983436，普通主世界 Plains 单锚点、本地正常集成服、单个真人生存玩家**。不提供自动化上线或玩家控制，不进入生产 JAR。不改 R34 普查器、原版/FFD/RB transformer、刷怪候选、RNG、pack/cap、方块、实体、时间、天气、chunk ticket、事件取消或结果。没有 Java agent、发包器、假玩家或新的启动器。

## 这个见证到底证明什么

1. `FMLPostInitializationEvent` 注册被动监听（没有同时提供两个显式 JVM 路径属性时不启用；只给其一则记错误、不注册）。Forge 2859 的 `FMLCommonHandler.bus()` 与 `MinecraftForge.EVENT_BUS` 是同一总线。只在同一 `WorldServer` 实例/服务器线程配对 `WorldTickEvent.START/END`。从同一活的联网 `EntityPlayerMP` 到场且锚点块确实发给该玩家后，才可能开始；要求原生 Netty 本地连接且集成服未开放 LAN；排除 `FakePlayer`、旁观、睡眠、骑乘以及不在生存模式的实体。验证 Overworld/Normal 预设、Normal 难度、固定 seed `1313166164`、原生结构、FFD 现代村庄、自然巢开启/占用上限 2、可选开发者和赞助者蜂开启、原生刷怪与昼夜/天气规则。窗口期间在 START 和 END 都重验单玩家、同一对象/精确 XYZ、有效视距 10 和锚点已发送，不拉块或修改设置。这里只证明锚点就绪，不声称半径内各块均有票或都合资格。
2. 只认最近一层 `EventBus.post` 之后紧接的 **SRG** 栈：`World.func_72838_d → WorldServer.func_72838_d → WorldEntitySpawner.func_77192_a → WorldServer.func_72835_b → MinecraftServer.func_71190_q → MinecraftServer.func_71217_p → IntegratedServer.func_71217_p`。这要求 `spawnEntity` 由正常世界刷怪直接调用，不是已有原生刷怪栈内另一个监听器的嵌套事件。只收半径 128 内 RB 蜂和确切的原版 `EntityBat`。磁盘 `WorldServer.loadEntities`、chunk-gen `func_77191_a`、巢释放、繁殖、命令、登录以及没有真实 world tick 的手调 spawner 都不匹配；不以类名包含 `WorldEntitySpawner`、事件名或 `isCanceled` 代替链路。
3. Forge 的 `EntityJoinWorldEvent` 先于 chunk/世界列表/UUID 表插入。监听时要求不是 `forceSpawn` 且 UUID 尚不在表中；记下**加入时**的位置、生境、物种和 UUID，不以实体活动后的坐标代替。`MinecraftServer.func_71190_q` 在 `WorldServer.tick` **和实体更新以后**才发 END。在 END 的 LOWEST 监听点复查最终 cancellation 与 `WorldServer.getEntityFromUuid`：UUID、同一个 Java 对象、同世界、还活着且进了 chunk 缺一不计到达。取消、消失、替换和不再存活都单列，不能拿 WorldSpawner 的返回值反推出生。正文事件时钟用配对的 START 值；Forge 世界总时钟是在本次 spawner 之后加一。不是同 tick 曾插入后又消失的完整计数；也没有检测所有 END 监听器之后或未来 tick 的存活。
4. Overworld 生境读的是已经初始化的原生 chunk **列** biome 字节（不是 FFD Nether 三维分类）。`getLoadedChunks()` 只返回现有 map 的 values，`getBiomeArray()` 只读取 backing array；不会用 `getLoadedChunk()`（Forge 会清 unload 标记），也不用 `World.getBiome()` / `Chunk.getBiome()` 懒填缓存或 provider 请求。找不到实体所在列的已加载 biome，或读到未初始化的 255，整窗失败，不丢掉嫌疑行。保留真实落点即便在 Plains 边界外的另一生境；半径按向下取整后的方块 X/Z，Y 不决定边界。
5. 首个满足上述条件且处于**自然晴天早晨**（day tick `[0,1000)`）的 START 开始。先保留 1,200 个世界 tick 的预热居民，记最后一个预热 END 仍在区域内的加载实存 RB 总数；随后记录 6,000 个连续世界 tick `[start,end)`。当前最小切片没有周期居民截面。真实游戏不暂停、不移动、不清实体、不选好成绩再补跑；不干预天气。按 20 TPS，单个已开始的窗口约 **6 分钟**，不含正常启动/走到锚点/等待合格天气和早晨。它测的是世界 tick，不是壁钟；无 tick 的菜单时间不算暴露。主窗须预先冻结等待预算，到期未开窗不可用，不改时间或锚点补救。

`verify` 的 **OBSERVED** 需要完整窗并至少有一只经过 END 复查的 RB 或原版蝙蝠。后者为 ambient 正控，不计入 RB 到达；只有蝙蝠而无确认 RB 时，才可填真实零。没有确认 ambient（含只有被取消/消失的候选）为 **UNAVAILABLE**，不输出分布 `data` 或可比较分母。`ABORTED`、截断、错运行/哈希、缺 tick、非原生栈、错 Forge/FFD 或 drift 拒绝，不能归作零或假装有暴露。保守正控不代表每个 tick、每块、每一包都可刷；也不证明 pack 预算、类别上限、出生率、密度或两版本 parity。

离线 `CheckNativePath` 用缓存 SRG 类、官方 FFD 原封 JAR 和当前 release RB 对照上述边：检查 `World`、`WorldServer`、`MinecraftServer`、`Chunk` 经 FFD 静态变换后的相关调用/读取和正常 FML 顺序；检查 FFD/RB 两种 spawner 变换顺序仍保留插入入口；对堆栈分类器喂原生形状及最近总线嵌套、chunk-gen、MCP、命令和截断反例。只在离线 Java 主程序处理类字节，不启动 Forge 游戏，也未动态见到实际加入。R25 `loose-bee-budget-production-ffd171-r25.json`（18 路，通过，world time 0、关闭结构、脚本引导候选）只用于受控组数/上限参考；不读签为分布样本。R34 的人口普查壳没有真人或世界 tick，不能开启此窗。

## 文件与合批边界

| 文件 | 用途 |
|---|---|
| `java/.../LooseBeeRecorder.java` / `NativeJoinPath.java` | 独立诊断模组；只读观察和 SRG stack 归因 |
| `contract.py` / `test_contract.py` | `check-plan` 和 `verify`；正例、不可用、反例以及既有分布 `data` 形状测试 |
| `offline/check_java.py` / `CheckNativePath.java` | Java 8 编译、缓存 Forge ABI 与 FFD/RB 静态边、SpecialSource 重映射；验证根 `tmp` 下独占 scratch，退出回收 |
| `build.init.gradle` | 仅 opt-in sidecar 编译与重映射；无 production 或 shared Gradle 修改 |

请主窗把下面的 `-I` 和 `openWorldLooseBeeSrgProbeJar` **追加到同一次**现有离线 Gradle 调用，保留已需的其它任务。输出为 `$b\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar`；`build` 的普通生产路径不包装 probe。独立的仅探针构建示例（尚未由本任务运行 Gradle）：

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$flags = @('--offline', '--no-daemon', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$repo\src\openWorldLooseBeeSmoke\build.init.gradle")
& "$repo\gradlew.bat" @flags openWorldLooseBeeSrgProbeJar  # 从 $repo 工作目录执行
```

不占槽的验证（不产生可投放 JAR）：

```powershell
python -B -m unittest discover -s "$repo\src\openWorldLooseBeeSmoke" -p 'test_contract.py' -v
python -B "$repo\src\openWorldLooseBeeSmoke\offline\check_java.py" `
  --jdk "$env:JAVA_HOME" --gradle-home "$env:GRADLE_USER_HOME" --build "$b" `
  --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" --ffd-jar $ffd
```

## 交给主窗的正常客户端接线（尚未接线或获槽启动）

- **不能直接调用** `src/openWorldBeeSmoke/run.py`（绕过真实服务器循环和登录）、`src/looseBeeBudgetSmoke/run-release.py`（受控夹具）或 `src/colonyGuiSmoke/run-release.py`（控制器 flat 自动化、私有桌面、fixture 退出/回执）；换探针而不换最后一个 runner 的动作和验收，也会卡在菜单或等错标记。`runClient` 的 MCP dev 名称同样不能证明 SRG 堆栈。本切片只接可由真人操作的**正常 stock release 客户端**；若现有桌面启动器不曝露交互，先解决主窗的同槽交互入口，不能拿 FakePlayer、自动脚本或无窗头启动作替代。
- 主窗可复用现有 stock preflight/本地资源器：`src/smoke/fixtures/honey-boating/stage-release.py` 的 `organize(cache, installer, profile)`/`stage(...)`，以及 `src/smoke/tools/runtime_slot.py` 的共享槽生命周期。只有授权后在唯一 `work/forge-validation/run/rb-active-instance` 里，使用现有 stock Forge client/Java 8 命令 `net.minecraft.launchwrapper.Launch --tweakClass net.minecraftforge.fml.common.launcher.FMLTweaker` 和同一套缓存客户端、assets、natives、home、tmp、日志。保留普通 client 参数（`--gameDir`、`--assetsDir`、`--assetIndex`、版本、游戏会话）并能从可交互界面自然进入世界；不复制旧启动器的探针属性、自动 UI、等待 verdict 或默认私有桌面。只放入冻结 release RB、官方 FFD 和本诊断 SRG JAR，不加载其它 mods/coremods、Java agent 或 fixture 脚本。主窗的宿主回执另核对 Forge **universal** 与 `vanilla_client` SHA-256（使用共享汇总器的 pin；installer 哈希不是 universal）。observer 自己核对活动模组清单、Forge 版本和实际 FFD/RB/诊断模组来源 JAR 的哈希，不替宿主证明其余启动输入。
- **测量前**冻结双方共同的野蜂协议（含 seed、配置、锚点勘察方法/候选顺序、几何、等待预算和白昼策略）；R34 的 population-only 协议不能冒用。同一 seed 两侧独立勘察，不共享锚点坐标。主窗只用自然列/地形预选可步行、安全、不用改块的锚点，不看巢或蜂结果。可约定对预定锚点按圆内 `dx,dz ∈ {±16,±48,±80,±112}` 的 52 列采样，至少 39 列是 Plains；保留原始列样本与候选决定。observer 合约只验证 totals 至少 75%，现场另核对锚点脚下列确为 Plains，不把 totals 当成独立的盲勘察证明。
- 计划为 UTF-8 无 BOM 的新 JSON。使用稳定且不复用的存档目录名、当次 UUID、真实 hash/坐标/勘察数。下面仅是**形状示例，不是可运行计划、不是坐标推荐或观测**：

```json
{
  "schema": "rb-forge-open-world-loose-bee-plan/v1",
  "run_id": "f343881f-6426-4a9b-a24c-e84a7c11dc84",
  "world": "rb-forge-normal-plains-01",
  "anchor": [-32, 67, 32],
  "survey": {"cells": 52, "focal_cells": 39},
  "port_sha256": "<frozen release JAR SHA-256>",
  "probe_sha256": "<frozen SRG observer JAR SHA-256>"
}
```

- 正常启动前在槽内绑定绝对 `$plan` 及**未存在**的 `$raw`（不要指向已归档回执）。CLI 预验后保留计划原字节。把下面两个属性加入 client JVM 参数，位于 `-cp` / main 之前：

```powershell
python -B "$repo\src\openWorldLooseBeeSmoke\contract.py" check-plan --plan $plan
# 在获授权的主窗客户端命令内，作为两个字符串参数：
$observerOptions = @("-Drb.openWorldLooseBee.plan=$plan", "-Drb.openWorldLooseBee.witness=$raw")
```

- 在该槽创建与 `world` 同名的全新 **普通** seed `1313166164`、Normal 难度、结构开启、生存、不允许作弊、无奖励箱。进入世界前把普通视频选项的渲染距离设为 10；实际登录后用正常行走到约定的脚部方块坐标，勿建平台、垫块、强载、传送、调时间/天气、预置/清除实体、套用存档、清空预热居民或新开 LAN。位置必须稳定；自然扰动若让玩家在采样边界偏离，记录失败，不在同一 JVM 重新 arm。日志与 PID、原始 witness 哈希及正常退出的绑定，见[主窗归档冷验](INTERACTIVE_SLOT.md#收槽与归档冷验)。`WINDOW_COMPLETE` 仅表示提取结束，**不是**结论或 JVM 已退出。`WINDOW_ABORTED`、`DISABLED`、无文件、超时都不得当作 OBSERVED。observer 不调用 `exitJava` 或停止游戏；主窗正常退出并确认进程结束，再归档/清槽（真实世界会合法写存档，不沿用 R34 的只读世界文件白名单）。
- 建议在 `$v\receipts` 同 basename 归档 `*.protocol.json`、`*.plan.json`、`*.witness.json`、`*.forge.log` 和主窗 `*.json` 宿主回执（输入、计划、证词、日志哈希、fresh save/盲勘察、实际命令与出槽确认）。然后用归档副本运行：

```powershell
$base = "$v\receipts\open-world-forge-plains-loose-01"
python -B "$repo\src\openWorldLooseBeeSmoke\contract.py" verify `
  --plan "$base.plan.json" --witness "$base.witness.json"
```

CLI 只写 stdout；结构或绑定错误退出 2、不输出报告。它**不签发宿主回执/manifest**，不证明 JSON 真的来自该 JVM。只有主窗对实机来源/日志/协议/控制核实且成功退出后，才可把 `OBSERVED.data` 组入现有 `rb-world-distribution/v1` 的 `overworld/plains` 野蜂条目，`receipt_sha256` 指独立宿主回执，`plan_sha256` 指原计划。`UNAVAILABLE` 只有原因、不能拷贝诊断计数进分母；实际没有开窗也不是零。与 R34 的巢证据宿主或协议不同，分开清单；不要合并老回执。单窗结果只是该 seed、该锚点和该暴露窗口的到达描述，不能按跨版本坐标配对或断言分布等价。

**主窗独立核验：** 21 项 Python 测试通过，合批的 `openWorldLooseBeeSrgProbeJar` 成功，产物 SHA-256 `3fa18227c4ff4e800c191ca854cca7f95be6043334d92da24cdc6041156fad3f`。生产 JAR 和 sidecar 分开，这只确认已构建 recorder，不是原生世界开窗证据；目前没有合格的野蜂到达清单。
