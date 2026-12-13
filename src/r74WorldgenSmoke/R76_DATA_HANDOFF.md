# R76：世界数据包的三组原生反例（主窗交接）

本页给的是待执行的单槽实验，不是实机回执。复用现有 `r74WorldgenSrgProbeJar`、启动器、世界名和回收流程；`--lane r76` 使用独立 fixture、trace 和 receipt schema，不运行 R74 已归档的 dry/water/wire、错误 holder 或早期区块用例。运行端只接受 **Java 8u202、Forge 14.23.5.2859、官方 FFD 1.7.1／Curse 9983436**；FFD SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。

## 主窗运行参数

主窗沿用 [原有合批命令](README.md#回归与复跑)，保留 init `-I src/r74WorldgenSmoke/build.init.gradle`、任务 `r74WorldgenSrgProbeJar reobfJar verifyFfdMapping` 以及现有工作目录和 FFD 映射 pin。须使用包含本侧车新 Java 类的同批 **SRG** 探针，不接受之前的 R74 探针。先冻结本批正式包与侧车的 SHA，再确认唯一槽空闲。从仓库根目录运行（名称须未被使用）：

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$port = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" # 构建版本号含 -dev；须等 reobfJar 完成或改用主窗冻结的 SRG 正式包
$probe = "$v/port-build/build/r74-worldgen-probe/srg/rb-r74-worldgen.jar"
$ids = @('--port-sha256', (Get-FileHash -LiteralPath $port -Algorithm SHA256).Hash.ToLowerInvariant(),
         '--probe-sha256', (Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant())
$receipt = 'worlddata-ffd171-r76-20261209-01.json'
python -B src/r74WorldgenSmoke/run-release.py run --lane r76 --port-jar $port --probe-jar $probe --receipt-name $receipt @ids
python -B src/r74WorldgenSmoke/run-release.py verify --lane r76 "$v/receipts/$receipt" @ids
```

`--gradle-home`（如需指定）指向用于原有离线启动的缓存，不执行 Gradle。runner 生成 `-Drb.r74Worldgen.r76Data=true`，仍要求原单槽身份 marker、真实集成服务器与一个本地玩家、退出 `0`、正式包/探针/FFD 与启动前散列相同，以及原生保存文件。冷复核只读回执和相邻 `*-trace.json`，不需要存档、游戏或构建产物；旧格式回执不能用 `--lane r76` 代签。无需人工 UI 输入。

## 固定夹具与判据

用 seed `9983436` 的原生平原列 `(168, 248)` 和 FFD `lukewarm_ocean` 列 `(5239, 5227)`；这两处在已跟踪的 R76 location 原始轨迹中有见证。位置样本是实际注册实体的干燥无碰撞格，Y=224，另有海洋铁蜂 Y=225 的负例。探针保存并恢复临时格内容，不重写 biome、不插入采样蜂、不注入刷怪事件回调。两份 pack 在启动前仅写入 runner 的空白存档夹，依次用正常 `/reload` 切换；最后恢复原始字节。

| 阶段 | 唯一变化和可验收结果 |
| --- | --- |
| `startup` | `a=#c:honey` 覆盖内建 tag，含 optional `#r76_fixture:b`、水和 `empty`；`b` 仅含 lava。已放置的蜂蜜发电机接受水／岩浆，不收原生蜂蜜；海洋 lapis 权重 `31` 仍为候选，但 `#b` 不含 `empty`，同一干格 `CheckSpawn=DENY`。高优先级 `resourcefulbees:coal` 条件 `always`，平原煤蜂权重 `43`，不回落到低包 `23`。高包的 Y=225 物种门也拒绝海洋的独立煤蜂行。 |
| `required_edge` | 只加 `b` 对 `a` 的 **required** 边。`/reload` 成功；低优先的反向 optional 边应被丢弃，故发电机的 `a` 投影不再接受岩浆，仍接受水。海洋 lapis 在同一干格 `DENY → ALLOW`（`b` 经必需边继承 `empty`），候选行不变。不是用水格碰撞的 `DENY` 代替流体条件。 |
| `disabled` | 高包**同 ID、同完整本体**，只换 `neoforge:always → never`。平原有效煤蜂行消失（不回落到 `23` 或原生默认 `8`，基表仍保留 `8`）；独立的海洋煤蜂权重 `29` 未变，干格 `DENY → ALLOW`，证明禁用者没有留下物种门。无候选的平原 `CheckSpawn=DEFAULT`，不是放行。 |
| `unprojectable` | 只给海洋铁蜂 modifier 添加 `structures: minecraft:ancient_city`。平原默认铁蜂权重 `8` 与海洋新增铁蜂权重 `17` 都留在有效候选，两个原来允许的干格一起 `DENY`；煤蜂及 lapis 对照不变。 |
| `later_gate` | 排序更晚的海洋铁蜂 modifier 从 `null` 换成显式 Y=224，权重为 `0` 始终不能添加候选。两处原生铁蜂行仍不变；Y=224 都恢复 `ALLOW`，海洋同列 Y=225 仍 `DENY`，不是清空门或按该行的群系局部覆盖。 |
| `restored` | 还原所有动过的 fixture 字节并发原生 `/reload`，全部回到 `startup`。 |

每次重载都要求原生命令结果统计和反馈，不能拿 Forge 的 dispatch count、日志或 JSON 回显作见证。流体取样是同一个服务器端发电机 tile 的 EAST `IFluidHandler`：对注册流体依次模拟填入、实际填入 128 mB、观察储量并原生排空，拒绝结果同时要求没有储量变化。覆盖的是实际入罐门，不签收 GUI、能量配方加工、桶行为，或其他流体消费者。

候选取样走 `ChunkProviderServer.getPossibleCreatures`、Forge `getPotentialSpawns` 和 `WorldServer.canCreatureTypeSpawnHere`。位置取样是与世界刷怪器相同的 Forge 非刷怪笼 `CheckSpawn` 路由。它能证实已加载两处列的候选与门值分离，**不**驱动原生权重抽取、群组生成、自然出生或概率，不证明其他坐标／全部不可投影谓词。没有候选时也没有用于会员查询的行。`never` 只签收真→假并屏蔽低层及谓词，不签收未知或畸形条件的处理。无额外 A 旧包、缺失 required/纯 required 环或旧 R74 实机复跑。

离线检查：`python -B -m unittest discover -s src/r74WorldgenSmoke`。R76 的合成矩阵和反例不代表实机通过，实机结果由上面的新 receipt 判定。

## 2026-12-09 主窗实机

[R77 正式包回执](evidence/worlddata-ffd171-r77-20261209-01.json)和[原始六阶段轨迹](evidence/worlddata-ffd171-r77-20261209-01-trace.json)通过 `PASS_REPLAY`。在同一个世界验证必需边与可选环的优先级、原生候选与 `CheckSpawn` 门分离、禁用高优先级规则不透出低层，以及不可投影约束与后续可投影规则的作用范围。未观察自然出生。
