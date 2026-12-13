# 固化仓 / 蜂蜜发电机进液：R54 / R55 单槽验收

同一个独立 SRG sidecar，串行跑两个固定发布包。每档各用一个 stock Forge 1.12.2 / 2859 客户端自己的真实整合服，官版 FFD 仅用 **1.7.1 / 9983436**。复用验证根 `run/rb-active-instance`，每档用新的临时测试存档，不安装到普通游戏存档，不是专服或截屏验收。

## 主窗交接

离线编译并以缓存 `output.tsrg` / SpecialSource 1.8.3 `--live` 重映射完成；下面用的是现成 SRG JAR（**23,385 B**），不必再跑 Gradle。R54、R55 JAR 必须来自各自固定快照，不用会被覆盖的共享 `build/libs` 输出。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$repo/src/machineHoneyIntakeSmoke/run-release.py"
$common = @('--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', "$env:USERPROFILE/.gradle", '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--scratch', "$v/run", '--probe-jar', "$v/tmp/machine-honey-intake-srg/rb-machine-honey-intake-probe.jar",
    '--expected-probe-sha256', '13e792befade85faaf8cbdcf1c79a550774e0866c858f1add6b35d2a42283c8d')
$r54 = @('--release', 'r54', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r54-6d7e8c9e.jar",
    '--expected-port-sha256', '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149',
    '--receipt-name', 'machine-honey-intake-ffd171-r54-01.json')
$r55 = @('--release', 'r55', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar",
    '--expected-port-sha256', 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c',
    '--receipt-name', 'machine-honey-intake-ffd171-r55-01.json')

# 只核验输入，不申请槽、不启动 JVM：
python -B $runner @common @r54 --check-only
if ($LASTEXITCODE -ne 0) { throw 'R54 inputs failed' }
python -B $runner @common @r55 --check-only
if ($LASTEXITCODE -ne 0) { throw 'R55 inputs failed' }

# 只由主窗确认唯一槽空闲后执行。R54 完成并释放槽后才跑 R55：
python -B $runner @common @r54
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) {
    throw 'Inspect the R54 receipt and canonical slot before R55'
}
python -B $runner @common @r55
if ($LASTEXITCODE -ne 0) { throw 'Inspect the R55 receipt and canonical slot' }
```

预期回执位于 `$v/receipts`：`machine-honey-intake-ffd171-r54-01.json`、`machine-honey-intake-ffd171-r55-01.json`；各自有同名去掉 `.json` 再加 `-actions.tsv` 的原始动作表。成功应有 `passed: true`、`exit_code: 0`、`child_exit_confirmed: true`、`world_saved: true`、同一 `sha256.probe_jar` 和各自固定的 `sha256.port_jar`。JSON 将原始 TSV 哈希、关档写盘和撤回数据包的字节哈希绑定到本次运行。实际子进程超时上界 470 秒；不能见证 JVM 退出或世界保存时保留原槽，不要为下一档强行清槽。已有回执不覆盖，重跑用新的回执名。

## 验收判据（两台机器各自满足）

| 阶段 | R54 旧行为对照 | R55 候选 |
| --- | --- | --- |
| `default`：生存玩家主手水桶右击 | 拒绝，水桶不变，空罐 | 同 R54，客户端与服务端都模拟拒绝 |
| `add`：装入仅将 `minecraft:water` 追加到 `#c:honey` 的世界包，聊天发送 `/reload` | 两端仍拒绝 | 两端模拟准入，空罐不变；收到新 Tile 策略包 |
| `tagged`：再右击水桶 | 拒绝，水桶不变，空罐 | 水桶变空桶，罐内 1,000 mB 水；两端罐量与手持一致 |
| `remove`：移走世界包，再发 `/reload` | 仍拒绝，空罐 | 两端模拟拒绝，新 Tile 包仍保留 1,000 mB 水 |
| `withdrawn`：右击水桶 | 拒绝，空罐 | 拒绝，水桶不变，仍为 1,000 mB |
| `draw`：换空桶右击 | 空罐不能抽 | 空桶变水桶；服务端和玩家客户端都回到空罐 |

固化仓 `(11,65,8)` 点西面，发电机 `(5,65,8)` 点东面；夹具只放置空机和平台、安排玩家和桶，不预写进液结果。用实际客户端光线命中和 `PlayerControllerMP.processRightClickBlock` 发起右击，不直接调用生产激活；观察 Forge 服务端点击、`CommandReload` 和客户端命令成功消息。动作之后等待服务器位点（右击至少 2 tick、重载至少 8 tick）、客户端手持和两端罐量 / `FluidUtil` 模拟结果。状态改变时必须在原生处理以后得到新 `SPacketUpdateTileEntity`；不变时可复用仍匹配的包，拒绝的右击还须打开生产 GUI。最后等服务端保存、停止、客户端脱离和 JVM 退出才签收。成功 TSV 是 8 次右击、2 次重载和 1 行关档，另有绑定 nonce 的表头。R54 的 `PASS` 只表示复现旧行为，不表示它支持标签进液。

## 离线状态

离线 Java 8u202 编译、SRG 重映射、7 项 runner 契约测试均通过。两份固定 JAR 的 `--check-only` 都为 `INPUTS_READY_NOT_LAUNCHED`；把 R54 冒充 R55 会拒绝。主窗实机结果见下文。

```powershell
python -B "$repo/src/machineHoneyIntakeSmoke/test_run_release.py" -v
```

如未来确实需要重建，用已有 Forge 构建参数（含外置 `-PportWorkDir`）加 `-I "$repo/src/machineHoneyIntakeSmoke/build.init.gradle" machineHoneyIntakeSrgProbeJar`，得到 `buildDir/machine-honey-intake-probe/srg/rb-machine-honey-intake-probe.jar`。新构建若字节不同须以自己的哈希验证并重用同一份跑两档，不能沿用上面的冻结 SRG 哈希。

## 主窗 R54／R55 实测

两场都用同一份冻结 SRG 侧车、Java 8u202、Forge 2859 和官版 FFD 1.7.1。R54 确实执行两次原生命令并收到客户端成功消息，但新水桶始终不准入。R55 在默认也拒绝；首次 `/reload` 后，两块空机均收到准入为真的 Tile 更新，分别把玩家的水桶变为空桶并让客户端和服务端各看到 `1000 mB` 水。撤去数据包、第二次 `/reload` 后，两端用新快照拒绝注水但不清罐；两次原生空桶右键各取回一桶水，客户端和服务端都回到空罐。每场解析 8 次点击、2 次重载及 1 行关档；两场均保存后退出 `0`，回收唯一槽。R54 的 `PASS` 只签旧行为，R55 签修复。

| 归档 | JSON SHA-256 | 原始动作 TSV SHA-256 |
| --- | --- | --- |
| [R54 旧包回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-honey-intake-ffd171-r54-01.json) | `70ef108380510dea248c0f8197be431a68bf168dee6d42a22d045633da48393d` | `1be799c48631ac33aa40664b4a8386ecd8fa6d41e312c97d1f8ef29ea3d7a367` |
| [R55 修复回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-honey-intake-ffd171-r55-01.json) | `0813399ceb04ac5734e89434b92d50137732543dd22f81146771726690d0482f` | `196c441e98a7349baf1565b87157d018f127b2becbe5863c20ba93a6f81c4dbf` |

实际游戏侧为整合服原生客户端右键／Tile 本地通道。不外推独立专服 TCP、带液重进、第三方管道、标签 `replace` 的实机行为或 26.3 画面；后两项仍分别只有离线检查和实现对照。
