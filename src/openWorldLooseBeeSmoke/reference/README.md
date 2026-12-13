# 固定 26.3 野蜂原生到达：主世界 Plains counterpart

**Java 25 离线编译、固定 engine 字节码和两侧合约已验证；没有开游戏，也没有真实野蜂窗口或盲勘察结果。** 这是独立诊断模组与离线工具；不改 Forge 已冻结 recorder、`INTERACTIVE_SLOT.md`、共享 Gradle、生产或任何旧回执。仅做正常主世界 Plains、一个本地真人、一个冻结锚点。不扩其他维度。

## 入口和证据边界

- 延用 [26.3 自然巢 pilot](../../openWorldBeeSmoke/reference/README.md) 与 [Controller 的只读输入审计](../../colonyGuiSmoke/reference/preflight.py)：`source-rebuild-26.3`，固定 RB `2.0.1-alpha.1`、NeoForge `26.3.0.46-beta`、Olympus `1.9.5`，同一 Java 25、原始 assets/argfiles/classpath。审计对照固定 RB JAR **逐项核对 exploded 类和资源**，observer 不假称直接从那个 RB JAR 加载。保留原审计 classpath 中的固定依赖（包括 JEI、Jade、Pipez），不额外装模组；Java 核对实际 12 个活动 mod 及版本、实际 patched / NeoForge / probe 代码来源 SHA-256，输出 RB 当前类目录，宿主仍需与 preflight 路径绑定。历史 patched JAR、私有桌面、旧 census 或 controller fixture 入口都不复用。
- 不用 mixin、agent 或命令，不构造候选、不调用 spawner 或 worldgen，不处理样本以外实体，不改 RNG、事件或区块票。晚优先级 `LevelTickEvent.Pre/Post` 配对同一个集成服 `ServerLevel`；控制包括原版 Overworld 噪声与 multi-noise 生境、seed、Normal 规则、初始巢设置、时钟、非 LAN、本地连接、唯一生存玩家、精确位置、视距 **10** 与现代模拟距离 **10**。`ChunkMap.isChunkTracked` 证实该块处于玩家跟踪且已不在发送队列；不证明客户端绘制/确认或半径中每个块有生成票。两端相同暴露设置不是相同可刷块集合。
- 只记最近的 NeoForge `EventBus.post` 之下的**连续**原生链。插入链是 `PersistentEntitySectionManager.addEntity ← addNewEntity ← ServerLevel.addEntity ← addFreshEntity ← JDK root concat/forEach ← ServerLevelAccessor.addFreshEntityWithPassengers`；其调用者须是 `NaturalSpawner.spawnCategoryForPosition ← spawnCategoryForChunk ← spawnForChunk ← ServerChunkCache.tickSpawningChunk ← tickChunks … ← ServerLevel.tick ← MinecraftServer.tickChildren ← tickServer ← IntegratedServer.tickServer`。保留完整核对栈，4,096 条上限。磁盘加入、嵌套监听器、chunk-gen、巢释放、繁殖和指令不匹配；仅 `NATURAL` 原因不足，固定字节码中区块生成也会给 `EntityType.create` 传 `NATURAL`。只收真正的 RB 实例与确切原版蝙蝠根实体，不把乘客当独立生成。未来如果 mixin 让栈变形，严格匹配可能漏收；如失去正控，仍不可用，不放宽成类名搜索。
- Join 尚未插入，待 POST 核对最终取消、UUID 对应**同一**对象、同一 level、`isAddedToLevel` 且活着。`MinecraftServer.tickChildren` 的 POST 在 `ServerLevel.tick`（含实体和持久区段更新）以后。记录 PRE 世界 tick 和加入当时的姿态方块坐标与实际 3D 生境；不以 tick 后移动位置替代。生境沿原生 `BiomeManager` zoom，只读 `ChunkMap.getVisibleChunkIfPresent` → 固定 `FULL` 的已完成 holder → palette；不使用会改 last-chunk cache 的 `getChunkNow` 或可加载调用。未找到所需 quart 则整窗失败，不只丢该行。此定义不包括同 tick 插入后已消失、END 听者之后的存活、每次尝试或每个 pack。
- 自然晴朗早晨 `[0,1000)` 才 arm。现代使用 Overworld 的默认 world clock，计量仍用连续 `getGameTime` PRE/POST 对（1,200 预热、6,000 计量）。同半径 128 的确认 RB 自己即构成原生正控；**零 RB 需要至少一只确认的同窗原版蝙蝠**。空窗、缺生命存在证明，或只有预热居民不作正控。这是单窗到达描述，不是频率等价、cap 行为或保证。

## 共用协议与盲锚点（离线接口）

共同协议是本目录 `protocol.json` 的**原始字节**（SHA-256 `f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6`），先于任何窗口使用。两侧自己的 Normal 地形，seed `1313166164`。固定候选为 `[-256,256]` 间隔 64 的 X/Z 格（81 处），按 `(x²+z²,z,x)` 顺序；每个中心录 52 个半径内格点 `dx,dz ∈ {±16,±48,±80,±112}`（外层 dz、内层 dx）。首个**脚底可站、脚部 biome 为 Plains、52 格中至少 39 格 Plains**的点是该侧唯一锚点。不跳过前置候选、不把血量或遭遇当锚点筛选条件、不在登录后换点。双方各自独立命中，坐标不对齐。候选四周原生地形可能不同，R34 的抽样 chunk 不是这张表。

`verify.py` 接受每侧一份 `rb-open-world-loose-bee-terrain/v1` 只读输入：

| JSON 字段 | 要求 |
| --- | --- |
| `side`, `source` | `forge` / `forge_native_surface_and_column_biome`；`reference` / `reference_native_surface_and_zoomed_biome` |
| `protocol_sha256`, `world_seed`, `artifacts` | 上述协议和 seed；Forge `rb`（所选 port）、`forge`（universal）、`ffd`（官方 9983436）；26.3 `rb`, `neoforge`, `olympus`, `patched`，全部是实际输入 pin |
| `candidates[].center` | `pos:[x,feet_y,z]`；`biome` 为脚部原始生境 ID；`standing` 是勘察证明原生干燥支撑且脚/头空间可用的 `dry_clear`，或已确认地形不合格的 `unsafe`。数据缺失不能写作 `unsafe`。 |
| `candidates[].cells[]` | `pos:[x,surface_y,z]` 与 `biome`。严格匹配 52 个位置顺序；生境查询高度是柱上自然地表方块，不是固定 Y。Forge 用自己的列生境，现代用自己的 3D zoom。 |

只允许**到首次合格的无断点前缀**，或 81 个都不合格的完整勘察。后者返回 `UNAVAILABLE`，短缺而没有合格项是拒绝。不收蜂、巢、实体、结构位置或生成命中字段；计数从原始格重算。**本增量不生成两侧 terrain JSON，也不把 `standing` 当脚部真实性证明。** 主窗须先有独立、留痕、只看原生地表/生境的勘察来源；旧自然巢 pilot 只可借其 terrain-query 思路（例如现代 `getBaseHeight(WORLD_SURFACE_WG)-1` 加 `getUncachedNoiseBiome` 的已审计路径），其 masks 没有本协议的格点、脚部 Y/净空，不可改签。噪声表面本身也不证明装饰后的净空。若拿不到可靠地形/脚部输入或真人到场条件，维持不可用，**不**为此复用测量存档或盲写坐标。

## 离线执行（本次已运行的路径）

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$ref = "$repo\src\openWorldLooseBeeSmoke\reference"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$java = 'D:\java25'
python -B -m unittest discover -s $ref -p 'test_reference.py' -v
python -B "$ref\check_offline.py" --java-home $java --client-jar $client
```

后一命令不跑 Gradle、Forge 制品或游戏，只在既有 `$v\tmp` 创建一个独占临时目录并确认身份后回收。编译 observer，用 pinned ASM 检查引擎调用边、join/POST 插入先后、只读查询与 jar payload；用相同 Java 25 直接复跑根对象的 JDK stream 帧，和 Python 栈常量交叉核对。单测使用内存夹具测试两端见证结构、零与拒绝，**不发布**合成见证或观测。默认不保留 JAR；主窗确需实体制品时，在同命令追加 `--jar-out "$v\tools\rb26-open-world-loose-bee-probe.jar"`（只写该新文件，不覆盖）；制品不放进生产。`--preflight-only` 则只读审核/渲染 `LAYOUT_NOT_LAUNCHED` 的参数/环境，不编译、不建槽，可供下一节授权后使用。

`python -B "$ref\verify.py" grid --candidate 1` 可列出第 1 处（1 至 81）的中心和 52 个列坐标，不填任何高度、生境或地面证据。

一旦都有真实 terrain 输入，主窗可执行（文件变量均为主窗自己的绝对路径；每个 `plan`/`bind-forge` stdout 以 **UTF-8 原字节**独占写入新档，再从归档文件读 sha/run ID；这些命令自己不写文件）：

```powershell
python -B "$ref\verify.py" anchor --side reference --scout $refTerrain
python -B "$ref\verify.py" plan --side reference --scout $refTerrain --run-id $refRunId --world rb26loose01 --probe-sha256 $refProbeSha
python -B "$ref\verify.py" plan --side forge --scout $forgeTerrain --run-id $forgeRunId --world rb12loose01 --probe-sha256 $forgeProbeSha
python -B "$ref\verify.py" bind-forge --scout $forgeTerrain --plan $forgePlan
python -B "$ref\verify.py" check-pair --forge-plan $forgePlan --forge-scout $forgeTerrain --forge-binding $forgeBinding `
  --reference-plan $refPlan --reference-scout $refTerrain
```

26.3 plan 内含协议/勘察哈希；Forge plan 保持其旧字段，另冻 `bind-forge` 的协议/勘察/计划绑定 JSON，**不把新字段塞给旧 recorder**。`check-pair` 只接受相同协议、两套绑定与不同 run ID，返回 `PAIR_PLANS_VALID_NOT_OBSERVED`，不证明已到场。Forge 运行方式见 [已冻结的单槽说明](../INTERACTIVE_SLOT.md)，本页不要求重跑任何 Forge 包。

## 规划中的真人阶段（本次未授权、未执行）

1. 只有主窗未来获得唯一授权后，才能原子预约现有 `$v\run\rb-active-instance`，同一槽两端串行，绝不刷新另一方的存档。对于 26.3，使用审核后的布局：新 `<slot>\game`、`home`、`tmp`，空 `saves`、无旧 config；把布局中的 `argvfile` 写到 `<slot>\java.args`，计划写 `<slot>\plan.json`，保留新 `<slot>\witness.json` 路径，诊断 JAR 放 `<slot>\game\mods` 中对应文件名。`game/options.txt` 只需 fresh 的 10 view / 10 simulation / `pauseOnLostFocus:true`（或真人在进世界前用常规选项设置），不得使用渲染 4/模拟 5 和禁用失焦暂停的旧 fixture 配置。新档 `Singleplayer` 手工输入与 plan 一致的存档名、正确 seed、Default/Normal 预设、生存、Normal、结构开启、不作弊、不奖励箱；不复制存档，不允许 LAN。
2. 启动者仅可从 Windows **可交互可见桌面**用已核对的 `spec.executable`/`args`、cwd 与 env 直接起同一固定 ModDev 客户端，并保留 JVM 句柄及 stdout/stderr 日志。不运行 `win_private_desktop.py`、controller/census runner 或自动点击器。真人使用正常鼠键从出生点到输入锚点，读原版坐标显示核对脚部 XYZ；不用传送、驻块注入、挑蜂、挖建或额外玩家，不靠探针引路。起程与等待记录按共同协议的各阶段壁钟上限；没有可达点/交互/合格晴晨则停，不引导或延长。到场后站定，保持前台和实走的 tick，不操作菜单。6,000 tick 观察加预热约 6 分钟（20 TPS，非保证）；日志由宿主被动观察。
3. 期望 `RB26_LOOSE_WINDOW PLAN_FROZEN <run_id> <plan_sha>` → `WINDOW_START <run_id> <tick>` → `WINDOW_COMPLETE <run_id>`。`DISABLED`、`WINDOW_ABORTED`、未完成或缺交互均不是采样零。完成后真人正常保存退出，不因标记杀进程或先清槽。确认同一 JVM 正常退出后归档协议、计划、terrain 原件和来源、原 witness、启动/预检记录、真实操作/退出日志，Forge 还要保留绑定文件；不搬存档。只按身份回收自己已退出的槽。验证命令：

   ```powershell
   python -B "$ref\verify.py" verify --side reference --scout $refTerrain --plan $refPlan --witness $refWitness
   python -B "$ref\verify.py" verify --side forge --scout $forgeTerrain --plan $forgePlan --binding $forgeBinding --witness $forgeWitness
   ```

   返回 2 是拒绝；0 可能为 `UNAVAILABLE`（无 `data`）。只有已独立签收真实运行 provenance 的 `OBSERVED.data` 可送现有 `rb-world-distribution/v1` 的 `overworld/plains` 分层，协议 pin 取上文，`receipt_sha256` 仍来自主窗宿主回执。`verify.py` 没有签发回执、启动游戏或生成观测的权限。当前缺实际 terrain/可站与可达证明、真人可见启动与一次真实窗口，尤其未证明固定客户端实跑时的 NeoForge/第三方 mixin 栈形与本次 offline 核对完全相同。
