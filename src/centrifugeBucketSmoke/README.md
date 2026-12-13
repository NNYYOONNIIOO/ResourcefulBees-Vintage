# 离心机空桶 / 管道：Forge 2859 单槽探针

这个 sidecar 不修改生产类，也不重跑蜂蜜湿判。一个 1.12.2 stock Forge 客户端 + 整合服、一个新测试世界、三场景；只使用验证根 `run/rb-active-instance`。官版 FFD 1.7.1 固定为 `9983436`。没有现代客户端或截图结论。

## 主窗可直接运行

SRG 已由缓存 Java 8u202、Forge 2859 MCP 依赖和已有 `output.tsrg` / SpecialSource 1.8.3 `--live` 离线生成；**不需要等另一个 Gradle 合批**。下面锁定已复核的 R54 文件和 13,253 字节 sidecar（SHA-256 `f8b371845dbfb0406ac18321376952ab218ddd1fb04b9344f393e412552b66e3`）。若共享 `libs` 路径已被后续构建替换，换用主窗保存的原 R54；不要只重算新文件的哈希来冒认 R54。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$argsRun = @('--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', "$env:USERPROFILE/.gradle", '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--scratch', "$v/run", '--probe-jar', "$v/tmp/centrifuge-bucket-srg-static/rb-centrifuge-bucket-probe.jar")
$r54 = @('--port-jar', "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar",
    '--expected-port-sha256', '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149',
    '--expect', 'candidate', '--receipt-name', 'centrifuge-bucket-ffd171-r54.json')
python -B "$repo/src/centrifugeBucketSmoke/run-release.py" @argsRun @r54 --check-only
# 下一行只由主窗口在共享槽空闲时执行：
python -B "$repo/src/centrifugeBucketSmoke/run-release.py" @argsRun @r54
```

有已保留的未修复 SRG 发布包时，可在上述进程完成回执并释放槽之后，用同一个 probe、固定旧包 SHA、独立 receipt 名和 `--expect legacy` 再跑一次。不要在同一个 slot 同时启动两个游戏。想重建 sidecar 时，在主窗已有参数上增加 `-I "$repo/src/centrifugeBucketSmoke/build.init.gradle" centrifugeBucketSrgProbeJar`；产物为 `$v/port-build/build/centrifuge-bucket-probe/srg/rb-centrifuge-bucket-probe.jar`，无需另建实例或重打 R54。

`--check-only` 不取槽，成功只表示工件匹配、不是客户端通过。runner 复用仓内的 stock cache/native 组织器和私有桌面，使用一个运行 nonce，校验 Forge/FFD/SRG 及预先锁定的生产哈希。只有 JVM 的退出见证、匹配的三条动作及世界写盘才可通过；回执和 TSV 写到验证根 `receipts`，随后才回收本次槽。不能确认退出时保留原槽。

## 本次量测和明确边界

Fixture 通过正常 tile NBT 加载器预置真实空机的活罐；**不声称自然加工这三组起始量**。生存玩家主手空桶分别命中真实西面、东面。夹具调用原生 `PlayerControllerMP.processRightClickBlock`，不自行造网络包、不直接调用 `onBlockActivated` 或转移辅助方法代替右击。记录服务器 Forge 接收的确切空桶点击；在后续世界 tick 读取服务器真实余量和手持桶能力，再等待玩家客户端同步同一物品。管道行是实际两侧 Forge 方块能力之间的 `FluidUtil`，不是第三方管道或只测模拟。

| 行 | R54 应有结果 | 旧实现预期 |
| --- | --- | --- |
| `mixed`：普通 100 / 彩虹 1000 | 一个 `rainbow_honey_bucket`（1000 mB），活罐 100 / 0 | 原空桶，100 / 1000 不变 |
| `split`：普通 500 / 普通 500 | 原空桶，500 / 500 不变 | 一个 `honey_bucket`（1000 mB），0 / 0 |
| `pipe`：普通 500 / 1500 → 空储蜜罐 | 离心机模拟、实插均拒绝；模拟抽移 1000 不扣液；实移后源 0 / 1000、目标 1000 | 相同，保留无类型旧能力跨同种罐的兼容性 |

离线已通过 Java 编译、独立 SRG 重映射、R54 工件前检和下列 8 项 runner 契约测试。主窗实机结果见本页末节。

```powershell
python -B "$repo/src/centrifugeBucketSmoke/test_run_release.py" -v
```

## 不用 sidecar 的最短替代

仅在现有单槽的测试存档，选择可覆盖的相邻空位。站在两台机器之间，使用主手空桶，非潜行生存模式。以下可顺序输入游戏作弊台（不是启动脚本）：

```mcfunction
/setblock 11 65 8 resourcefulbees:centrifuge 0 replace {fluids:{tank0:{FluidName:"resourcefulbees_honey",Amount:100},tank1:{FluidName:"resourcefulbees_rainbow_honey",Amount:1000}}}
/setblock 5 65 8 resourcefulbees:centrifuge 0 replace {fluids:{tank0:{FluidName:"resourcefulbees_honey",Amount:500},tank1:{FluidName:"resourcefulbees_honey",Amount:500}}}
```

给一个空桶并点第一台，然后在已清空主手后重新给一个空桶点第二台。分别记录手持物和界面罐量；也可用 `/testforblock 11 65 8 resourcefulbees:centrifuge -1 {fluids:{tank0:{FluidName:"resourcefulbees_honey",Amount:100},tank1:{Empty:""}}}` 及类似的两罐 500 mB NBT 命令核对。手工做完两次也不等于通过第三行（管道）。

## R50 / R54 主窗发布包实测

同一个独立 SRG 探针 `f8b371845dbfb0406ac18321376952ab218ddd1fb04b9344f393e412552b66e3`，Forge 2859 与 FFD 1.7.1。两轮进程均退出 `0`，保存并归档 TSV 后回收唯一槽，主窗逐字节核对 TSV SHA-256、重新验证动作及结果。R54 取后罐彩虹蜜并保留 100 mB 前罐；两罐各 500 mB 时不合桶。R50 两案正好失败在相反判据。对外能力在两个包中均保留：离心机拒绝注入，模拟不扣液，实际向储蜜罐转移同种 1,000 mB。输入通过原版客户端方块右击路径，FFD／Forge 玩家和客户端手持物同步对照通过；起始罐量由生产 NBT 加载，不计自然加工或第三方管道。

| 发布包 | 归档回执 | SHA-256 |
| --- | --- | --- |
| R50 对照 | `centrifuge-bucket-ffd171-r50-control.json` | `1745b3d75da027c432a1c9e59ac9bb043062a4cf45dbf3395f609ba79720ca31` |
| R54 修复 | `centrifuge-bucket-ffd171-r54-01.json` | `cfdf64d878237d6bb5195c6681938256cd13aa71452e8fb42dd3789d4e894071` |
