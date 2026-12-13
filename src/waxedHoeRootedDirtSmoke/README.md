# R60 蜡锄 × FFD 缠根泥土：stock Forge 点击、拾取与撤回

这份侧车交接时只做过离线检查；主窗实测见末节。已由 JDK 8u202 和 SpecialSource `--live` 离线编译为 Java 8 SRG，R60 固定包及原 FFD 的预检通过，`test_fixture.py -v` 6/6 通过。已有蜡锄生产红绿矩阵与 R58 蜡铲原生实测不是本次实机证据；本次正式包结果使用下列 R60 回执。

## 主窗原样运行

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$fixture = "$repo/src/waxedHoeRootedDirtSmoke/fixture.py"
$pins = @('--port-jar', "$v/inputs/resourcefulbees-1.12.2-r60-48e333dd.jar",
    '--probe-jar', "$v/inputs/rb-waxed-hoe-r60-srg.jar",
    '--probe-sha256', '893d2e1aa782e009f36783847a094a7afc64634ebd98612a0b6c2d8c396035f4')
python -B $fixture run --preflight-only @pins
if ($LASTEXITCODE -ne 0) { throw 'R60 waxed hoe input pin failed' }
# 仅主窗在唯一槽空闲且此回执还不存在时运行：
python -B $fixture run @pins --receipt-name waxed-hoe-r60-ffd171.json
if ($LASTEXITCODE -ne 0) { throw 'Inspect waxed-hoe-r60-ffd171.json; do not clear an unconfirmed slot' }
python -B $fixture replay "$v/receipts/waxed-hoe-r60-ffd171.json"
if ($LASTEXITCODE -ne 0) { throw 'R60 waxed hoe witness replay failed' }
```

内置固定 R60 SHA-256 `48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c`；Forge `14.23.5.2859`、FFD `1.7.1` / Curse `9983436` 原包（SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）。离线重编可用 `python -B $fixture build --out-dir "$v/tmp/rb-waxed-hoe-r60-srg-rebuild"`（目标须新建；用打印的 JAR 路径 / SHA）。纯离线契约：`python -B "$repo/src/waxedHoeRootedDirtSmoke/test_fixture.py" -v`。入口只读复用 R58 的编译、SpecialSource 和私有桌面启动机制；不改其文件或复跑其矩阵。无新实例、Gradle 任务或共享缓存写入；真实启动只保留既有 `work/forge-validation/run/rb-active-instance` 槽。JVM 确认退出并发布回执后才回收，否则保留诊断。

## 证据必须区分三个点击

新生存整合服，两端用一把只在开场放入的、无附魔、128 最大耐久蜡锄。目标是 Forge 注册的原 FFD `BlockRootedDirt`，不是代用品；FFD 已经处理的无遮挡非底面路径不重跑。本探针等待真正的客户端同步，用玩家射线命中指定面，再调用 `PlayerControllerMP.processRightClickBlock` 发原生点击；不直接调用 `Item.onItemUse[First]`、不手发 Forge 事件、不伪造服务端包。每行都要有两端各一次 `RightClickBlock`、一次真实服务端 `PlaceEvent`，及客户端本地预测未提前改方块或扣耐久。

| TSV 动作 | 两端最终状态 | 垂根与耐久 |
| --- | --- | --- |
| `covered-side` | 上方石头仍在；点 `SOUTH`，缠根泥土变普通泥土。 | 点击面相邻空间生成一份 FFD 垂根；同 UUID 自然拾取入背包累计 1；剩余耐久 128→127。 |
| `bottom` | 无遮挡悬空缠根泥土；玩家从下方点 `DOWN`，变普通泥土。 | 下方相邻空间生成一份垂根；第二个 UUID 自然拾取、累计 2；127→126。 |
| `covered-veto` | 新的上覆石头样本，只在该次放置事件上设取消；服务端回读缠根泥土，客户端同步仍为缠根泥土。 | 单独记录 `veto=1`，30 刻观察内无垂根生成/拾取，库存仍 2、剩余耐久仍 126。这不是第三次成功发放。 |

正例记录 `EntityJoinWorldEvent` 的原实体、应在的相邻格及其物品计数，再由正常玩家碰撞触发 `ItemPickupEvent`，校验同一实体、实体被消费与实收数量。如果随机掉落飘远，等原版延迟过去且实体落地后，夹具只移动玩家到实体旁，不移动掉落实体、不改拾取延迟、不替代碰撞或发物。由服务器状态最终与真实客户端一致时才收录每行。

`waxed-hoe-rooted-dirt.tsv` 使用 `rb-waxed-hoe-rooted-dirt-v1`、随机 nonce、固定三行动作和 `PASS WITNESS native-hoe-right-click-and-pickup`。成功回执必须同时具备原始 TSV 及 SHA-256、固定输入指纹、`level.dat` 实存、私有 JVM 真实退出 `0`。控制器/挖速/其它锄地规则/附魔/副手/第三方事件与第二 JVM 冷重开均不属于本探针；`replay` 只读检查封存回执，不能替代首场实机。

## 主窗实测与冷读

R60 成品与官方 FFD 1.7.1 的 stock 客户端 `PASS`，整合服和客户端各观察到三次原生点击。`SOUTH` 上覆侧点和 `DOWN` 底面各生成一份原生垂根，两个不同实体都由正常拾取入包，最终共 2 份；剩余耐久依次 `128 → 127 → 126`。第三次放置被 Forge 拒绝，服务端保留缠根泥土并同步客户端，没有新掉落／拾取，耐久仍 `126`。JVM 已确认退出 `0`，已核实存在实际存档并回收唯一槽。

[实机回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-hoe-r60-ffd171.json) SHA-256 `ffc9ddbed758b2e7794c025c81ec6401224c7782908662c81f9194db14f55754`；内嵌原始 TSV SHA-256 `59b327e8255f3cc93e6888e288e01d2ce1ebe477e8cc4013833735fac0cffd90`。6 项合同通过，`replay` 从原始 TSV 核对动作，不用离线测试替代实机，也没有重跑 R58 蜡铲。
