# R75 自然出生探针侧车

**用途：** 为 Forge 1.12.2 的真实世界观察准备被动 probe、离线契约和配对 fixture provisioner。它记录原生世界实体刷怪器调用栈中的 Resourceful Bees 蜂与原版蝙蝠候选，并在该服务端 tick 结束后复查实体；它不调用人工 `CheckSpawn`，不造蜂、不放置方块、不主动加载区块，也不修改生产类。

本目录是可独立带入普通客户端的 sidecar 源码。固定运行输入为 Forge `14.23.5.2859`、官方 Farmer’s Future Delight `1.7.1` Curse 文件 `9983436`，seed `1313166164`。侧车与正式包分别构建；不能把 Gradle 打包或 Python 回归当成游戏观察。

## 文件

- `probe/.../R75NaturalSpawnProbe.java`：只在两个 JVM 属性都存在时注册观察器；默认不启用。
- `probe/.../NativeJoinPath.java`：要求 Forge 2859 的原生 spawner 到世界 tick 的精确 SRG 栈。
- `probe/mcmod.info`：客户端 mod 元数据；活动模组还须满足 Java probe 的固定白名单。
- `build.init.gradle`：将待观察的 SRG 侧车打到现有验证构建目录，独立于正式包。
- `provision.py`：校验准确的 Java 8 SRG probe、metadata 和现有双端 binding，再生成 R75 plan 与 pair manifest。
- `handoff.py`：复核两份已归档盲勘察，阻止缺锚点/过期 Port 的错误配对，或冻结单槽串行队列；只做离线校验和新文件写入，不拥有启动入口。
- `SINGLE_SLOT.md`：主窗输入现状、命令、真人步骤、串行交接及证据边界。
- `contract.py`：冻结 plan 校验、原始 witness 冷重放与只报告观察计数的 checker。
- `test_contract.py` / `test_handoff.py`：合成计划、witness、JAR 与单槽队列的离线回归。
- `check_java.py`：只用已有缓存直接编译、重映射和检查侧车；不调用 Gradle 或 Minecraft 入口。

新一轮盲选预登记、制品钉扎和冷门禁见 [NEXT_FRAME.md](NEXT_FRAME.md)；不改变下述原框。

## 固定观察协议

Probe 在启用时核对计划中的 seed、RB/FFD/probe 文件 SHA 和固定窗口参数；fixture/冷重放契约另外绑定 Forge 与 26.3 两侧原始计划及勘察证据。世界须为普通 Overworld、Normal、默认地形、结构开启；Mob spawning、昼夜循环、天气循环与蜂巢生成须启用，蜂巢住蜂上限为 2，FFD 现代村庄生成启用，dev/supporter 蜂目录启用。只允许 RB、FFD、probe 与 Forge 内建模组。玩家须是唯一真人整合服玩家、Survival、本地连接、视距 10，固定在独立盲勘察得到的 Plains 脚部锚点。探针等到无雨的自然清晨（day tick 0–999）才开始计数；若始终无法 arm，就不会写 witness（不能记零）。窗口开始后的条件变化或观察世界卸载会生成 `ABORTED`，不能冷重放成完整观察。

- **范围：** 锚点周围水平 XZ 圆形半径 128 方块；不限定蜂的垂直距离。以整数方块坐标判定（活蜂的脚部 X/Z 向下取整），巢和蜂的脚部必须在这个圆内。
- **刻数：** 从启动窗口起记录连续 1,200 个预热服务端世界 tick，再观察 6,000 tick。观察期每 200 tick 做一次 census，共 30 次，落在观察 tick 200、400、…、6,000；完整 witness 含 7,200 对 START/END；第 1,200 tick 结束时的活蜂单独计为预热居民，不算观察期出生。
- **区块：** 每次 census 只枚举当时已经加载、且 16×16 方块范围与观察圆相交的区块；只读这些区块的 tile entity map 和当前世界已加载实体列表。探针不请求新区块。原始 witness 列出每次 census 的区块 X/Z；冷重放给出区块总采样数及去重后的覆盖数。没有采到的区块不能当作已检查。
- **原生加入证据：** `EntityJoinWorldEvent` 发生时，仅接受调用栈中连续匹配 `WorldEntitySpawner.func_77192_a`、`WorldServer.func_72835_b` 到整合服 tick 的候选。事件回调本身在插入前；只有 END 阶段复核同一 UUID 对应同一对象、事件未取消、对象仍在该 world、仍存活且 `addedToChunk`，checker 才计为已确认插入。RB 蜂是主要观察对象；蝙蝠只作为同窗参考计数。
- **巢和住蜂：** 每个 census 记录已加载范围内的 `TileResourcefulNest` 位置、方块 ID，以及序列化 `Bees` NBT 中的 species、`TicksInHive`、`MinOccupationTicks`。这是巢住蜂快照，不等于实体出生轨迹。

## 配对预检与将来主窗复用

当前主窗清单和现有真实输入状态见 [SINGLE_SLOT.md](SINGLE_SLOT.md)。`handoff.py check` 仅在验证既有回执、协议和 SHA 后报告双端是否可进入计划阶段；`prepare` 的目标必须是 `$v\receipts` 下新的 `r75-*` 目录。完整的 `UNAVAILABLE`、旧 Port 绑定和 MCP 开发 JAR 都会被挡下。该工具不会为失败条件写 plan 或拿自然观测伪装地形。

## 从既有配对文件单独准备 fixture

用 [R74 的离线构建环境](../r74WorldgenSmoke/README.md#回归与复跑)，在同次构建加上 `-I src/r75NaturalSpawnSmoke/build.init.gradle r75NaturalSpawnSrgProbeJar`。输出 `port-build/build/r75-natural-spawn-probe/srg/rb-r75-natural-spawn.jar`；不得把映射开发 JAR 当成 stock 侧车。init 和离线打包器都将 `probe/mcmod.info` 放在 JAR 根部；provisioner 拒绝旧的 `META-INF/mcmod.info` 位置。

准备观察前，先按现有 [单槽接线说明](../openWorldLooseBeeSmoke/INTERACTIVE_SLOT.md) 的共同协议，准备 Forge 与现有 26.3 客户端各自独立盲勘察得到的 base plan、scout、Forge binding，以及冻结的 SRG probe JAR。两侧保存目录名和 run UUID 必须不同；seed、窗口、视距与地形预设相同，锚点可不同，不从蜂/巢结果挑点。准备输出路径的父目录须已存在，目标目录须为新目录。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$s = "$repo\src\r75NaturalSpawnSmoke"
python -B "$s\provision.py" `
  --forge-plan $forgePlan --forge-scout $forgeScout --forge-binding $forgeBinding `
  --reference-plan $referencePlan --reference-scout $referenceScout `
  --probe-jar $probeJar --output-dir $fixtureDir
```

此命令只读五份既有配对输入和 probe JAR；Forge base plan 的 `probe_sha256` 必须指向实际传入的 R75 SRG probe，而非旧 Forge 观察器。既有 `reference/verify.py check-pair` 必须返回 `PAIR_PLANS_VALID_NOT_OBSERVED`。Provisioner 在 `$fixtureDir` 以新文件方式写 `plan.json` 和 `pair.json`，状态明确为 `FIXTURE_FILES_PREPARED_NOT_OBSERVED`。它不复制存档、不启动客户端，也不签认人类输入或 JAR 的可信来源。`pair.json` 保存输入 SHA 和两侧锚点，归档时与原始 plans/scouts/binding 一并保留。

未来由**同一个现有主窗/唯一槽**按 [INTERACTIVE_SLOT.md](../openWorldLooseBeeSmoke/INTERACTIVE_SLOT.md) 的预约、运行、归档、回收流程串行执行（`work/forge-validation/run/rb-active-instance`）。Forge stock 客户端只投放正式 RB、固定官方 FFD 和这个 R75 SRG probe，不叠加旧 loose-bee 观察器。正常退出并确认实际 JVM 已以 0 退出、归档、按身份回收槽后，才在同一槽按 [26.3 接线](../openWorldLooseBeeSmoke/reference/README.md) 运行现有客户端及其已有观察器，使用相同 seed 和另一个新存档。不可并发开两个客户端或另建第二个槽。用以下 JVM 属性替换旧 Forge 观察器的属性（置于 `-cp` / main 前）：

```text
-Drb.r75NaturalSpawn.plan=<absolute path to plan.json>
-Drb.r75NaturalSpawn.witness=<absolute path to a new witness.json>
```

两条路径都必须是绝对路径，witness 不得预先存在。Forge JAR、FFD JAR 和 probe JAR 的实际哈希还须与计划/运行日志一致；只允许契约所列模组。不要自动走位、传送、改时间/天气、生成/清理实体、放置巢或预加载区块。主窗需另外保留 fresh save、真人可见输入、PID、完整 stock log、正常退出码和文件哈希等宿主证据；R75 witness 本身不证明这些事实。主窗按 `RB_R75 PLAN_FROZEN <run_id> <plan_sha256> <pid>`、`WINDOW_START <run_id> <total_tick>`、`WINDOW_COMPLETE <run_id> <witness_sha256>` 串联该次归档；不要把它交给旧 Forge 窗口 receipt checker（旧 schema 和日志标记不适用）。

## 冷重放与统计边界

完整归档后先做只读 plan 检查，再重放原始 witness：

```powershell
python -B "$s\contract.py" check-plan --plan "$fixtureDir\plan.json"
python -B "$s\contract.py" cold-replay --plan "$fixtureDir\plan.json" --witness "$witness"
```

完整结果固定标记 `REPLAYED_EVIDENCE_ONLY` / `OBSERVED_COUNTS_ONLY_NO_NATURAL_GENERATION_ACCEPTANCE`。不完整、错误或 `ABORTED` 的 witness 被拒绝；完整窗口里零个确认蜂加入仍只表示这个有限观察窗没有记录到确认加入，不表示世界中没有蜂，也不构成生成规则失败或成功。Cold replay 校验字节绑定、固定 pin、连续 tick、原生调用栈、tick-END 活体插入证据、加载区块边界与 census 形状；它不认证 witness 来源、启动命令、PID、fresh save、真人控制或游戏确实运行过，必须由主窗的独立归档证据补足。

回执中的加入数量、30 次活体快照、区块覆盖、巢位置和住蜂 NBT 都是描述性计数。受玩家票影响的加载区块会变化；每 200 tick 的快照可能漏掉两个快照之间短暂出现/离开的实体；同一蜂多次快照按 UUID 另给 distinct 数，但蜂可能在窗口前已存在；住蜂字段只反映采样时 NBT。此设计不估计 spawn rate、不按区块/种类外推总体、不证明物种分布等价，也不允许给 R75“自然生成成功”结论。跨 Forge/26.3 的同 seed A/B 仍受独立锚点、加载覆盖、运行顺序和客户端暴露限制，只能报告各自受控窗口的观测。现有 26.3 观察器只提供原生散蜂加入轨迹，没有本侧车的周期性巢/住蜂盘点；26.3 继续按自己的正控规则解释观察零，不把 Forge 的证据回放零直接用作配对验收。

## 离线回归

```powershell
python -B -m unittest discover -s "$repo\src\r75NaturalSpawnSmoke" -p 'test*.py' -v
```

Python 回归只用合成数据，覆盖双端门禁与队列冻结、配对绑定、metadata 位置、SRG 打包检查、脚部范围边界、未确认入世、空观察窗和字节可重复的冷重放。

缓存齐备时，可用 Java 8（以下使用现有验证缓存与 R75 正式包）独立检查 Java/SRG：

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
python -B "$s\check_java.py" `
  --jdk 'C:\Program Files\Java\jdk1.8.0_202' --gradle-home "$env:USERPROFILE\.gradle" `
  --mapping "$v\port-build\build\createMcpToSrg\output.tsrg" `
  --port-jar "$v\port-build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
```

此检查只运行 `javac`、原生路径的字节码测试、SpecialSource 和 `javap`，不启游戏或 Gradle。不传 `--jar-out` 时不会保留诊断产物。提交时上述 Java 8 编译、SRG 重映射、原生栈与加载区块只读 ABI 检查及 Python 回归均已通过；没有执行 Gradle init、真实客户端 A/B 或自然生成验收。