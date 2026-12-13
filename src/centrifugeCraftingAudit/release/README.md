# R58 入门离心机：原生工作台取出见证

此侧车只用一次 stock Forge 2859 / Java 8u202 客户端、一个新整合世界和同一个原版工作台窗。只读取原有 stock 启动与单槽工具；不改 `recipeBookSmoke`、其他探针、Gradle 或生产资源。侧车不提供候选配方；实机使用主窗归档的 R58 发布包。

| 顺序 | 真实工作台输入 | 必须选中的实际配方 | 合成动作与结果 |
|---|---|---|---|
| `missing_iron` | FFD 普通蜜脾入门布局，缺左上铁锭 | 无 | 双端结果空，不点击 |
| `ffd_comb` | 完整入门布局，`farmers_future_delight:honeycomb` | `resourcefulbees:crafting/basic_centrifuge` | 原生 SWAP 到热栏 0，1 台 |
| `rb_coal_comb` | 完整入门布局，`resourcefulbees:coal_honeycomb` | 同一入门配方 | 原生 SWAP 到热栏 1，1 台 |
| `classic` | 高成本布局，FFD 蜜脾块 | `resourcefulbees:centrifuge` | 原生 SWAP 到热栏 2，1 台 |

服务端只程序化打开原生工作台和放入每格一件材料；**不注册测试配方、不填产物或调用服务端 `slotClick` / `onTake`**。确认真实客户端 `GuiCrafting` 窗号、输入九格与结果槽同步后，从 `PlayerControllerMP.windowClick` 发送原生窗动作（不是物理按键/鼠标）。服务端须收到同一 `EntityPlayerMP` 和同一 `craftMatrix` 的 `ItemCraftedEvent`，随后双端验证产物在各自热栏格、九格材料及结果槽均空。最后累计 3 台；验证是制作路径，不用相同产物冒充选中了正确配方。没有截图、不覆盖配方书解锁或独立服务器。

## 冻结成品与离线核验

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$smoke = "$repo/src/centrifugeCraftingAudit/release"
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$probe = "$v/centrifuge-crafting-audit/release-srg-r1/rb-centrifuge-crafting-probe.jar"
$probeSha = '69c0f4afc21239d7b5a0b0d02db829c8f0805861e7d8b1d408b0405888124eb3'
python -B "$smoke/test_release_contract.py" -v
# 已有以上冻结侧车；只有需要重编时才用新的专项输出目录：
python -B "$smoke/build-probe.py" --java-home $jdk --gradle-home "$env:USERPROFILE/.gradle" `
  --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --out-dir "$v/centrifuge-crafting-audit/release-srg-rebuild"
```

8 项纯合约测试通过。Java 8u202 / SpecialSource 1.8.3 离线导出成功；`javap` 核实 SRG `func_187098_a`（点击）、`func_192413_b`（实选配方）、`func_193055_i`（结果槽使用的配方）及原生 crafting event。用固定 R56 成品做 `--preflight-only` 阴性，报 `basic_centrifuge.json: expected exactly one entry, found 0`，退出 1，未留槽。没有把离线状态当实机结果。

## 主窗：R58 成品冻结后运行一次

`$r58Port`、`$r58Sha` 由主窗设成实际重混淆发布 JAR 绝对路径和其独立冻结的小写 SHA-256。探针与生产包保持分离：

```powershell
$common = @('--java', "$jdk/bin/java.exe", '--gradle-home', "$env:USERPROFILE/.gradle",
  '--installer', "$v/inputs/forge-installer.jar",
  '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
  '--probe-jar', $probe, '--expected-probe-sha256', $probeSha,
  '--port-jar', $r58Port, '--expected-port-sha256', $r58Sha)
python -B "$smoke/run-release.py" @common --preflight-only
# 预检必须退出 0，且上一场已经释放唯一槽，才执行：
python -B "$smoke/run-release.py" @common --receipt-name centrifuge-crafting-r58.json
```

预检只核对发行/探针指纹、官版 FFD **1.7.1 / 9983436**、Forge 工件和实际入包的新旧配方，不占槽。实机才租用 `work/forge-validation/run/rb-active-instance`，不联网、不另开目录；`tmp` 和 `home` 在槽内。`receipts/centrifuge-crafting-r58.json` 和同名 `-actions.tsv` 不覆盖旧结果，回执绑定输入/原始 TSV SHA-256、关档见证、Anvil 文件及私有 JVM 退出码。验收为 `passed=true`、`world_saved=true`、`child_exit_confirmed=true`、`exit_code=0`，同一窗四条 `before`、三条 `take`；成功发表回执后清槽。若已启动但失败则保留原槽，不在 JVM 未确认退出时清它。

## 主窗 R58 实测与冷读

使用[冻结 R58](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r58-50ff5309.jar)（SHA-256 `50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7`），8 项侧车合约和成品预检通过。同一真实工作台窗的缺铁阴性无产物；FFD 蜜脾及资源蜂煤蜜脾均实选入门配方，高成本布局仍实选旧配方。三次原生窗动作各收到一次服务端制作事件；每次给一台，双端剩余材料均为 0，最后三台分别在热栏 0、1、2。退出码 `0`，已读回写出的 `level.dat` 和至少一份已填充的 Anvil region 的哈希，唯一槽已回收；未用第二 JVM 重开工作台。

- [JSON 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/centrifuge-crafting-r58.json) SHA-256 `6e75d6e978285b6af83c4014dad30bd006577f43fcb5be79920a656cb017c6c2`。
- [原始动作 TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/centrifuge-crafting-r58-actions.tsv) SHA-256 `76754d85bd90111f440d5ae74c72ef9fbab5fe56706e354a12a0f368d43d28a7`；主窗从磁盘重跑 `contract.parse_trace`，四个 `before`、三个 `take` 与回执及三份已冻结 JAR 哈希相符。
