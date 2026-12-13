# 固定 26.3：养蜂人默认报价的实际产物数量

[逐条证据 TSV](effective-counts.tsv) 有 **119 行候选**，以等级、完整交易 ID 排序。每行保留原 `gives.id`、模板 `count` 和单数字段是否出现、旧复数函数的 uniform 区间、实际生效的 26.3/R61 产物数量。等级五的 21 种罐各有独立交易 ID，不按共同的 `gives.id` 合并。

| 等级 | 原表候选 | 有旧 `given_item_modifiers` | 有显式 `gives.count` | 有单数 `given_item_modifier` | R61 → 26.3 的实际数量差 |
|---|---:|---:|---:|---:|---|
| 1 | 2 | 2 | 0 | 0 | `beekeeper/1/wax`、`beekeeper/1/bee_jar`：1–4 → **1** |
| 2 | 4 | 0 | 0 | 0 | 无：都为 1 |
| 3 | 21 | 17 | 0 | 0 | 无：3 个彩虹蜜产物、14 个蜜脾的旧区间都是 1–1；另外 4 条无旧键 |
| 4 | 70 | 0 | 0 | 0 | 无：两条普通巢和嵌套 `tiered_hives` 的 68 条，都是 1 |
| 5 | 22 | 21 | 0 | 0 | 无：21 个装蜂罐的旧区间都是 1–1；蜂后旗帜无旧键，数量 1 |
| **合计** | **119** | **40** | **0** | **0** | **仅两条** |

**79 条没有复数键的记录也都只卖 1**；没有另一处显式计数或生效 modifier。这里数的是每条**成功生成的报价的产物栈**，不是 `wants.count`、每级两次抽取、库存/使用次数、组件里的内容数量，也不是断言两端都能接入全部候选。缺失内容/映射不在本审计内。

## 冷读复放

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$r/src/beekeeperEffectiveCountAudit"
python -B "$s/scan.py" --validation-root $v
# 单列全部 40 条旧键（保留等级与完整 ID）：
Import-Csv -LiteralPath "$s/effective-counts.tsv" -Delimiter "`t" |
    Where-Object legacy_plural_set_count -ne 'absent' |
    Format-Table rank,trade_id,gives_count,legacy_plural_set_count,'26_3_sell_count',r61_sell_count -AutoSize
```

需要 Python 3.11+ 和已缓存的 `D:/java25/bin/javap.exe`。可用 `--mc-install` / `--javap` 指定相同输入的另一位置；SHA 不变。`--print-tsv` 把同一重计算结果写到 stdout，不覆盖基准。默认校验固定 TSV 的字节；本地约 5 秒，预期 SHA-256 `8430f34c73ced1ccbff0e676ef0d15e3035bd4d0f6ef760b2c5baf773c87062d`。直接读 JAR ZIP 和类字节码，无解包副本；`javap` 使用现有 `$v/tmp`，不启动游戏、不请求实例、不调用 Gradle，也不使用系统 TEMP。

`scan.py` 固定五份完整输入（路径与 SHA-256 在脚本内）：Mojang 客户端 26.3、源重建实际使用的 NeoForge 26.3.0.46-beta patched engine、同源 RB `2.0.1-alpha.1`、DFU `10.0.21`、以及归档端口 R61 `caa22635`。不从滚动构建产物取输入。由五个 `trade_set/beekeeper/level_N` 遍历 `tags/villager_trade`，断言唯一可达候选与所有分级文件闭合；R61 的 `main` / `generated` 两树与 donor 原始 **130** 个文件（5 set、6 tag、119 trade）逐字节相同。

### 可执行路径，而非作者表意图

- 原版和 patched engine 分别反汇编：`VillagerTrade.lambda$static$0` 绑定 `gives` → `ItemStackTemplate.CODEC`，只声明可选的 **`given_item_modifier`**。DFU 的 `OptionalFieldCodec.decode` 按声明的名称查 `MapLike.get`；缺失即返回 `success(Optional.empty())`。旧复数键**不执行，也不导致拒绝**。这不是 `TradeData` 或作者期望的解释。
- `ItemStackTemplate` 的模板计数 codec 是 `intRange(1, 99)`、缺省 **1**。`create()` 以该数量建栈，验证成功后返回该栈。`VillagerTrade.getOffer()` 的空 modifier 分支绕过 `LootItemFunction.apply`，把栈交给 `MerchantOffer`；后者 `getResult()` 返回原栈、`assemble()` 复制。固定 RB mixin 清单无报价/codec 替换；清单也固定哈希。脚本验证对应编译路径，不是用脚本模拟游戏中已观察到的 119 条成交。
- R61 `BeekeeperTradeTable.loadTrade` 恰好相反：把旧 `function: minecraft:set_count` 读成 `Stack.count`。`Count.roll` 的区间是闭区间；`LegacyTradeOffers.offer` 用它建实际报价，按物品堆叠上限夹取。空蜂罐的上限 16，蜡沿用普通物品上限；这里的 1–4 不受夹取影响。此差异来自同源字节的解析，不需要改随包 JSON 或碰 FFD 原生职业。

## R62 生产和验收移交

**生产最小合同：**不要再提升旧 `given_item_modifiers` 为 `Stack.count`。对需要兼容的旧键按 donor 当作未知、不执行、不读取其形状；同一条有单数和复数时只看单数。`gives.count` 明写值照旧，缺省 1；保留正常单数内联 modifier 的现有支持与执行顺序，非法单数仍使候选失败、不会回退至复数字段。这不扩大到任意 codec/函数或其它未知键，也不改变发布、选池、uses/XP、支付区间、折扣、组件、FFD 1.7.1 (`9983436`) 或既有 `Offers.Recipes`。已落盘 R61 `sell.Count=2`（或其他合法旧值）不能批改为 1。这里要求数量语义一致，不要求保留旧数量抽签消耗的 RNG：这两条每次生成不再消耗旧的数量随机抽取，同 seed 的新报价支付结果可能变化，但仍须在原区间。

| 已有验收 | R62 要求 / 不应变化 |
|---|---|
| `BeekeeperTradeTableTest.retainsSourceCountsComponentsAndCodecDefaults` | 蜡的 `gives.count` 从 `1..4` 改断言 `1..1`，补空罐；`wants` 原区间不变。可为 119 条的默认产出增加独立字面量 `1` 断言。 |
| `LegacyTradeOffersTest` | 空罐上界 RNG 的实际结果从 4 改为 1，蜡同样要能在上界 RNG 下抓到旧行为。通用循环只断言 `recipe.sell.count == trade.gives.count.max` 会随错误实现自洽，不应作为唯一断言。 |
| `BeekeeperWorldTradeTest` | 原来以两键冲突为拒绝的例子应验证「单数有效、复数不执行」。分别验证只含坏形状旧键仍缺省 1、显式 `gives.count:2` 不被复数覆盖、与有效单数同在时只执行单数。保留非法单数/旧版包计数溢出等原有负例。 |
| `src/beekeeperWorldTradeSmoke` | 复用同一个 SRG Java 侧车；Python 的新候选 contract 令 `initial` / `edited` / `restored` 的蜡和空罐都精确为 **1**。保留 `applied` / `rejected` 纸 **3**、独立实体、真实命令完成/拒绝计数、保留报价 NBT 完全一致。同一候选内固定 seed 的默认帧仍可逐行相等；不跨版本要求新报价支付/NBT 字节相同。 |
| `BeekeeperTradeChecks.selectWax` / 冷存档 / 蜂后旗帜 | 已有 workstation 真实购买按实际报出的栈比对数量，其 `1..4` 的新报价检查仍会绿，不能单独签新数量；若把它用作新生成数量的判据，收紧新蜡/空罐为 1。已有存档检查应继续比较**存下的** `sell`（不是把旧堆强制为 1）；蜂后旗帜、图案/译名和装蜂罐计数不变。本切片无须重跑这些旧验收。 |

**现有真实 Forge 对照（从档案冷读，不是本脚本启动）：**`$v/receipts/beekeeper-world-trade-ffd171-r61-02.json`，SHA-256 `eccdacbf2209d5c1c1a7b96f5b1dfda30706d4236ed620ebecef81feb669edfa`，`passed:true`、已确认子进程退出 0；同一侧车 SHA-256 `8f9a1f090f933da8738a13f6a7ed2b3b5ff34de1551f45b922a34736a43f694b`。五帧报价**条数** `2/2/1/1/2`；三帧默认是蜡 ×1、空罐 **×2**，两个包代帧均是纸 ×3。该 seed 已给空罐红证据，不能用它单独证明蜡 1–4 的上界；用上界单测补足。保持 R61 `-02` 回执与旧准则原样；R62 用新回执/新默认数量准则。R61 首轮 ID 0 的旧合同误拒不是产物差异。本审计不签 R62 实机，也不宣称在 26.3 世界中逐条成交。
