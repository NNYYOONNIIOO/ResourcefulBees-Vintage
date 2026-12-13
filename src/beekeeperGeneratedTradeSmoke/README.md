# 命令导出的养蜂人交易：stock SRG 见证

这个侧车只检测「实例 config 导出 → 服务器显式重载 → 后续 L3 报价」。它不重放 R62 的 L1 世界包五帧，也不调用生产读包、生成或交易选择方法作为测试入口。命令/固定 26.3 的来源区分见[原审计](../../docs/BEEKEEPER_GENERATED_TRADE_CONFIG_AUDIT.md)。

## 可执行合同

1. 启动前只放一个 `config/resourcefulbees/honeycombs/rb_generated_trade_witness.json`，让生产注册 `resourcefulbees:rb_generated_trade_witness_honeycomb`，不注册对应储物块。真实 SRG 预检确认成品 RB/FFD 的静态路径和 JSON 均无此 ID。夹具的作者数量 `tradeData.amount:2`、`maxTrades:7`、`xp:5`。
2. 同一新世界只预置一份 `trade_set/beekeeper/level_3.json`：保留随包的原 tag 引用、`allow_duplicates:false` 和 random sequence，仅把 `amount` 从 2 扩到 64。**世界包不包含目标 tag 引用或定义**；前三帧目标 ID 只能来自命令真正写出的 config。独立合同要求 L3 生成条数小于 64，排除“抽样用尽但目标尚未被抽到”。不靠命中某个随机位次。
3. 每帧新生一只真实 `EntityVillager`、设为已注册 RB 职业、核对世界索引并走 `getRecipes(null)`。原生生成 L1 后，只夹注 FFD 原生累计经验 10 和 70，分别投递一次真实 Forge `LivingUpdateEvent`；由正常 RB/FFD 订阅者晋升到 L2/L3，不直接调用职业或推进函数，也不手写 rank 或报价。实测对象是 stock 的 `MerchantRecipe` 和原生 `Offers.Recipes`，不是纯测试表或牵引自然 AI/交易成交的验证。每帧重新读取所有先前实体的身份及其全表 NBT 指纹，保留本帧之前的报价。

| 帧 | 真实命令 | 新养蜂人 L3 目标报价 |
|---|---|---|
| `before` | 无；目标 config 定义和两级标签尚不存在 | 无 |
| `written` | `/resourcefulbees generate trade beekeeper`，正常管理员回执，vanilla reload 0 次 | 仍无；归档实例 config 实际写出的 L3 tag、目标定义与 L5 tag |
| `reloaded` | `/reload`，未拒绝且原版 reload 完成 1 次 | 目标蜂脾 **×2**，付 8–16 金玫瑰丛、最大使用次数 7、经验 5；之前两只原样 |
| `shadowed`（可选） | 仅在同一世界包加同 ID 的定义、再 `/reload` | 同物品 **×5**，付 7 金玫瑰丛、次数 9、经验 6；未改 config 字节，前三只原样 |

`written` 起归档三个 UTF-8 文件的原始文本和 SHA-256，并与 JVM 帧逐一核对。L3 tag 必须 `replace:false`，前四条是静态随包引用且仅追加目标一次；定义的 `gives` 没有 `count`，单数 `given_item_modifier` 必须是 `minecraft:set_count`/`2`，不接受复数或拿显式模板量 2 冒充。L5 tag 只是同一命令的附带写盘证据；**未检验 L5 报价**。也不签随包/mod 层真实遮盖（可选帧只测 world）、目录之外的覆盖、ZIP、无 OP、冷重开或现代热重载。真实 Forge `/reload` 进入 config 是移植行为，非固定 26.3 的重载合同。

## 只读前检和主窗单次启动

Java 8u202、Forge `14.23.5.2859`、FFD `1.7.1` 文件 `9983436`。构建侧车不读 `main.output`、不链接成品、不下载。离线校验只写现有验证根 `tmp` 内一个有界过渡目录且清理；导出模式仅发布一个不可覆盖的侧车，不写仓库缓存。以下命令不使用共享 Gradle。

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = "$r\src\beekeeperGeneratedTradeSmoke"
$probe = "$v\inputs\rb-beekeeper-generated-trade-srg.jar"
$probeSha = '7c220efea8239b37acd8f973f6b0700704e6326e5f934a942a5193f489642444'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
python -B "$s\test_contract.py"         # 25 项合成合同反例/正例，不是实机结果
python -B "$s\build-probe.py" --compile-only
if (-not (Test-Path -LiteralPath $probe)) { python -B "$s\build-probe.py" }

# 取主窗不可变构建回执；不用滚动 build/libs。
$pin = Get-Content -LiteralPath "$v\receipts\systems-ffd171-r63-build-pin.json" -Raw | ConvertFrom-Json
$common = @('--gradle-home', "$env:USERPROFILE\.gradle", '--scratch', "$v\run",
            '--port-jar', $pin.jar, '--expected-port-sha256', $pin.sha256, '--ffd-jar', $ffd,
            '--probe-jar', $probe, '--expected-probe-sha256', $probeSha)
python -B "$s\run-release.py" inspect @common   # INPUTS_OK_NO_LAUNCH，不预留槽
# 仅主窗在 rb-active-instance 可独占时执行一次。删掉 --cover 即三帧。
$receipt = 'beekeeper-generated-trade-ffd171-r63.json'
python -B "$s\run-release.py" run @common --receipt-name $receipt --cover
python -B "$s\run-release.py" verify "$v\receipts\$receipt"
```

候选前检已通过 R63 归档 `537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed`；R62 只读 `inspect` 返回 `R62_REFERENCE_ONLY_NO_LAUNCH`，不可作为这个正式实证。侧车单场约 10–30 秒（估计；用共享 headless 机制，进程硬超时 240 秒，无重试）。成功合同要求实际 JVM 退出 0，三行或四行 `RB_BEEKEEPER_GENERATED_TRADE PHASE` 与 `RB_BEEKEEPER_GENERATED_TRADE OBSERVED <run_id> phases=3|4` 唯一匹配。验证根保留同名 `.json` 与完整 `.forge.log`；可在实例回收后冷读，不覆盖。失败也记录凭据；未确认退出/未成功归档不清理已启动诊断槽。前检和离线自测不计作实机结果。

## R63 主窗实机与冷读：通过

主窗已在唯一槽用 `--cover` 实跑一次并通过 `verify`，JVM 退出 `0`，槽回收。现成证据（不要为归档重跑）：`work/forge-validation/receipts/beekeeper-generated-trade-ffd171-r63-01.json`，SHA-256 `aa17c6d9d77ef1339ccaa321117076048cab7fdaa12e1ef7d9885d28af1902b5`；同名 `.forge.log` 为 44,416 字节，SHA-256 `5eae0c47d1f9f48d3b87df6ef3368da0f9fc3de6412bbedba6bac636f207fb84`。成品和侧车仍为上列 pins。

| 实际帧 | L3 全池报价数 | 目标报价 | 同一批保留的旧实体 |
|---|---:|---|---:|
| `before` | 21 | 无 | 0 |
| `written` | 21 | 无；生成命令成功、未 reload | 1 |
| `reloaded` | 22 | 9 金玫瑰丛换 2 蜂脾；7 次、经验 5 | 2 |
| `shadowed` | 22 | 7 金玫瑰丛换 5 蜂脾；9 次、经验 6 | 3 |

`config_exports` 含 L3 标签 21 条、L5 标签 23 条和唯一目标定义的实际原文；定义 SHA `d0cef86f9a24bd6d5804b467a728f9524c12993b25ecaaf6ff52276c659f1bcd` 在写盘后各帧相同。两次显式 `/reload` 均各完成一次原版入口。这里只签本合同的 L3 生成写入/重载/同 ID 世界遮盖；L5 仍只见证命令写出标签。

## R65 独立验收：`--null-bucket`

只追加一个启动输入变体，不重跑 R63 的 `shadowed` 或 R62 世界包矩阵。runner 将以下原文写入新世界所在实例的 `config/resourcefulbees/honeycombs/rb_generated_trade_witness.json`，不放进交易数据包；世界包仍**只**扩大原 L3 tag 的抽取上限，不供应目标定义或 tag 引用。JVM 用 Forge 注册表确认 `minecraft:bucket` 就是 vanilla `Items.BUCKET`。

```json
{"honeycomb":{"block":false,"edible":false,"tradeData":{"amount":2,"secondaryItem":"minecraft:bucket","secondaryItemCost":null,"maxTrades":6,"xp":4,"reputationDiscount":0.125}}}
```

- `before`：没有任何生成文件，新 L3 村民没有目标报价。
- `written`：真实管理员 `/resourcefulbees generate trade beekeeper` 成功；原版 `reload()` 完成 **0** 次，新 L3 村民仍无目标报价。实际落盘定义必须含 `additional_wants: {"id":"minecraft:bucket","count":{"type":"minecraft:uniform","min":1,"max":4}}`，`gives` 无 `count`，单数 `given_item_modifier` 为 set_count 2，并保留 `max_uses:6`、`xp:4`、`reputation_discount:0.125`。
- `reloaded`：真实 `/reload` 成功，原版 `reload()` 完成 **1** 次。新村民恰有一个该 L3 报价：8–16 金玫瑰丛 + 1–4 空桶换 2 蜂脾，未使用、限 6 次，原生 FFD 报价 NBT 中经验为 4、`priceMultiplier` 为 0.125。重读前两只原实体，身份和报价 NBT 指纹不变；config 导出 SHA 与写盘帧相同。

保留 `schema:1` 和原 log 格式：恰好三条 `RB_BEEKEEPER_GENERATED_TRADE PHASE` (`before`, `written`, `reloaded`) 和唯一 `RB_BEEKEEPER_GENERATED_TRADE OBSERVED <run_id> phases=3`。新回执的 `variant` 为 `null-bucket`（见证头也同值），增加 `author_input` 存档原始 config 字节/路径/SHA；冷读核对其显式 `null`、启动期 SHA、实际生成文件和完整归档日志。`verify` 从回执识别模式，不另传 flag；旧回执不需要新字段。现场只取一个桶数量，**区间证据是落盘 JSON**，不声称测出了分布、实际交易扣费、其他空字段或 L5 报价。固定 26.3 原生 codec 红绿配套见[独立离线验收](../beekeeperGeneratedTradeNullAudit/README.md)。

### 固定输入、单编、单次运行和冷读

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = "$r\src\beekeeperGeneratedTradeSmoke"
$probe = "$v\inputs\rb-beekeeper-generated-trade-null-bucket-srg.jar"
$probeSha = 'f62ac75ba354b864ded514257e63a55355c93926ff33069eb69a95250747e523'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$pin = Get-Content -Raw -LiteralPath "$v\receipts\systems-ffd171-r65-build-pin.json" | ConvertFrom-Json
if ($pin.sha256 -ne 'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d') { throw 'Not fixed R65' }

# 只用缓存；新名称不可覆盖，旧 R63 侧车不变。
python -B "$s\test_contract.py"
python -B "$s\build-probe.py" --gradle-home "$env:USERPROFILE\.gradle" --null-bucket --compile-only
if (-not (Test-Path -LiteralPath $probe)) { python -B "$s\build-probe.py" --gradle-home "$env:USERPROFILE\.gradle" --null-bucket }
$common = @('--null-bucket', '--gradle-home', "$env:USERPROFILE\.gradle", '--scratch', "$v\run",
            '--port-jar', $pin.jar, '--expected-port-sha256', $pin.sha256, '--ffd-jar', $ffd,
            '--probe-jar', $probe, '--expected-probe-sha256', $probeSha)
python -B "$s\run-release.py" inspect @common  # INPUTS_OK_NO_LAUNCH / variant null-bucket

# 仅主窗在唯一 rb-active-instance 空闲时执行。不要加 --cover。
$receipt = 'beekeeper-generated-trade-null-ffd171-r65-01.json'
python -B "$s\run-release.py" run @common --receipt-name $receipt
python -B "$s\run-release.py" verify "$v\receipts\$receipt"
```

Java 8u202 / Forge 2859 / 官方 FFD 1.7.1 `9983436` 固定；预计 10–30 秒，沿用单槽 240 秒超时，不自重试。发布 `.json` + `.forge.log` 后确认退出才清理；失败也保全实际输入及已有生成文件和日志。

### R65 null-bucket 实测：通过

主窗用 `5d5000ea` 的侧车按上述固定 SHA 串行实跑。JVM 退出 `0`，冷读 `verify` 通过；本节只复验归档，未重跑。`work/forge-validation/receipts/beekeeper-generated-trade-null-ffd171-r65-01.json` SHA-256 `380a5c4a3e31f175cdfd631d5fbf57fc6926cab3b0ae0887fea9361edd4460f4`；同名 `.forge.log` 为 41,480 字节，SHA-256 `ff8d5ae43bf10b04a94c1d583e09596a184ab048e89b5ebed0190ee4e376b94d`。三帧与唯一 `OBSERVED 8a5d27d5-73a6-441f-98e2-bfce970ed992 phases=3` 相符。

| 实际帧 | 新村民 ID / L3 报价数 | 目标报价和命令 | 保留的旧村民 |
|---|---:|---|---|
| `before` | 0 / 21 | 无目标报价；尚无生成文件 | — |
| `written` | 1 / 21 | 生成命令成功，原版 reload 完成 0 次；仍无目标报价 | ID 0 的身份和报价 NBT 指纹不变 |
| `reloaded` | 2 / 22 | 显式 `/reload` 完成 1 次；9 株金玫瑰丛 + **1 个空桶**换 **2 个蜂脾**。未使用、限 6 次；FFD 原生 `experience=4`、`priceMultiplier=0.125` | ID 0、1 的身份和报价 NBT 指纹与各自原帧相同 |

`author_input` 保存含显式 `secondaryItemCost:null` 的原文，SHA `a486c93951d618f3796e1e3c54ebabc3e4035cec5183c48f29ee9fdfaad58259` 与启动采样相同。真实生成定义 SHA `028ff181382110a7a7301ca2ad2c22c5967d802b1a5eb83e5510a6cd073e27d0` 在 `written`、`reloaded` 相同：桶费用是 `minecraft:uniform` 1–4；`gives` 未写 `count`，产物 ×2 来自单数 `given_item_modifier`；次数、经验、折扣均与输入一致。L3/L5 标签也未变（分别 21/23 个引用）。

本次只签固定 R65 的 L3 空桶输入和一次实际报价。1–4 是落盘区间，不是采样分布；不签实际成交扣费、折扣计算、其它 `null` 输入、L5 报价、世界包遮盖或 26.3 实机重载。
