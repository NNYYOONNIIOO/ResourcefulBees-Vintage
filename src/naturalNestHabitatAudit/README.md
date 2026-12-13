# 自然蜂巢：使用已加载的下界垂直群系

**候选已合入生产并离线复验，待实机。** 候选补丁只涉及 `src/main/java/com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests.java`。原先推测的雪原/Grove 水台差异不成立：固定 `WorldGenData#getNestPlatform` 本来就有 `IS_TAIGA || doesSnowInBiome(biome)` 的浮冰分支，不改水台。

## 源码对照

- 固定 26.3 `BeeNestFeature.place` 在原始候选点的 `level.getBiome(origin)` 决定巢体；`setNestBees` 另在**落巢点**通过 `NATURAL_MOB_SPAWNS` 环境属性取默认蜂池。`WorldGenRegion` 的 `BiomeManager` 和环境属性均绑定该区域，`LevelReader.getNoiseBiome` 先取区域可用的区块群系，取不到才采样；`NATURAL_MOB_SPAWNS` 使用完整位置精度。固定 `WorldGenData` 分别给绯红森林和诡异森林各自的巢体；`warped_mushroom.json` 仅在诡异森林添加诡异菌蜜蜂。
- Forge `62a8c7e7` 的 `NaturalBeeNests.generate` 和 `seedOccupants` 都调 `LegacyBeeBiomes.biomeAt`，FFD 现代下界走 `NetherBiomeSource.get`，无视已有垂直群系。另用 `javap` 读取 R56 发布 JAR（`673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b`），确认两处调用相同；未运行发布包。
- 候选在**仅自然蜂巢**的这两个调用点使用 `FFDVerticalBiomeManager.getBiome(world, pos)`，让 FFD 处理已加载调色板和缺失数据回退，仍分别传入原始候选点和最终落点。不改共享 `LegacyBeeBiomes`、实时野蜂、定位器、生成概率、随机顺序、配方或原版内容。

## 实际离线红绿

同一 Java 夹具调用真实 Forge `NaturalBeeNests.generate` 和 `TileResourcefulNest`；只用一块内存承托面、一个 Forge `Chunk` 作为 FFD 事件载体和固定 RNG 调用序列。种子 `9963505`，候选 `(-104,0,232)`，落点 `(-104,112,232)`，均位于 `(-7,14)`。夹具写入分层调色板，并调用 FFD 的区块 NBT 保存、卸载、读取；原生读取独立确认恢复为 **Y=0 绯红森林、Y=112 诡异森林**。不把预期群系直接传给生成器。

| 场景 | 补丁前 | 候选补丁 |
|---|---|---|
| 旧式下界 | 下界岩巢／下界石英蜂（池权重 24） | 相同 |
| FFD 现代下界，调色板未缓存 | 诡异木巢／下界石英蜂（24） | 相同 |
| FFD 区块 NBT 恢复后 | **诡异木巢／下界石英蜂（24）** | **绯红木巢／诡异菌蜜蜂（32）** |
| 卸载调色板后 | 诡异木巢／下界石英蜂（24） | 相同 |

两次 JVM 均退出 `0`；runner 要求旧版精确重现反例、候选精确修正、其余三行不动，否则退出非零。夹具还断言一次实际生成器写巢、一级巢朝北、一次存档脏标记、一个不带蜜的驻蜂，且 NBT 中计时按蜂种配置写入。两次运行用同一 Forge 2859 MCP `20171003-1.12` 和官方 FFD 1.7.1 `9983436` 的对应映射件。官方 FFD SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，映射件 `ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7`。固定现代源码 JAR SHA-256 `cc0d8c6d0fe091ae62b9be96ac0a4b9bb826f65c4b879590c6c1859af42ef004`；单个上游源码/数据 pin 见 runner。

这证明的是**已加载垂直群系与种子采样不一致时**的选材和驻蜂结果，不测普通新世界发生率，也不等于 Anvil/跨 JVM、正式 SRG 运行或现代端实机对照。不重跑 R56 Plains 或实时野蜂。未启动任何 Minecraft/Forge 进程或 Gradle；此处两个 JVM 仅运行 Java 夹具。

## 复跑与合入顺序

```powershell
$audit = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\naturalNestHabitatAudit'
python -B "$audit\check_offline.py"
```

默认从 `62a8c7e7` 只读取四个 `.java`，仅在现有验证根 `work/forge-validation/tmp` 的自动回收子目录应用 `candidate.patch`。Java 8、Forge/FFD 库以及 `port-build/build` 已完成的 mapped 类和资源均只读；不要在主窗清理/重建该目录时复跑。可显式传 `--jdk`、`--gradle-home`、`--build` 指向其他已有同版本输入，不会下载或新建缓存。

主窗确认批次后，才把同一候选带进生产；随后用 `python -B "$audit\check_offline.py" --mode applied` 直接编译当前 checkout 的生产源复验，不需要新增 Gradle target。保留默认 preview 可继续重现旧反例，`--mode applied` 不替代主窗正式包构建。没有新的运行槽或 Git 暂存操作。

主窗先在固定基线独立复放旧版和候选，再应用生产补丁并用 `--mode applied` 复跑，[合入后记录](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nest-habitat-r59-main-applied.log)结果一致。此记录不签新的原生生成率或专服。
