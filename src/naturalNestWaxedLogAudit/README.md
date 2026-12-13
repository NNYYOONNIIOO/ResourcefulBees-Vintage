# 自然巢支撑：蜡木原木与去皮蜡木原木

**已合入生产并经主窗离线红／绿复验，待实机。** 本专项不重跑 R56 Plains、地形 24 格、野蜂或村屋运行。初查固定村屋与 Forge 投影的两扇蜡门，其上下半、朝向、铰链、开闭在模板中一致；没有实放证据，故不把门当作缺陷或改动它。

## 差异和拟生产写集

固定 26.3 的 `BeeNestFeature.canPlaceOnBlock` 调用 `state.is(ModBlockTags.NEST_PLACEABLE_ON)`。[巢支撑标签](../../upstream/26.3/generated/data/resourcefulbees/tags/block/nest_placeable_on.json) 包含 `#minecraft:logs`，[26.3 对原木标签的增补](../../upstream/26.3/generated/data/minecraft/tags/block/logs.json) 恰好加入 `resourcefulbees:waxed_log`、`resourcefulbees:stripped_waxed_log`。离线 runner 同时校验固定源树和仓内归档这两份标签；不是由木制材质、矿物词典或方块名称猜测。这证明的是上游的支撑资格，不是上游实机生成率。

基线 `489c17efe0942b628da268f28d5dcb292ca852d6` 的 [Forge `NestTerrain.supports`](../main/java/com/teamresourceful/resourcefulbees/worldgen/NestTerrain.java) 认原版原木、部分明确的 FFD 地形，但排除了这两个本体 ID。在候选已经通过群系与稀有度门槛时，旧实现仍会在检查出入口前拒绝两种蜡木原木。

[candidate.patch](candidate.patch) 只拟改 `D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/main/java/com/teamresourceful/resourcefulbees/worldgen/NestTerrain.java` 的 `supports`：按命名空间和完整路径补两条，无条件接受各轴。蜡木木板、镶边蜡木木板和蜡木阶梯不加；FFD 支撑表、候选数量、各概率、群系、材质、平台、出入口、蜂种选择与存档均不动。补丁 SHA-256：`970002f7e9b26387ff7d05478b43b9ae9992c7a1239063fcb7f6f46dde806564`。

## 实证（14 个固定夹具，每版各跑一次）

| 顶层支撑／环境 | 固定基线 | 仅在验证 tmp 应用候选 |
|---|---|---|
| 蜡木原木、去皮蜡木原木，各 X/Y/Z 轴 | 6/6 拒绝，未读出入口 | 6/6 各写一个东向一级桦木巢，正常初始化一只煤炭蜂 |
| 原版橡木原木、真实 FFD 1.7.1 缠根泥土 | 2/2 正常写巢 | 2/2 不变 |
| 蜡木木板、镶边蜡木木板、蜡木阶梯、外命名空间同名同类原木 | 4/4 拒绝，未读出入口 | 4/4 不变 |
| 蜡木原木、橡木原木，各四面完全堵住 | 2/2 不写巢；前者尚未读出入口 | 2/2 不写巢；均完整检查四面 |

真实入口是 Forge `NaturalBeeNests.generate`；使用生产注册的蜡木块、真实 `Chunk` 的扫描上限、`createTileEntity` 及生产原生巢 NBT 序列化。固定 `minecraft:forest`、固定坐标 `(8,64,8)` 及脚本化 RNG，校验通过路径的面向、蜂种、无花蜜及入巢计时，以及拒绝路径无部分写入、无额外随机抽取。区块不 population；世界写入由内存夹具观测，不是 SRG 成品运行、自然世界抽样、Anvil 或任何客户端/专服验收。

## 复验

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$audit = Join-Path $repo 'src/naturalNestWaxedLogAudit'
python -B (Join-Path $audit 'check_offline.py') --mode preview
# 完成上面两版检查之后，若主窗另批批准并应用候选，才用以下模式检查原仓生产源码：
# python -B (Join-Path $audit 'check_offline.py') --mode applied
```

`preview` 的通过条件是完整输出基线预期反例、候选全部过、两个 Java 进程退出 0。`baseline` 则只复证原问题。也已只读运行 `git -C $repo apply --check -- (Join-Path $audit 'candidate.patch')`，当前生产源码可应用，未改 index。runner 使用已完成的 mapped Forge 2859 产物与已验证的 FFD 1.7.1 文件 `9983436`，原包 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，mapped SHA-256 `ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7`。只读既有缓存；Java 8 临时写入限制于 `D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp` 下本次独占目录，退出自动清理。无需 Gradle 或实例，不与主窗正在重建的 mapped 输出重叠执行。

主窗先在固定基线独立复放旧版与候选，再应用生产补丁并用 `--mode applied` 复跑，[合入后记录](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nest-waxed-log-r59-main-applied.log)的 14 个场景均符合预期。此记录不签新的原生生成率或专服。
