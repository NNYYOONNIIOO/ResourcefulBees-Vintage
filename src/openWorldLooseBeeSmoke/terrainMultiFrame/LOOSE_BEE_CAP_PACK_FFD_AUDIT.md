# 野生资源蜂 cap / pack 与官方 FFD 变换：冷审计

**结论：Forge 把同一只 RB 蜂同时算进 RB 和原版 `CREATURE` 的自然生成预算。** R25 已实证双计数；固定 26.3 的默认分类只进入 RB 类别。最小修复经离线红绿后已并入生产源，并用[正式 R59 SRG 的原生预算循环](../../looseBeeBudgetSmoke/R59_NATIVE_CAP.md#主窗-stock-srg-实测) 验证门槛。这不是野外密度证据，也不涉及群大小、局部上限或距离消失。

## 与野外地形批次分开

[24 格地形批次](README.md#主窗实测24-格与双侧冷回放)没有合格的双侧窗口。这里不把内存计数对照当作开放世界观察，也不根据地形结果调低或调高生成率。

## 固定对照

| 边界 | 固定 26.3 + NeoForge | Forge 2859 + 官方 FFD 1.7.1（9983436） |
|---|---|---|
| 类别归属 | [`enumextensions.json`](D:/GitHub/ResourcefulBees-26.3/src/main/resources/META-INF/enumextensions.json) 的 RB 类别为 `20, true, false, 128`；[`CustomBeeEntityType`](D:/GitHub/ResourcefulBees-26.3/src/main/java/com/teamresourceful/resourcefulbees/common/entities/CustomBeeEntityType.java) 明确指定该类别，原版 `EntityTypes.BEE` 则是 `CREATURE`。固定 NeoForge `NaturalSpawner.java.patch` 将存量计数改用 `entity.getClassification(true)`；`IEntityExtension` 默认返回实体类型的**一个**类别。RB 无该 hook 的覆盖，持久／自定义持久实体先排除。 | [`BeeNaturalSpawns.createCategory`](../../main/java/com/teamresourceful/resourcefulbees/worldgen/BeeNaturalSpawns.java#L63) 独立装名单，但 `World.countEntities(type,true)` 逐实体调用 `Entity.isCreatureType`；排除持久后仍按类的 `isAssignableFrom`。`CREATURE` 的类是 `EntityAnimal`；RB 继承官方 FFD `EntityBee`，后者继承 `EntityAnimal`。因此单列名单没有阻止双计数。现源码及固定 R54 类都未覆盖 `isCreatureType`。 |
| cap 与尝试数 | `NaturalSpawner` 用 ticket 计数做一次类别全局 `< floor(20 × spawnableChunks / 289)`；每个 chunk 另查近处玩家的 local cap；回调更新计数，不是每次入世界前硬限制总数。三轮各自先用世界 RNG `ceil(nextFloat × 4)`；选中 row 后改用 `count.sample`（[Dungeon](D:/GitHub/ResourcefulBees-26.3/src/main/resources/data/resourcefulbees/neoforge/biome_modifier/dungeon.json) 固定 1，[Gold](D:/GitHub/ResourcefulBees-26.3/src/main/resources/data/resourcefulbees/neoforge/biome_modifier/gold.json) 均匀 1–3）。`Mob` 的 cluster 缺省 4，NeoForge 另发 `SpawnClusterSizeEvent`。 | [`LooseBeeSpawnerTransformer`](../../main/java/com/teamresourceful/resourcefulbees/core/LooseBeeSpawnerTransformer.java#L60) + [`LooseBeeSpawnHooks`](../../main/java/com/teamresourceful/resourcefulbees/worldgen/LooseBeeSpawnHooks.java#L29) **已经**对 RB 采选中行的预算、用非旁观者 17×17 并集缩放 cap、按玩家距 chunk 中心 `<128` 检查 local cap，并按真实插入更新。Forge 仍负责已送达 chunk、洗牌、位置和累计 chunk 上限（`LivingPackSizeEvent`，默认 4）；不等同现代 ticket、顺序或逐次停止。 |
| FFD 变换／幼体 | 固定 `AgeableMob.finalizeSpawn` 共用 group data；首位不掷幼体，后续默认 5%（`<=`）变幼体，起龄 −24000。固定 RB/Bee 没有另改这个入口。 | 官方 `FFDHeightTransformer.transformWorldEntitySpawner` 将起点改走 `FFDHeightHooks.getRandomChunkPosition`，并在 `onInitialSpawn` 两个字节码调用位置插入 `FFDGameplayHooks.prepareNaturalSpawnGroupData/finishNaturalSpawn`，实际一候选只走其中一支。包装复用同组数据，后续 `EntityAgeable` 用世界 RNG `<0.05f` 设龄 −24000；它不采 row 的 min/max，也**不**把普通 FFD 蜂换成 RB。RB 的派生实体直接来自选择的注册行，无实体换型。 |

**不要把拒绝当出生，或为对齐轨迹改 FFD。** Forge 的 FFD 包装在后置碰撞和 `spawnEntity` 结果之前，能保留已初始化但未插入者的组进度；RB 的生产预算仍只接受 `spawnEntity == true`。R25 的取消场景有 `inserted=false → true`，两次共用同一 FFD wrapper，只第二只占 chunk 预算。固定现代循环则在 `addFreshEntityWithPassengers`（void）后无条件进回调，NeoForge 允许在实体管理器取消插入；不能把现代回调次数说成已落地数量。FFD 原生组初始化、双方拒绝时机、RNG 消耗、初始 Y、票据与遍历差异均不在本次候选。距离消失及拴绳／骑乘持久保护也早已另行修正（[当前实体](../../main/java/com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.java#L132)）；不应拿 `EntityAnimal` 的原始默认再做一次。

## R25 历史语义与候选边界

- [R25 原回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/loose-bee-budget-production-ffd171-r25.json) SHA-256 `d856e8c1cdb3265f7540e6a90c218a783f3ca55785ac16952de9eedbbc0cde4e`、[原日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/loose-bee-budget-production-ffd171-r25.forge.log) `2c837809d6671fc7c5856129331f42e2d4237ee4c97c377fdbb7a12795ddf285`；[冷回放](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/r25-cold-replay.json)用原 `validate_production_witness` 验过 18 格。`global-one-at-cap` 的 20 只非持久 RB 是 `bee=20, creature=20`，RB cap 已正确拒绝；`dungeon-fixed-one` 的两个类别都由 0 变 3；`local-close-after-insert` 起初 `bee=creature=19`，不排除持久时各为 20。这些是旧包的真实受控记录，不是新补丁或自然出现频率的实机证据。固定 R54 `6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149` 的发布类与本次基线源码仍保留相同分类路径。
- [`BudgetFixture.counts`](../../looseBeeBudgetSmoke/java/com/teamresourceful/resourcefulbees/smoke/loosebeebudget/BudgetFixture.java#L148)只记录真实 World 的四个结果；[历史 contract](../../looseBeeBudgetSmoke/contract.py#L64)确实**有意冻结旧双计读数**，不是生产要求。候选包的运行见证应另定明确的新预期，不复用这个读数门槛或改写旧回执。生产的 [`BeeNaturalSpawns.createCategory`](../../main/java/com/teamresourceful/resourcefulbees/worldgen/BeeNaturalSpawns.java#L63)明确不要把 RB 放进 `CREATURE` 名单；[`BeeContent.registerEntities`](../../main/java/com/teamresourceful/resourcefulbees/registry/BeeContent.java#L85)和 [`ClientProxy.registerEntityRenderers`](../../main/java/com/teamresourceful/resourcefulbees/proxy/ClientProxy.java#L168)共用注册的物种 ID/类，未读取 spawn-count 分类。没有找到依赖双计的客户端注册语义。
- **可观察影响：** 单人 `scanCount=289`，若进入 Forge 的原版友善动物扫描，8 牛 + 1 FFD 蜂 + 2 非持久 RB 旧计为 11，命中 `count > 10`；新计为 9，仅是不再被这个全局门槛挡住，不保证出生。候选只在 `EntityResourcefulBee.isCreatureType(type, forSpawnCount)` 的 `true && CREATURE` 分支返回 `false`，其余委托 `super`。RB 的 20、原版阈值 10、注册/生境、群体、持久规则、事件和 RNG 代码都不改。原版类别多进入一次扫描时，实际消耗仍可能随分支改变，不主张随机轨迹不变。

## 冻结补丁与离线红绿

[bee-creature-cap.patch](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/bee-creature-cap.patch) SHA-256 `151e7752f71f02a49a75b0f05a9e28b34c416af2a40ba08b071ea95eb92d5152`。[只读 `git apply --check`](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/git-apply-check.json) 原交接时返回 0；补丁只含 `EntityResourcefulBee.java` 与新 `BeeCreatureCapTest.java` 两个路径。主窗定向任务：`test --tests com.teamresourceful.resourcefulbees.worldgen.BeeCreatureCapTest`。

测试以普通牛、官方映射 FFD `EntityBee`、携带真实煤蜂定义的 `EntityResourcefulBee` 实例填入内存 `World.loadedEntityList`；使用生产 `BeeNaturalSpawns.createCategory()`（若尚未存在）以及未覆写的 Forge `World.countEntities`。没有启动游戏、tick、放置区块或者运行生成循环。

| 内存常驻者 | `true` 旧 → 候选 `(CREATURE,RB)` | `false` 两端 `(CREATURE,RB)` |
|---|---|---|
| 1 牛，随后加 1 原生 FFD 蜂 | `(1,0)`，再 `(2,0)`；不变 | `(1,0)`，再 `(2,0)` |
| 8 牛 + 1 原生 FFD 蜂 + 2 非持久 RB | `(11,2)` → `(9,2)` | `(11,2)` |
| 1 `enablePersistence()` 的 RB | `(0,0)` 不变 | `(1,1)` |

- [RED JUnit](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/red/junit.log) 3 项只有 `CREATURE spawn count expected:<9> but was:<11>` 失败，两份 javac 均零退出。
- [GREEN JUnit](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/green/junit.log) 同一份测试字节码 3/3 通过；[邻接守卫](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/green/guards-junit.log) `BeeNaturalSpawnsTest` / `LooseBeeSpawnHooksTest` 合计 10/10 通过；[同 JVM 合跑](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/green/combined-junit.log) 三个类 13/13 通过。
- Java 8 + 现有只读 `port-build` 类和资源；两相各优先加载自己编译的唯一生产候选类。精确命令、退出码、源/类/日志 SHA 见 [RED invocation](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/red/invocation.json) 与 [GREEN invocation](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-creature-cap-unit/attempt-01/green/invocation.json)。验证根 `tmp/bee-creature-cap-unit/offline-check.py` 可用 `py -3 -B` 依次传 `red --attempt 2`、`green --attempt 2` 复跑（换未用编号；`TEMP`、`TMP`、`TMPDIR` 指向该专属目录）。这证明 Forge 计数路径及对照不变，不是 SRG 重打包或已变换的 FFD/Forge 生成循环验收。

## 冷证据定位

固定内层 `server-26.3.jar` SHA-256 `a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6`（验证根 `tmp/end-loose-spawn-native-sky/official-26.3-light-classpath/` 既有文件），分别用 `javap -p -c` 查 `NaturalSpawner` / `$SpawnState`、`LocalMobCapCalculator`、`AgeableMob`、`EntityTypes`。固定 NeoForge userdev `26.3.0.46-beta` SHA `c0d448e8ad4d1356d1b6ace0aa5bc0dee4761522eeb55efe4a44ade29a269889`：`patches/net/minecraft/world/level/NaturalSpawner.java.patch` 和 `patches/net/minecraft/world/level/entity/PersistentEntitySectionManager.java.patch`；`IEntityExtension.java` / `EventHooks.java` 在同版 sources（`a4658033ce12f49c90d77a708753c2c99be71b8adf1749af94f96399b700556b`）。Forge 查既有 2859 映射缓存的 `World`、`Entity` 和 `EnumCreatureType`，FFD 直接读原发行 JAR（`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`），不依赖更新版 FFD 工作树。同一专项已有两种变换顺序／19 个诊断挂点的离线检查；与 R25 的真实循环证据分开，见 [budget 专项](../../../docs/LOOSE_BEE_RUNTIME_BUDGET.md#r25-production-candidate)。本次没有游戏、共享 Gradle、第二槽、实例或系统 TEMP 操作。

主窗在既有验证根独立重跑 `attempt-02`：相同测试类在旧实现只因 `11 != 9` 失败，修复后 3/3 通过，邻接守卫 10/10 通过；实际合入的两份源码与重跑 `GREEN` 的源 SHA 均一致。本次不改变 `CREATURE` 名单，也不改变群上限 20、权重、群大小或刷怪距离。
