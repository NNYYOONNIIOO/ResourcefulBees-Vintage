# 育种配方：普通物品集合的 `neoforge:difference`

常规数据包可用“食料标签减去禁用标签”，无需为每个配方复制允许清单。[共用数据包](../test/resources/breeder/difference-packs/flower-exclusions/)仅含 1.12.2 已有原版物品：从虞美人、兰花、滨菊三种食料中排除虞美人和滨菊。兰花和虞美人在 Forge 上共享旧注册名 `minecraft:red_flower`，所以不能按旧物品 ID 粗略排除。

- 固定 26.3：`BreederRecipe.MAP_CODEC` 的双亲使用 `ParentInput.CODEC`，后者的 `feedItems` 走 `Ingredient.CODEC`。固定 NeoForge `26.3.0.46-beta` 的 `NeoForgeMod` 注册 `neoforge:difference`；`DifferenceIngredient.CODEC` 解码 `base` / `subtracted`，`test` 是 `base.test(stack) && !subtracted.test(stack)`。离线入口使用固定的 RB JAR、patched Minecraft 和真实 NeoForge 实现，原生读取这份包的元数据与两个 item tags，验证兰花允许、虞美人／滨菊排除、非成员蒲公英拒绝，以及少于两朵仍不匹配。只为 Codec 注册同一类型、准备空 FML 环境和原生注册表；未跑整套 mod lifecycle、世界或 26.3 机器 ticker。
- 归档 R62 在同一包准备阶段明确报 `Cannot decode breeder recipe rbdifference:flower_exclusions: Unsupported breeder ingredient`，20 条旧规则的 active 快照引用保持不变。候选只让育种机接受一层差集，两个操作数可分别是现有可绑定的单 ID、非空 ID 数组或 `#标签`。继续用当前标签快照与 `LegacyItemIds`，显示样本也走同一谓词，不把被扣除的旧元数据变体显示成合法食料。已有配方顺序、耗料、返还和库存代码不改。
- Forge 离线矩阵走实际数据包索引、标签合并、育种解码和生产 `TileBreeder.update()`（内存世界手动调用）。第 99 次前库存不变；第 100 次正例只消耗两朵兰花、一份燧石和一份海晶碎片，保留双亲，产出一颗钻石和两个玻璃瓶。排除、非成员、数量不足四个负例的 29 槽与序列化库存不变；非法操作数仍不发布快照。另复核 15 项现有育种配方回归（包括 20 条默认规则）。

## 冷验入口

```powershell
Set-Location -LiteralPath 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
python -B .\src\breederDifferenceParity\check_offline.py
```

预期退出 `0`，输出 `REFERENCE_26_3 ... orchid=match ...`、`BASELINE_R62 ... rejected=unsupported-ingredient active=unchanged`、`CANDIDATE_FORGE OK (18 tests)`。`--only reference` 只跑 26.3，`--only baseline` 只复现 R62 拒配方，`--only forge` 复跑 R62 + 候选。默认使用 `D:/java25`、`C:/Program Files/Java/jdk1.8.0_202`、本地 Gradle 缓存、`work/forge-validation` 的固定 26.3 产物、Forge 2859 mapped 依赖与官方 FFD `1.7.1 / Curse 9983436`（包括缓存的 MCP 同版）。归档 R62 SHA-256 `a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01`。脚本只读现有映射；若默认路径变化，可用 `--mapping` 指向 SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3` 的同一文件。新类只输出到验证根 `tmp/breeder-difference-*` 并回收；不下载、不调用 Gradle、不使用共享运行槽。

定向 JUnit 类是 `com.teamresourceful.resourcefulbees.data.BreederDifferenceTest`。生产／测试已固定 `029161fc532b91484eb52db2d31fdad18e1a7a9d`。改动只进入育种配方读取；没有新的注册、存档字段、FFD 交互或新版物品。嵌套差集、组件／捕获罐等自定义操作数仍明确拒绝。对有重叠规则的数据包，过去加载失败的规则一旦可加载，会按既有优先级参与匹配。

### 归档 R62 红、R63 绿原件

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$repo/src/breederDifferenceParity"
python -B "$s/check_offline.py" --raw --release-r63
```

- [第一次冷复跑摘要](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-difference-r62-a-b-offline.log)，SHA-256 `7dddd377f6373813391e0176097d97054db3bc6c68fd8256a898a22ab5dce4ff`：固定 26.3、R62 红、R62 + 编译单文件覆盖的候选 18 项绿。
- [真归档 R62/R63 冷跑的 JVM 合并输出](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-difference-r62-r63-offline-raw.log)，SHA-256 `65c4e79def6e467182f093ab01f3f7801528436746f3f3139576ae7554d2ab7a`：包含实际无筛选的参考／红／绿 JVM stdout+stderr、预期的离线注册警告和 JUnit 输出。固定 R62 的 `Unsupported breeder ingredient` 被负测捕获并检查，不是一个崩溃进程；R63 直接使用逐字节固定的发行制品，私下反映射后单独做绿 JVM 类路径，不叠加本地生产源码，也不带 R62 类。外层退出 `0`，结果是 `REFERENCE_26_3 …`、`BASELINE_R62 … active=unchanged`、`ARCHIVED_R63 OK (18 tests)`。真实 Java 类执行不等于游戏运行。

## R63 发版单槽合同

直接复用 R61 育种实机启动器的 Forge/FFD 缓存、JDK 8u202 私有桌面和加锁/退出判据；**只复用传输**。历史 `rb.breederRepairCost.*` 启动旗帜、租约 marker、槽内侧包文件名仍由已签启动器提供。槽内该文件的字节来自新差集侧包（双重散列），只有 `rbbreederdifference` 的探针类和四个夹具文件；旧 R61 修理费探针和签收合同不参与，也不复跑已签的 QUICK_MOVE 或 Anvil。R63 生产包不含探针。主窗只需按以下三行走完一场（在唯一槽归还后才执行 `run`）：

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederDifferenceParity'
python -B "$s/run_stock.py" preflight
if ($LASTEXITCODE -ne 0) { throw 'R63 difference preflight failed' }
python -B "$s/run_stock.py" run
if ($LASTEXITCODE -ne 0) { throw 'R63 difference runtime failed; inspect receipt and slot' }
python -B "$s/run_stock.py" verify
if ($LASTEXITCODE -ne 0) { throw 'R63 difference replay failed' }
```

不传任何 `--port-jar`／探针路径即固定 [R63 归档](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r63-537094b9.jar) SHA-256 `537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed`、[差集侧包](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-breeder-difference-r63-srg.jar) SHA-256 `b95913c2394d71e450feb6d318b8b0967a6d671b8e2d3706912099066bc48a4b`、官方 FFD `1.7.1 / Curse 9983436` 及 Forge `14.23.5.2859`。已成功冷编与 `preflight`（`PINNED_INPUTS_OK_NOT_LAUNCHED`）；不需 Gradle。可冷复核 `python -B "$s/test_stock.py" -v`（8 个合成合约测试，不是实机）与 `python -B "$s/run_stock.py" build --check-only`；若外部侧包缺失，用 `build` 只发布同哈希的归档，已有同字节则只核对。`build`/`preflight` 专用暂存都在验证根 `tmp/breeder-difference-*` 并回收，不占槽。

**场景与红绿判据。** 私有桌面单人整合服，全新生存超平坦主世界、seed `9983436`，仅仅是机器夹具，不是自然世界分布样本。确认真实本地连接后，探针先验证 20 条内置配方及夹具尚未加载，在该世界 `datapacks/flower-exclusions` 写入与离线完全相同的四个文件，由整合服务器作为授权发送者执行原生 `/reload`（经 Forge `CommandEvent`，不是直接 `prepare`／`publish`，也不打开聊天）。必须返回 1，实际快照从 `20→21`、恰好出现一个 `rbdifference:flower_exclusions`。缓存 `javap` 核对 SRG `ICommandManager.func_71556_a`、`World.func_82737_E`、Tile 的 NBT 方法和正常客户端关闭；探针不调用 Tile 的 `update()`。

- 真机放置后，五台机器同一世界年龄 `0 / 99 / 100` 观察三次。**蓝色兰花 5 朵**：99 tick 未改变，100 tick 从 5→3 朵、燧石 4→3、海晶碎片 3→2，不动双亲；产出正好钻石 1 个与无自定义 NBT 的玻璃瓶 2 个。其余槽仍空。
- **虞美人、滨菊**在 base 中同时被扣除；**蒲公英**不属于 base；**1 朵兰花**不达数量门槛。四台全程计时 `0/0`、29 槽含数量／metadata／NBT 不变。虞美人与兰花的旧物品 ID 相同，只靠 metadata 区分。
- 通过条件是同 `run_id` 的原始 TSV（3 个头行 + 15 个全槽观测）、真实私有 JVM PID/退出 `0`、相同原版／模组与实际写入世界包的哈希、JSON `PASS`，以及 `verify` 冷读 `PASS_REPLAY`。`COMPLETE` 或只见钻石不足以通过。

正常至少等待约 5 秒的自然机器 tick 加客户端和世界启动／退出；加入/观察上限 160 秒，外层 420 秒，不自动重试。默认 `receipts/breeder-difference-r63-01.json` 与 `breeder-difference-r63-01-world-ticks.tsv`；新一次用 `run --receipt-name <new>.json` 并以 `verify --receipt "$v/receipts/<new>.json"` 冷验。已有同名回执不覆盖。确认子 JVM 已退出且回执发布后回收 `run/rb-active-instance`，无法确认时保留槽。该范围不签撤包、玩家权限、GUI/JEI、保存重开、独立专服或其它差集语法。


## R63 主窗实测签收

主窗用上述冻结 R63／侧包、Forge 2859 与官方 FFD 1.7.1 实跑一次，私有 JVM 正常退出 `0`；我从归档 JSON 和原始 TSV 独立冷读得到 `PASS_REPLAY`，未重跑游戏。同一 `run_id` 下真世界包在服务端 tick **52** 经 `/reload` 使快照 `20→21`；5 台生产机器各记录全部 29 槽。tick **151**（第 99 次）兰花组库存未动，tick **152**（第 100 次）消耗 2 朵兰花、1 份燧石和 1 份海晶碎片，保留双亲，产出 1 颗钻石和 2 个无自定义 NBT 的玻璃瓶。虞美人、滨菊、蒲公英和单朵兰花四组保持零进度、无产物且序列化库存不变。此次收据不扩大到其他谓词、撤包/重开、GUI/JEI 或独立专服。

- [JSON 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-difference-r63-01.json)，SHA-256 `46d1c34ff37df7aa467b397c12c48c96123c6cc557a1ad6b6612acd66e567982`。
- [原始逐 tick TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-difference-r63-01-world-ticks.tsv)，SHA-256 `efc78449a93a7b6163f5fcb77e19e42a27c498535b8c90a5416aedd5dc2526b5`。
