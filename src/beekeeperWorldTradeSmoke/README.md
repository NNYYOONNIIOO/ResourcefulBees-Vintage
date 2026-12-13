# 养蜂人世界交易包：一次 stock Forge 真 `/reload`

一个 Java 8u202 / Forge 14.23.5.2859 / FFD **1.7.1 (9983436)** JVM。初始基准之后做四个动作，共五帧；每帧在**同一** `WorldServer` 生成一只新养蜂人，只经已注册职业和 `EntityVillager.getRecipes(null)` 首次取价。所有新个体的本地 RNG 同 seed；探针不调用 RB 资源加载器、交易表或职业的抽取方法。每条报价的原生 `writeToTags()` 和该实体 `Offers.Recipes` 核对，保留实际支付、产出、次数、经验及完整报价 NBT。两只被保留的同一实体由世界索引和 UUID 核实，跨后续各帧复读真实报价。

| 帧 | 世界包 / 管理员命令 | 新养蜂人报价 |
|---|---|---|
| `initial` | 无包、无命令 | 默认两条：蜡、空蜂罐 |
| `edited` | 写有效目录包，不执行命令 | 与初始完全一致 |
| `applied` | 真 `/reload`，原版 reload 完成一次 | 一条：2 金玫瑰丛换 3 原版纸，7 次上限、经验 5；输入 `gives.count=1`，由单数 `given_item_modifier` 的 `set_count` 变为 3 |
| `rejected` | 只把已引用交易的 modifier 类型改为未知值，再执行 `/reload` | 仍是相同单条纸报价；须有 RB 拒绝消息，点名 `rb_trade_witness:paper` 与 modifier，原版 reload **零次**。Forge 取消命令也可能返回 1，不能单看返回值。 |
| `restored` | 完整撤掉同一目录包，再真 `/reload` | 新报价恢复默认两条，之前已经生成的默认和纸报价原样保留 |

只签这个目录包的未来抽取、坏代拒绝和撤包恢复；不是交易成交、GUI、晋升、空池、Anvil、多世界、ZIP/标签分层或 26.3 live 证据。Forge 对 trade/set JSON 的热重载是移植扩展，不等于原生 26.3 的行为。侧车不改资产、原生职业、FFD 或专服入口，也不启动客户端/端口。

## 冷验及 R61 单槽命令

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = "$r\src\beekeeperWorldTradeSmoke"
$probe = "$v\inputs\rb-beekeeper-world-trade-srg.jar"
$probeSha = '8f9a1f090f933da8738a13f6a7ed2b3b5ff34de1551f45b922a34736a43f694b'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
python -B "$s\test_contract.py"  # 14 个纯合同用例；输入是假帧，不是实机结果
python -B "$s\build-probe.py" --compile-only  # 只用现有 work/forge-validation/tmp，结束后删除中间产物
# 如最终侧包不存在才导出；不覆盖现存固定文件。无 Gradle/依赖下载。
if (-not (Test-Path -LiteralPath $probe)) { python -B "$s\build-probe.py" }

# 主窗提供冻结的 R61 归档与其独立 SHA；不要使用滚动 build/libs。
$port = $env:RB_R61_JAR
$portSha = $env:RB_R61_SHA256
$common = @('--gradle-home', "$env:USERPROFILE\.gradle", '--scratch', "$v\run",
            '--port-jar', $port, '--expected-port-sha256', $portSha, '--ffd-jar', $ffd,
            '--probe-jar', $probe, '--expected-probe-sha256', $probeSha)
$receipt = 'beekeeper-world-trade-ffd171-r61.json'
python -B "$s\run-release.py" inspect @common  # 只读，即使槽正被其他任务占用
# 仅主窗取得唯一槽后执行一次：
python -B "$s\run-release.py" run @common --receipt-name $receipt
# 冷读真实退出、完整日志及五帧；不需要保留游戏目录：
python -B "$s\run-release.py" verify "$v\receipts\$receipt"
```

`build-probe.py` 用归档 R60 **只校验签名与 SRG**，不读滚动 `main.output`；与 R60 的只读 `inspect` 返回 `SIGNATURE_REFERENCE_ONLY_NO_LAUNCH`，`run` 拒绝该已知 SHA。R61 还未实跑。侧车只依赖已缓存 API；不必用 R61 重编。一次实跑待预留约 10–30 秒（估计，类似 headless 启动已归档约 9 秒；硬超时 240 秒），无重试。

共享槽为 `$v\run\rb-active-instance`，沿用幽匿 stock runner 进程和归档原语。复用已验的养蜂人 headless 日志配置，以免 Forge 默认 layout 吃掉正文。五行 `RB_BEEKEEPER_WORLD_TRADE PHASE` 加唯一 `RB_BEEKEEPER_WORLD_TRADE OBSERVED <run_id> phases=5`，与 `beekeeper-world-trade-witness.json` 逐字段匹配。退出确认后保存 `$v\receipts\<stem>.json` 及原始同名 `.forge.log`（失败也保留），不覆盖；未确认退出或后置归档错误时不回收诊断槽。无实机通过回执时不把冷编/合同自测报告为行为验收。

## 主窗验收

R61 `caa22635` 的实际 `/reload` 五帧和冷验已通过，见[交易专项](../../docs/BEEKEEPER_WORLD_TRADES.md#主窗-stock-forge-验收)。首轮的合法实体 ID `0` 触发旧合同误拒；修改仅限 Python 合同及其反例，保留旧回执，不改侧车或成品。在同一槽用 `beekeeper-world-trade-ffd171-r61-02.json` 复跑后通过。现为 15 项合同自测；不要把离线自测计入五个实际阶段。

## 固定数量候选（R62 起）

主窗复用同一 Java 侧包及五阶段入口，候选 `run` 和 `verify` 都传 `--fixed-defaults`，否则仅用兼容历史 R61 归档的数量区间。严格档要求三帧新默认报价各为 1 蜡、1 空蜂罐；有效世界包仍应产 3 张纸，坏代仍不发布，旧报价 NBT 保留。17 项合同用例通过；R61 `-02` 常规冷读仍通过，严格档对相同旧实机归档应拒绝其空蜂罐数量 2。该拒绝是预期负对照，不改 R61 的旧回执。
