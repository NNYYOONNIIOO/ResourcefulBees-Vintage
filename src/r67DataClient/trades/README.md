# R67 养蜂人均匀折扣：主窗集成切片

只签已有的 R67 成品（`0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af`）、Forge `14.23.5.2859` 和官方 FFD `1.7.1` 文件 `9983436`（`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`），FFD 启用现代村民交易。`TradeLane` 校验实际载入的成品 JAR；不挂钩生产表、生成器或晋升方法。

## 合批与复跑

统一 runner 从已核验 SHA-256 的合并侧车 JAR 抽取以下**三个** `resources/` 条目，按原字节合并进现有验证槽，不能预置目标导出、标签或覆盖定义：

| JAR 条目 | 落点（相对该次 `gameDir`） | 时机 |
| --- | --- | --- |
| `config/resourcefulbees/honeycombs/rb_r67_uniform_trade_probe.json` | 同路径 | 进程启动前，供生产注册独有蜜脾 |
| `datapacks/rb-r67-uniform-trades/pack.mcmeta` | `saves/rb112-r67-data-client/` + 原路径 | 首次载入共享存档前 |
| `datapacks/rb-r67-uniform-trades/data/resourcefulbees/trade_set/beekeeper/level_3.json` | `saves/rb112-r67-data-client/` + 原路径 | 首次载入共享存档前 |

编入 `java/` 后沿用主窗入口 `TradeLane.start(world, player, gameDir)`，在同一集成服线程、同一真实主维度玩家的后续 `WorldTickEvent.END` 调 `TradeLane.tick(world, player)`。等待期间返回 `null`；成功仅返回一次 `JsonObject`，失败抛出并停止。此切片不安装初始 draw pack，不创建存档或改变权限/游戏规则。玩家应留在初始区块附近，且不要在该切片期间另行运行 `/reload`。

`start` 拒绝已存在 `config/resourcefulbees/resources/data/resourcefulbees/{villager_trade,tags/villager_trade}/beekeeper` 的旧导出目录，因为真实命令还会输出其它养蜂人定义和 L5 tag；其它 config 资源和同存档的其它包/实体不清理。第二次 `/reload` 前，仅在本切片私有包内以 `CREATE_NEW` 新增目标定义。复跑由主窗在唯一验证槽空闲时初始化同一合批的干净输入和新回执名，不要对已有见证存档清空 `datapacks`。本切片不启动独立客户端或运行共享 Gradle。

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
python -B "$r/src/r67DataClient/trades/verify-offline.py"
# 下列两项由主窗用固定的合并 SRG 侧车路径、SHA-256 及新回执名运行。
python -B "$r/src/r67DataClient/run-release.py" preflight --probe-jar $probe --probe-sha256 $sha
python -B "$r/src/r67DataClient/run-release.py" run --probe-jar $probe --probe-sha256 $sha --receipt-name $receiptName
# 只读复核（$receiptPath 为归档回执的绝对路径）。
python -B "$r/src/r67DataClient/run-release.py" verify $receiptPath --probe-sha256 $sha
```

离线脚本只读取现有映射/缓存和 R67 JAR；用 Java 8u202 编译、`SpecialSource --live` 重映射、核对三项夹具及关键 SRG 调用。只在既有验证根 `tmp` 下分配一次自有过渡目录并清理；它不产出可发布侧车，也不是实机回执。

## 四帧与断言

| `phases[].phase` | 真正执行的动作 | 新养蜂人 L3 证据 |
| --- | --- | --- |
| `before` | 无命令，定义和导出标签不存在 | 唯一蜜脾无报价，完整拉出 21 个随包 L3 候选 |
| `written` | `/resourcefulbees generate trade beekeeper`；正常回执，等待五个世界 tick，无 `/reload` | 同种子的实际 `Offers` 与基线完全相等；落盘 `reputation_discount` 为 `minecraft:uniform`，数字端点 `0.125`、`0.625`；L3 导出标签 `replace:false` 且恰有一个目标 ID |
| `reloaded` | 第一次真实 `/reload`，配置文件原字节不变 | 三只新村民各有且仅有一项目标报价；原生 FFD `priceMultiplier` 是范围内有限 `TAG_Float`，且至少两个不同取值 |
| `shadowed` | 同 ID 定义复制自生成文件，只把均匀端点改为 `min=max=0.875`，再真实 `/reload` | 只有新生成的目标报价得到原生 float 精确 `0.875`，生成文件仍逐字节不变 |

两次 `/reload` 均从注册的命令分派器进入、观察未取消的真实 Forge `CommandEvent`，并确认原版 `minecraft:chests/simple_dungeon` 战利品缓存对象被替换。Forge 2859 即使取消命令也可能返回 `1`，因此不以数字返回值或聊天回执单独认定 reload。draw pack 只把原 L3 tag 的单次抽取数量从 2 扩到 64，保留原 tag、无重复和 random sequence，避免把随机没抽到当成“不自动重载”。

沿用 [旧命令探针](../../beekeeperGeneratedTradeSmoke/README.md) 的真实 `EntityVillager#getRecipes` 和 Forge `LivingUpdateEvent` 晋升路径：只夹注 FFD 累计经验 10、70，并固定报价 RNG，不改 rank、职业逻辑或报价内容。每帧先从世界 UUID 索引取证，逐个深复制并比较早先村民的原生 `Offers` NBT，**不归一化旧报价**，最后一帧也包含第一次 reload 生成的三只。新村民的 L1/L2 NBT 同种子一致；不同种子或多出新候选时，对 L3 默认报价池忽略顺序和抽样购买数量，核对其余 NBT。此切片不复跑 R65 空桶费用，不验证 L5 报价、成交、补货、自然 AI、现代 26.3 种子一致性或冷重开。

回执中看 `world.trades.observed`（归档 receipt 包装在 `witness` 下）：每帧有世界 tick、命令/刷新观察、鲜样本与旧样本 UUID 及 `Offers` SNBT 的 SHA-256，目标行另带原生 recipe SNBT、倍率与 float bits。`generated_definition`、`generated_level3_tag`、`world_cover` 含路径、原文和 SHA-256；`status: PASS` 和 `assertions` 仅在四帧均通过实际断言时返回。SNBT 摘要用于交叉核对；不变性本身以 JVM 中原生 NBT 的结构相等为准。
