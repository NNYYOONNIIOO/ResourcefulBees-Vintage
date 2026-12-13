# R57：显式实体死亡表的单槽 SRG 回归

这是 [R55/R56 stock 探针](README.md) 的独立 `--release r57` 路径；旧 sidecar、协议、运行方法和回执不变。固定 R57 的主窗实机和冷回放已通过，见文末。**只由主窗在唯一 `run/rb-active-instance` 空闲后启动**，一个客户端、一份新平坦存档、同一个整合服，不重开世界。

## 主窗命令

使用主窗已归档的 R57 发布 JAR 及其独立核验的完整 SHA-256，不取共享构建的滚动 JAR。下列已编 sidecar 固定为 **20,995 B**，Forge 2859、Java 8u202 和官版 FFD 1.7.1 / 9983436 的预检仍有效。输入中不能含打包的煤蜂表、嵌入探针或 MCP 未重映射探针；已归档 R56 不能标成 R57。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$repo/src/beeDeathLootSmoke/run-release.py"
$port = "$v/inputs/resourcefulbees-1.12.2-r57-4f0e8c24.jar"
$portSha = '4f0e8c24c64e63d6f589869905b9baf31bba7c43bbcfd4521ccd87799bcffb4d'
$runArgs = @('--release', 'r57', '--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', "$env:USERPROFILE/.gradle", '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--scratch', "$v/run", '--port-jar', $port, '--expected-port-sha256', $portSha,
    '--probe-jar', "$v/tmp/bee-death-loot-srg-typed-v1/rb-bee-death-loot-probe.jar",
    '--expected-probe-sha256', 'a78df5323b33f0e225a36a73bc603774b87dba348c1932ba1d9f79d6a6294ff1',
    '--receipt-name', 'bee-death-loot-ffd171-r57-typed-01.json')
python -B $runner @runArgs --check-only  # 不预约槽，不启动 Java；预期 INPUTS_READY_NOT_LAUNCHED
if ($LASTEXITCODE -ne 0) { throw 'R57 typed preflight rejected' }
# 主窗持有唯一租约、确认上一 JVM 已退出且槽已回收后，才执行：
python -B $runner @runArgs
if ($LASTEXITCODE -ne 0) { throw 'Inspect R57 typed receipt and retained slot; no blind retry' }
```

## 一场验收

每个死亡行是一个独立 UUID 的成年煤蜂。生存管理员发 `/resourcefulbees generate loot` 和原生 `/reload` 聊天包；每次攻击都走客户端 `PlayerControllerMP.attackEntity`，不直接伤害、调用生产 reload/loot 方法或伪造掉落。两份计数分别来自真实 Forge `LivingDropsEvent`（0 抢夺）和之后的世界 `EntityItem`；同一行必须相等。除 `dry` 外都在死前、死亡事件中实际观察到有蜜。

| 真实服务器步骤 | 煤蜂死亡时的预期花粉（捕获／落地） |
| --- | --- |
| `default`，然后真生成；`before_reload` | 两次均 `0/0` |
| `enable` 原生重载后，`dry`、`wet` | `0/0`、`1–10`（各自两份计数相等） |
| `install_entity_empty`：世界 ZIP 的 `{"type":"minecraft:entity","pools":[]}` 抢占仍在磁盘的 config 出口 | `entity_empty`: `0/0` |
| `remove_entity_empty`：撤走世界 ZIP 后重载 | `lower_restored`: `1–10` |
| `install_alias_empty`：世界 ZIP 改用 `{"type":"entity","pools":[]}` | `alias_empty`: `0/0` |
| `install_typed_active`：同一世界 ZIP 的煤蜂表是实际出口原字节，只加 `"type":"minecraft:entity"`；移走 config 原件后重载 | `typed_active`: `1–10`，无低表可回退 |
| `install_bad_type`：换成 `{"type":"minecraft:block","pools":[]}`；仍无 config 煤蜂表 | `reject_retained`: `1–10`，此时磁盘没有有效的煤蜂花粉表，只能来自上次成功发布的快照 |

错类型必须同时见证：同一玩家无参数 `CommandReload` 的 Forge 事件最终确实被取消；客户端收到明确指向试验世界 ZIP 煤蜂键的 RB 保留资源反馈；没有原生成功 ACK。成功重载则要求真正的 `commands.reload.success` 和未取消事件。命令都在事件后等待至少 8 tick（生成是 2 tick）；事件取消位在派发完成后读，不依赖两个 `LOWEST` 监听器的注册顺序。世界 ZIP 只含 `pack.mcmeta` 和单一煤蜂键，其 SHA 在命令和死亡两端核对；探针不读生产快照以认定胜出。没有证明随机序列、突变配方 NBT、掉落分布或其它实体，也不改变默认掉落。

## 回执、冷却与离线证据

- 预期 7 条命令、9 条死亡、1 条保存/停止/客户端脱离；回执 `probe: rb-bee-death-loot-typed-v1`，`passed: true`、`child_exit_confirmed: true`、`exit_code: 0`、`world_saved: true`。`install_bad_type` 是唯一 `command_canceled: true`；`reject_retained` 的 `world_pack` 是**磁盘所见** `bad-type`，不是正在执行的表。
- `receipts/bee-death-loot-ffd171-r57-typed-01.json` 绑定 `-actions.tsv`、原始 `-coal-table.json`、四份原样 `-entity-empty.zip` / `-alias-empty.zip` / `-typed-active.zip` / `-bad-type.zip`、输入 JAR 和写盘 SHA。所有名字先查存在，发布不覆盖；重试用新后缀。成功确认 JVM 退出和证据发布后才自动回收。R57 实跑若失败保留当前槽（含完整客户端日志和残留 ZIP），主窗核对退出/诊断后按共享安全流程处理，不能强清或并跑。
- 已跑 10 项离线契约：拒绝伪造取消/ACK、错位或缺失 ZIP/SHA、空表掉花粉、恢复阶段零花粉、丢快照、意外存留低表、篡改/额外 ZIP 字段、证据重名、用旧探针走 R57。现有 R55、R56 实物 `--check-only` 通过，按原始 TSV/表 SHA 回放，两份历史 JSON 的 `observations` 均逐项相同；真实 R56 误标 R57 被拒。固定 R57 发布物亦通过 `--check-only`。
- `work/forge-validation/tmp/bee-death-loot-r57-offline/build-probe.log`：Java 8u202 + 现有映射缓存 + SpecialSource 1.8.3 `--live`；MCP→SRG SHA `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3`。`tmp/bee-death-loot-r57-contract/unittest.log` 及该目录的预检日志为离线输出，不是实机回执。

如需离线复建（不会运行 Gradle 或占槽）：

```powershell
python -B "$repo/src/beeDeathLootSmoke/test_run_release.py" -v
python -B "$repo/src/beeDeathLootSmoke/build-probe.py" --java-home 'C:/Program Files/Java/jdk1.8.0_202' `
    --gradle-home "$env:USERPROFILE/.gradle" --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" `
    --out-dir "$v/tmp/bee-death-loot-srg-typed-rebuild"
```

## 主窗实测与冷回放

固定 R57 与上述侧车用 Forge 2859 / Java 8u202 / 官方 FFD 1.7.1 一场 stock 客户端实测。真实九次死亡按 `default / before_reload / dry / wet / entity_empty / lower_restored / alias_empty / typed_active / reject_retained` 顺序，捕获与实际落地均为 **`0 / 0 / 0 / 6 / 0 / 8 / 0 / 7 / 7`**；数量是当次随机值，不是固定掉落量。错类型的真正 `/reload` 被取消，客户端收到拒绝，磁盘没有低层表时仍产花粉。已保存 `level.dat` 和区域文件、确认正常停服离开世界和实际 JVM 退出 `0`，唯一槽已回收。

[回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-death-loot-ffd171-r57-typed-01.json) SHA-256 `200041084f5f4e0a873ad1c97d8212c633d7691f12496531f5a1eb33324cc048`。主窗另外从归档 TSV、出口 JSON 和四份实际 ZIP 检查 SHA 与形状并冷回放，所得完整 `observations` 与回执一致；TSV SHA-256 `3d6fcd1eb325315a1aa3e2095747ca26e1499e4ff121c8ec22b36f12c79e1d53`。只签本矩阵，不外推所有 modern loot codec、突变 NBT 或其它蜂种。
