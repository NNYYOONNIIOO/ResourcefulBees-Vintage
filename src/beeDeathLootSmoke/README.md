# 煤炭蜜蜂死亡花粉：Forge 单槽 R55 / R56

同一份独立 SRG sidecar，分别用 stock Forge 1.12.2 / 2859、Java 8u202、官版 FFD **1.7.1 / 9983436**。每档启一个真实客户端自己的整合服（非专服）；R56 的全部阶段在**同一存档、同一服务器**内，不靠重开激活。只复用验证根 `run/rb-active-instance`，不写普通客户端、系统临时目录或缓存输入。

## 现成工件：不需要 Gradle

| 输入 | SHA-256 |
| --- | --- |
| R55 `resourcefulbees-1.12.2-r55-eebd8ae0.jar`（默认空对照） | `eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c` |
| Forge `forge-installer.jar` | `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76` |
| FFD `farmers-future-delight-1637097-9983436.jar` | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |
| `rb-bee-death-loot-probe.jar`（16,066 B） | `b4764a69e1858b78673edaa60099e87ae99e5847154014fb6b432fbedd662d7f` |
| R56 `resourcefulbees-1.12.2-r56-673a1d6c.jar`（候选，5,109,362 B） | `673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b` |

### 主窗：可先跑 R55（只做默认空对照）

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$repo/src/beeDeathLootSmoke/run-release.py"
$common = @('--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', "$env:USERPROFILE/.gradle", '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--scratch', "$v/run", '--probe-jar', "$v/tmp/bee-death-loot-srg-v1/rb-bee-death-loot-probe.jar",
    '--expected-probe-sha256', 'b4764a69e1858b78673edaa60099e87ae99e5847154014fb6b432fbedd662d7f')
$r55 = @('--release', 'r55', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar",
    '--expected-port-sha256', 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c',
    '--receipt-name', 'bee-death-loot-ffd171-r55-01.json')
python -B $runner @common @r55 --check-only
if ($LASTEXITCODE -ne 0) { throw 'R55 input pin failed' }
# 只由主窗确认唯一槽空闲后执行：
python -B $runner @common @r55
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) {
    throw 'Inspect the R55 receipt and slot before R56'
}
```

### 主窗：续跑已固定的 R56（同一 sidecar）

复用上段 PowerShell 的 `$runner`、`$common` 和 `$v`；输入为归档快照，不取共享构建输出。`--check-only` 不预约槽，也不启动 Java；它拒绝错误发布角色、未重映射探针及已打包煤蜂表的发布物。

```powershell
$r56 = @('--release', 'r56', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar",
    '--expected-port-sha256', '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b',
    '--receipt-name', 'bee-death-loot-ffd171-r56-01.json')
python -B $runner @common @r56 --check-only
if ($LASTEXITCODE -ne 0) { throw 'R56 input pin failed' }
# 不与 R55 或其它探针同时运行。
python -B $runner @common @r56
if ($LASTEXITCODE -ne 0) { throw 'Inspect R56 receipt and slot' }
```

## 动作与判据

| 阶段（R55 仅第一行；R56 全部） | 真动作 / 观察 |
| --- | --- |
| `default` | 尚无 config 表。有蜜煤蜂实际死亡，捕获与世界花粉均为 **0**。 |
| `generate` | 生存管理员通过客户端聊天执行 `/resourcefulbees generate loot`。有对应 `CommandEvent`、客户端成功反馈、真实生成的煤蜂表。 |
| `before_reload` | 表已生成但尚未 `/reload`，另一只有蜜煤蜂仍为 **0**。 |
| `enable` | 聊天真的发送 `/reload`，等待服务器命令事件、客户端成功回复和至少 8 个服务端 tick。 |
| `dry` / `wet` | 无蜜 **0**；有蜜 **1–10**，Forge 死亡捕获和真正进入世界的 `resourcefulbees:pollen` 数量相同。 |
| `withdraw` / `restored` | 只移走本次生成的 `coal_bee.json`（其它表不动），再次原生 `/reload`；新的有蜜煤蜂恢复 **0**。 |

夹具仅在新平坦存档用注册实体工厂生成成年煤蜂、通过现有 NBT 读入 `HasNectar` 初始值、禁 AI、设 1 HP，并给生存玩家无附魔铁剑。等待客户端追踪同一 UUID 后，通过 `PlayerControllerMP.attackEntity` 发送原生攻击；不以测试直接伤害、调用生产掉落方法、伪造死亡事件或生成花粉代替。记录同一目标 UUID 的 Forge `LivingDeathEvent`、无抢夺 `LivingDropsEvent`、`doMobLoot`、死前与死亡时花蜜位、服务端位点和实际落地物；观察位点距死亡至少 3 tick。每次计数后才从试验区清走见证过的花粉，避免污染后续样本。此处不测自然授粉、屏幕/按键实体命中、Mutation NBT、分布频率、其它蜂种或世界包覆盖矩阵。

生产机理：原生命令生成的现代式表先落到 Forge 配置树，R56 `/reload` 发布新的服务端表索引；它不会改 1.12 原生战利品路径，也不是把一份表默认打包。候选验证真实原生死亡走 `dropFewItems` 的结果，不读内部快照来推断掉落。候选的撤回表从脚本槽内的 `config/resourcefulbees/resources/data/resourcefulbees/loot_table/entities/coal_bee.json` 移走，不删除源仓内容。

### 预期回执和清理

- `$v/receipts/bee-death-loot-ffd171-r55-01.json` 及 `-actions.tsv`：一次死亡、一次关档，无 `-coal-table.json`。
- `$v/receipts/bee-death-loot-ffd171-r56-01.json` 及 `-actions.tsv`、`-coal-table.json`：五次死亡、三个命令、一次关档。三个命令的表 SHA 与撤回原件一致；JSON 绑定 TSV、导出表 SHA、输入 JAR SHA、世界写盘指纹和 nonce。
- 成功均应有 `passed: true`、`child_exit_confirmed: true`、`exit_code: 0`、`world_saved: true`。先等服务端保存并停止、客户端脱离和 JVM 退出，再用不覆盖的同卷发布写回执。没保存见证、没确认退出或没发布回执时保留槽；不得为了续跑强清。任何已有 JSON/TSV/表同名都拒绝，重跑换 `--receipt-name`。

## 当前离线验证 / 可复建

Java 8u202 + 缓存 Forge MCP + SpecialSource 1.8.3 `--live` 编译、SRG 重映射、7 项解析/拒绝契约、真实 R55 和 R56 `--check-only` 均为 `INPUTS_READY_NOT_LAUNCHED`；把真实 R55 标为 R56 被拒绝。离线编译未运行游戏或 Gradle；主窗实机见下节。

```powershell
python -B "$repo/src/beeDeathLootSmoke/test_run_release.py" -v
# 非必要：如需重建，指定验证根 tmp 下新的专属子目录（只用现有缓存）。
python -B "$repo/src/beeDeathLootSmoke/build-probe.py" --java-home 'C:/Program Files/Java/jdk1.8.0_202' `
    --gradle-home "$env:USERPROFILE/.gradle" --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" `
    --out-dir "$v/tmp/bee-death-loot-srg-rebuild"
```

## 主窗 R55／R56 实测

同一个 SRG 侧车、固定 8u202／Forge 2859／官方 FFD 1.7.1。R55 默认有蜜煤蜂实死无花粉；R56 五次原生客户端攻击的死亡数量（Forge 捕获／世界落地）依次为 **`0/0 → 0/0 → 0/0 → 1/1 → 0/0`**：分别是干净默认、只生成未重载、已启用的无蜜蜂、已启用的有蜜蜂、撤回重载后的有蜜蜂。生成命令写出 30 份表；同一场里通过两次正常 `/reload` 生效／撤回煤蜂表，没有重建世界。两场各保存并确认 JVM 退出 `0` 后回收唯一槽。`1` 是这个真实样本，不是固定掉落量或概率分布证明。

| 归档 | 回执 JSON SHA-256 | 原始动作 TSV SHA-256 |
| --- | --- | --- |
| [R55 默认对照](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-death-loot-ffd171-r55-01.json) | `088e721cc49f70aa753591758e63f8204d1524e4702f581d3274ee651fe4fa72` | `f80c6ee41de99909b09c5a18794e03abb1f173ac277d34488b1127e1cca4cfab` |
| [R56 生效／撤回](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-death-loot-ffd171-r56-01.json) | `09f7bb7989e165f3932a67367da7d635e467249a0dd4b9d1d330da7ab456bc61` | `6116bc98248fb4a7411bb4c3a87a999504d1a52cab5f9c03d0f84a8acdef32dc` |

R56 实际导出并撤回的[煤蜂表](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-death-loot-ffd171-r56-01-coal-table.json) SHA-256 `ba1e9bacf6cf05888619cc13cf29b33bfdfb9a233a20364b1ad63b7578e7be45`。R55 只做默认空对照，没有执行生成命令；其重载后仍为空的红证据来自 [mapped JUnit](../../docs/BEE_DEATH_LOOT_OPT_IN.md)。本实机不签突变配方 NBT、别的蜂种、世界包优先级、原生显式表或通用 26.3 战利品解释器。
