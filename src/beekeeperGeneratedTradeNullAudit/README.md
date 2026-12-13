# Beekeeper 交易生成：作者字段的 JSON `null`

**范围：** `/resourcefulbees generate trade beekeeper` 将启动态 `tradeData` 导出为交易定义，不是服务器加载生成交易的那一层。固定 26.3 视对象内显式的 JSON `null` 为未填写；归档 R63 会因数值字段 `null` 令整批导出失败。修正只把对象的六个现有作者字段按原缺省输入处理，不改变导出文件格式，也不把 `"tradeData": null` 视为可交易。

| 同一份蜂脾输入 | 固定 26.3 原生解码 / Forge 修正后导出 |
|---|---|
| `tradeData: {}` | 可交易，产物数量 1；无第二支付，次数 8、XP 3、折扣 0.05 |
| 有 `tradeData` 对象，`amount`、`maxTrades`、`xp`、`reputationDiscount` 均为 `null` | 同上，Forge 写出单数 `given_item_modifier`，不是 `gives.count` |
| `secondaryItem: null`，`amount: 3` | 不写第二支付；保留产物数量 3 |
| 已注册桶作为第二支付，`secondaryItemCost: null` | 第二支付是 `minecraft:bucket` 的 1–4 uniform；其它显式有效值保持不变（数量 2、次数 6、XP 4、折扣 0.125） |
| `tradeData: null` | 不可交易，不产生定义，也不加入 L3 标签 |

固定同源 RB JAR 中的 `HoneycombRegistry.parseRegistryData` 使用 `HoneycombDefinition.codec(id).optionalFieldOf("honeycomb").codec()`；`TradeData.CODEC` 对两个整数 provider 用 `fieldOf(...).orElse(...)`，其余字段用 `optionalFieldOf(..., default)`。`ReferenceCases.java` 执行同一个**发布前同源 JAR 的真实 codec**，用已缓存、校验 SHA 的原版 26.3 引擎引导静态注册表；真实 `SetItemCountFunction` 编码使用与 `TradeCommand.createBeekeeperTrade` 同样的工厂，无 NeoForge loader 或世界。五个输入直接复用 Forge JUnit 夹具字节。

Forge 冷验对归档 R63 做 SRG→MCP 转换，JUnit 通过真实 1.12 `CommandHandler` 运行权限 2 叶子，从临时启动目录读取蜂脾定义并检查实际落盘文件。旧端返回 0，根因 `Invalid trade number provider for secondaryItemCost: null`，**18 条中只有新正例红**；同一归档只覆盖当前 `GenerateTradeJson` 后 **18/18 绿**。负例 `amount: true` 仍被 Forge 拒绝且不写盘。没有调整非空非法 provider、既有无 `type` 区间兼容、交易读取或自动 `/reload`；没有签新实机、L5 报价或完整 modern codec 等价性。R63 实机证据和归档不变。

## 冷复验（不启动游戏或 Gradle）

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
python -B "$repo/src/beekeeperGeneratedTradeNullAudit/check-offline.py" `
  --gradle-home "$env:USERPROFILE/.gradle"
```

默认使用现有 `D:/java25`、`C:/Program Files/Java/jdk1.8.0_202` 和 `D:/curseforge/minecraft/Install`；可用 `--only reference` / `--only forge` 分跑，`--raw` 查看红绿 JUnit 原始输出。只读现有缓存，用外部 `work/forge-validation/tmp` 中一个有界且结束删除的目录。预期 **5 个 `RB26_TRADE_NULL`、`ARCHIVED_R63_RED … 1 expected failure`、`CANDIDATE_OK 18 tests`**。Forge 固定 14.23.5.2859、Java 8u202、FFD 1.7.1 文件 9983436（本例不走 FFD 行为）；基线 R63 SHA-256 `537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed`。

## R65 stock 实测：通过

[完整实机合同与归档](../beekeeperGeneratedTradeSmoke/README.md#r65-null-bucket-实测通过)。主窗在固定 R65、Forge 2859 / 官方 FFD 1.7.1 `9983436` 跑 `--null-bucket`，进程退出 `0`，冷读通过。原回执 `work/forge-validation/receipts/beekeeper-generated-trade-null-ffd171-r65-01.json` SHA-256 `380a5c4a3e31f175cdfd631d5fbf57fc6926cab3b0ae0887fea9361edd4460f4`。这份实机证据独立于上文的固定 26.3 codec 和 R63 离线红绿。

- `before`：L3 共 21 条，无目标报价，也没有生成文件。
- `written`：真实生成成功，未 reload；实际定义将显式 `secondaryItemCost:null` 写为原版空桶的 `uniform` 1–4，保留数量 2、限 6 次、XP 4、折扣 0.125；新村民仍为 21 条、无目标报价。
- `reloaded`：显式 `/reload` 一次，新村民的 L3 报价共 22 条，含唯一目标（9 株金玫瑰丛 + 1 个空桶换 2 个蜂脾）；报价未使用，限 6 次，原生 FFD NBT 为 XP 4、倍率 0.125。两名旧村民的身份和报价 NBT 指纹及生成文件 SHA 保持原样。

仅签这一条 L3 有效输入，不用一次空桶结果证明分布、折扣或成交结算；整段 `tradeData:null`、其它字段空值和非法值仍只属离线证据。L5 仍仅见标签写盘，无 L5 报价或 26.3 真重载结果。
