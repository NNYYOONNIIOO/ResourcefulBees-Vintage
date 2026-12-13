# Stock Forge SRG: Sculk 世界包 `/reload` A/B

这是 [旧增长探针](../sculkSmoke/growth/) 的窄分支，不跑旧默认增长矩阵。复用 [旧 SRG runner](../sculkSmoke/run-release.py) 的 stock classpath、进程等待、回执发布和唯一槽函数；不调用其 `main`。真实 Forge 专用侧生命周期、超平坦 `WorldServer` 和真实区块，调用已经注册的原版 `CommandReload`，经 stock 命令管理器与 Forge 总线。探针不调用 `BeeTraitRuntime`、不替换事件监听器、不注入快照。`DedicatedServer.reload()` 和消息由观察子类先调用 `super` 再计数，普通 dedicated 初始化禁止执行（无 EULA、监听端口或客户端）。

**`-02` 冻结时：** Java 8u202 单编 + cached SpecialSource 1.8.3 `--live`（含 main output）；两腿固定输入 `inspect` 通过；12 个纯合同测试绿。两个归档 SRG 均有相同的包私有 Bee 游标签名。`-02` 的主窗实测见末节。

### 首跑失败保留：`-02` 只修原生实体见证

主窗的首场 [R58 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/sculk-world-tags-ffd171-r58-baseline.json) 和[完整日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/sculk-world-tags-ffd171-r58-baseline.forge.log) 原样保留。JVM 退出 `0`，五阶段及原生来源、charge、bloom、实际转化均有数据；合同只因 `zombie_dead=false` 而失败。旧见证没有推进计数，不能把当时的 `orb_xp=0` 签作完成死亡后的 XP 抑制。

固定 Forge 2859 的 `World.updateEntityWithOptionalForce` 对未强制加载的非玩家实体先检查水平 ±32 方块的 `isAreaLoaded(..., true)`；原布置只请求 3×3，未保证需要的 5×5。区块内 tile tick 只需 tile 所在块已加载，能早于整个尸体流程完成。固定 `EntityLivingBase.onDeathUpdate` 直到 `deathTime` 恰到 20 才分发 XP 并调用 `setDead`，随后 `World.updateEntities` 移除实体。本轮先只读记录旧 3×3 时的 gate，再正常补全外围区块，不使用 chunk ticket、不强制 entity tick 或直接调用死亡清理。此为源码支持的夹具诊断；首场没有旧 gate 的实测，`-02` 会明确留下它。

`schema=2` 的 `native_catalyst.corpse_trace` 必须有 25 帧（致死后 tick 0、再逐帧 1..24）。每帧取真正世界时钟、原生 `ticksExisted`/`deathTime`、实际 entity-ID 查找及 `isDead`。要求到 tick 19 仍在世界，tick 20 `deathTime=20`、`dead=true` 且已脱离 ID 索引，直到 24 不再更新；同时保留 `doMobLoot=true`、实际转化、bloom/charge 和最终 XP=0。完整 Forge log 另有 `SCULK_NATIVE_HALO`、`SCULK_NATIVE_TICKS`。比较两腿时唯一不绑定相等的是新加的“填外围前旧 3×3 是否充足”诊断，主行为和完整尸体轨迹仍比较。禁止用旧回执配新候选。

## `inspect` 与主窗唯一槽 A/B

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = "$r\src\sculkWorldTagsRelease"
$a = "$v\inputs\resourcefulbees-1.12.2-r58-50ff5309.jar"
$b = "$v\inputs\resourcefulbees-1.12.2-r59-965dcd5c.jar"
$probe = "$v\sculk-world-tags-release\rb-sculk-world-tags-srg-02.jar"
$common = @('--java', 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe',
            '--gradle-home', "$env:USERPROFILE\.gradle", '--scratch', "$v\run",
            '--ffd-jar', "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar",
            '--probe-jar', $probe,
            '--expected-probe-sha256', '2ed8a8a3745fdd98132441ff05de01dd678487b047977f977e3bffb78c35addd')

# 只读，连 java -version 都不启动。
python -B "$s\run-release.py" inspect @common --mode baseline --port-jar $a
python -B "$s\run-release.py" inspect @common --mode parity   --port-jar $b

# 仅主窗在自己独占时运行：每腿一个 JVM，两腿先后，共用 $v\run\rb-active-instance。
python -B "$s\run-release.py" run @common --mode baseline --port-jar $a --receipt-name sculk-world-tags-ffd171-r58-baseline-02.json
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Check R58 receipt/log and slot before R59' }
python -B "$s\run-release.py" run @common --mode parity --port-jar $b --receipt-name sculk-world-tags-ffd171-r59-parity-02.json
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v\run\rb-active-instance")) { throw 'Check R59 receipt/log and slot' }

# 离线回放。需要两份原回执及各自同名 .forge.log。
python -B "$s\run-release.py" compare `
  "$v\receipts\sculk-world-tags-ffd171-r58-baseline-02.json" `
  "$v\receipts\sculk-world-tags-ffd171-r59-parity-02.json"
```

输入固定：Forge `14.23.5.2859`（SHA-256 `bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d`）、原版 1.12.2 server（`fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e`）、官版 FFD **1.7.1 / 9983436**（`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）。R58 `50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7` 未含快照，R59 `965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2` 含修复 `44c04ab5`。这是归档版本对照，不声称两份 RB JAR 仅相差这个补丁；单独的旧游标红控和 donor 哈希由 [主专项](../../docs/SCULK_1_12_2.md) 记录。

每腿先留 `$v\receipts\<stem>.json`（其中 `witness` 是 Java 实测数据，`hashes` 是核对过的 staging/启动输入）和对应的 `.forge.log`（完整 stdout/stderr、大小和 SHA，不只尾部）。进程确认退出后才发布完整 log；若 JVM 未确认退出、或档案发布失败且启动过，则保留诊断槽，不自动清理可能仍有人使用的目录。已有档案拒绝覆盖。每腿只做 24 个原生世界/实体 tick，其余均为同步命令/游标检查；未实测墙钟，沿用旧 helper 每腿 240 秒超时。运行器无自动第二次尝试。

## 五阶段、两个彼此独立的行为路径

在真正的世界存档目录写 `datapacks/sculk-world-tags-release/data/minecraft/tags/block/sculk_replaceable.json`，`pack.mcmeta` 固定 `pack_format=3`。好包的精确字节为 `{"values":["minecraft:obsidian"],"remove":["minecraft:dirt"]}\n`；坏包为 `{"replace":true,"values":["minecraft:cinnabar"]}\n`，两者都记录实读文件哈希。使用在首次写包前已经构造的 15 个 Bee 游标（每次只更新一次，有独立的等形干地块），不从材料列表或谓词推断结果。

| 采样 | 命令实况 | R58 baseline：泥土 / 黑曜石 / 移动 | R59 parity：泥土 / 黑曜石 / 移动 |
|---|---|---|---|
| `initial` | 无包，无命令 | 转 / 留 / 东 | 转 / 留 / 东 |
| `edited` | 写好包，未运行命令 | 转 / 留 / 东 | 转 / 留 / 东 |
| `applied` | 真 `/reload`，原版 `reload()` 完成 | 转 / 留 / 东 | **留 / 转 / 西** |
| `rejected` | 坏包由生产拒绝，原版 `reload()` **没执行** | 转 / 留 / 东 | **留 / 转 / 西**（上次好包仍发布） |
| `restored` | 删 override 后真 `/reload`，原版 `reload()` 完成 | 转 / 留 / 东 | 转 / 留 / 东 |

Forge 2859 在 `CommandEvent` 被取消时也会返回 `1`。`rejected` 必须同时见到 `vanilla_completed=0`、生产发送的 `Resourceful Bees kept ...` 且点名 `minecraft:cinnabar`，以及读回的已发布行为未动；有效命令必须 `vanilla_completed=1`。转化前后均读实际方块与精确状态，方块变为 FFD 幽匿时 charge `6→5`；供附着的圆石不转换。移动用 seed 1 从中央优先已合资格的两菌脉支撑之一，东侧泥土、西侧黑曜石均得在该步保持原状态。在 R58 观测到旧行为应为 **baseline PASS**；同样的没换材料/没有移动反转在 parity 是 **FAIL**。

`applied` 后、坏包写入前，同一 `WorldServer` 上另建一块相隔的原生对照：实际注册的 `farmers_future_delight:sculk_catalyst` 和 FFD tile，在固定近距位置受真实普通成年僵尸的死亡触发（FakePlayer 走正常致死伤害与 XP 流，未直接调用 `bloom`、未读写注入 cursor 队列）。必须观察到：真 tile 从 idle 到 bloom，队列由 0 到 1，记录死亡来源 `[8,65,88]` 和原生 charge `5`；24 个 world/entity tick 后，**被 RB 好包移除的泥土仍由 FFD 转成幽匿**，bloom 消退、原生死亡流程已完成且实体移除、该区域 XP 为 `0`。两腿这些结果逐字段相同。西侧黑曜石是保持不动的阻隔，不是原生游标遇到黑曜石时独立判断的全面证据。

**不覆盖：** 不是现代世界的 live 对照，也不是完整蜂授粉/实体 charge 调度、远距/湿地/世界生成、多人同步、Anvil 冷读或原生催化体矩阵。这里只签已布置的干地真实转化和一次移动选择，以及 FFD 单点死亡→原生 tile→结果。未改生产、FFD 催化体、现代 host、旧增长 runner/探针或 donor 目录。

## 离线复验

```powershell
python -B "$s\test_contract.py"
python -B "$s\build-probe.py" --compile-only
```

`--compile-only` 只用现有 `$v\tmp` 下单次有界子项，用完即清；预期 `SRG_COMPILED_ONLY 2ed8a8a3745fdd98132441ff05de01dd678487b047977f977e3bffb78c35addd`。不下载、不跑 Gradle。`-02` 对照共用的 sidecar 在 `$probe`，无需重建；若该文件不再存在，执行 `python -B "$s\build-probe.py"` 可按相同缓存导出，已存在则拒绝覆盖；不会覆盖首场 v1 JAR。没有中间 MCP JAR、`.class` 目录或系统 TEMP 产物保留。写集为本目录两个 Java 文件、`build-probe.py`、`run-release.py`、`contract.py`、`test_contract.py` 与本说明。

离线命令、输出与两个固定输入的预检存于 `$v\sculk-world-tags-release\offline-verification-02.log`。
## 主窗主槽实测与双回执冷读

同一 `rb-active-instance` 先后启动 R58 旧行为和 R59 成品，均以 Java 8u202／Forge 2859／原版 1.12.2＋官方 FFD 1.7.1 运行，退出均为 `0` 且已确认、已回收。12 项离线合同复跑全绿，冻结侧包两次 `inspect` 通过，双回执 `compare` 用原始日志复核通过。

| 归档回执 | JSON SHA-256 | 结论 |
| --- | --- | --- |
| [R58 旧行为](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/sculk-world-tags-ffd171-r58-baseline-02.json) | `9cd67e6af5ed924443e13cd38cdc225e7b3a583c39dcb561de0b6c2c238cc5f4` | 好包执行后仍是泥土转、黑曜石留、向东。 |
| [R59 修复](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/sculk-world-tags-ffd171-r59-parity-02.json) | `f27007656d01fbc67757dd604cc6519e67c04cb732f53a8ed00eb03e10fd420a` | 好包执行后确实变为泥土留、黑曜石转、向西；坏包被拒后保持，撤包并重载后恢复。 |

两腿见证均包含 25 帧原生僵尸死亡轨迹。旧 3×3 门槛实测不满足，外围自然加载后满足；第 19 tick 仍在索引，正好第 20 tick 死亡并脱离世界索引，第 24 tick 确认未再更新。原生催化体按 charge 5 将泥土转化、结束 bloom，确证死亡完成后的区域 XP 仍为 0；没有把原生 tile 进度当实体死亡。未运行正常独立专服入口，也未复测旧 FFD。
