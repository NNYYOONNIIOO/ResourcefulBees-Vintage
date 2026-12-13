# Forge 1.12.2：R68 回归和 R69 八板块同槽验收

目标固定为 Forge `14.23.5.2859`／Java `1.8.0_202`／官方 Farmer’s Future Delight `1.7.1`（CurseForge `9983436`）。发布侧不含 FFD 或探针，不新增或回移 26.3 的原版内容。八位代理直接在同一仓分切片提交，主窗构建、串联同一世界及复核原始证据。

## 已签成品与运行

- 生产输入 `5ad461fc`；统一探针 `72838913`。[成品 JAR](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r69-0dbf98c6.jar) SHA-256 `0dbf98c624458dfa62c2abb37ff3e429b64245c6b2c80dbe9694e2d11d1b4b8b`；[SRG 侧车](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-r69-systems-0c854a51-srg.jar) SHA-256 `0c854a5177428d33aaf283a8757456230bec41993a44a979a4940552dcfd5d53`。只有前者是给玩家用的文件。
- [构建 pin 与逐文件清单](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r69-build-pin.json) SHA-256 `13b5ee31f06e2e89b1183ef525daae14119dbdc40740cb484ea02c808c44b3f2`。`cleanTest build reobfJar verifyFfdMapping`：834 JUnit 项，**832 通过**，2 个 Windows 路径条件用例跳过，0 失败；另有 98 项通用工具和 7 项合批回执测试通过。与冻结 R68 比逐字节仅改 30 个类，未变更任何纹理、模型、语言或数据文件；原模组资产和创造栏文字不变。
- [一次 stock Forge 客户端 `-01`](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r69-01.json) SHA-256 `36edfab3e1cdb16f0e538f6e00bf86afb59d6367fcf5d5a3249efac1460511c0`，`PASS` 且独立冷读 **`PASS_REPLAY`**；[原始 JSON](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r69-01-trace.json) `ea1e7da2709f520e8cc034ac528d699efd4bc6f68cbb1cbfdc3d81eb9c838e43`，[1024×768 原帧](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r69-01-frame.png) `0474d14a3b64ea3ead5cfa2b1f8c06cec3216a2f9a912f400402d11062c5f77d`。同一世界 `42→102` tick、两次原生 `/reload`，JVM 退出 `0`，对照文件不变，确认写出 `level.dat` 和真实 `.mca` 后收回唯一实例。

### R68 确认项

- **蜡木解锁：** 五次原生生存拾取，每次都记录真实背包栈和实际注册的库存谓词。显式空 `#c:wax` 下的蜂蜡、替换后的蜂蜡、普通煤、只属于另一个 `minecraft:wax` 的木棍均未解锁；加入活标签的木炭 `minecraft:coal@1` 才解锁，服务端进度与客户端配方书一致。没有在重载时补发配方。13 条同族解锁和精确蜂蜡的蜡块配方由[回归](../../docs/ADVANCEMENT_PARITY_R68.md)覆盖；真实拾取的目标是蜡木板。原 R68 的 `-01..-04` 保留失败回执，不改名、不计通过。
- **固化仓：** 目录包定义嵌套流体交集。三仓均灌 375 mB，只有虹彩（Rainbow）支路在第 `+3` 刻扣到 125 mB 并产 2 个 FFD 蜂蜜块，另两仓不动；观察至 `+60`。
- **渲染：** `glow`、`2`、`GLOW`、无字段同时在真实客户端世界跟踪并经 `RenderResourcefulBee` 绘制。主窗复看固定午夜原帧：从左到右 `none`、`control`、`ordinal`、`lower`，后三者有亮洋红叠层，无字段的蜂仍为暗色。独立窗口阈值检查分别找到 `0 / 1340 / 1358 / 1728` 个亮洋红像素；不是固定 26.3 的逐像素比较。

### R69 八个原生切片

| 板块 | 生产提交、原生取证范围 |
| --- | --- |
| [流蜜蜂箱](../../docs/R69_FLOW_HIVE.md)和[客户端输出](../../docs/R69_FLOW_HIVE_DISPLAY.md) | `29c3ed23` / `5ad461fc`：FFD 蜂和煤蜂用预置在释放边界的住蜂数据，真实 tile tick 先产 375→750 mB amber，暂存 gold 不提前生效；同 ID 重载后不混入 amber，也不误回退到可兼容的后选配方。排空才产 431 mB gold；tile NBT 和客户端发布表都保留精确的 `TAG_Long` 值 `9007199254740993`。 |
| [离心机](../../docs/R69_CENTRIFUGE.md) | `6640e081`：四台原生手摇机，木棍和木炭各产砖、普通煤不匹配、另一台用黏土球产纸但无误导展示条目。有效声明仅列木炭 `meta 1`，这里检查的是服务端发布表而非 JEI 窗口。 |
| [蜂蜜发电](../../docs/R69_GENERATOR.md) | `10efdd6b`：两个实际侧向灌入的发电机，一刻普通蜂蜜余 `16 mB / 460 RF`、彩虹蜜仍走原默认 `20 mB / 125 RF`。只接受空的非严格组件过滤，不把未知约束抹掉。 |
| [物流信使](../../docs/R69_COURIER.md) | `02417e22`：已带货无指派的原生蜂，`NONE` 和宽松黑名单各经过四次真实五刻调度均拒绝；只改成染料白名单后在 `+41` 首轮指派，保存的七份带 NBT 的染料完全不变。未测飞行交货。 |
| [自定义蜂光环](../../docs/R69_TRAITS.md) | `8eb6a3eb`：数字 `2` 与 `HEALING` 的同默认值效果合并，`+3` 刻实际原生脉冲把 Forge 测试目标从 6 治疗到 12 HP，不把重复的 2 HP 再加一次。 |
| [突变花粉](../../docs/R69_MUTATION.md) | `9c417484`：两次 `/reload` 均发布精确配方，真实花粉 NBT 和物品颜色入口均为 `#112233 / #FF66FF`。未运行自然突变或渲染其纹理。 |
| [养蜂人](../../docs/R69_BEEKEEPER.md) | `c1a72c5b`：第一只的两份纸报价使用一次；修改文件后、重载前新村民仍报两份；真正重载后才对新村民报一份。初始村民报价 NBT 散列不变。不等同 GUI 人工成交或独立冷开。 |
| [生成候选](../../docs/R69_WORLDGEN.md) | `be70df50`：主动放置下界岩和岩浆对照、真 Forge `CheckSpawn`，同一金蜂候选仅在岩浆正下方拒绝，旁边岩浆的下界岩允许，刷怪笼支路不变。现场已恢复且未插入实体；**不是**自然地形或野蜂普查。 |

这里的冷读是**回执**重验，不是第二个 JVM 重开 R69 存档。没有装 JEI、未启动标准 TCP 专服、未作真人野蜂观察、没有被误算为完整 1:1。支持的配方组件范围和引擎限制见专项附录；不用修饰性显示或假的 26.3 原版注册物填缺。

## 原机复验（优先只读）

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
Set-Location -LiteralPath $repo
$pin = Get-Content -LiteralPath "$v/receipts/systems-ffd171-r69-build-pin.json" -Raw | ConvertFrom-Json
python -B -X utf8 "$repo/src/r68DataSmoke/run-release.py" verify `
  "$v/receipts/data-client-ffd171-r69-01.json" --systems --port-sha256 $pin.port.sha256 --probe-sha256 $pin.probe.sha256
```

要重新构建时，使用原有 `port-build`、`project-cache`、`tmp`，不另建实例、不用系统临时目录；如果运行槽不空，不继续。复跑历史成品请用上面的固定 SHA，不要用后续生产包冒充。实跑需要新回执名；运行结束只保留回执和原帧。

```powershell
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = "-XX:-UsePerfData -Djava.io.tmpdir=$v/tmp"
.\gradlew.bat --offline --no-daemon '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  "-Drb.pinnedMaven=$v/inputs/maven" --project-cache-dir "$v/project-cache" "-PportWorkDir=$v/port-build" `
  -I "$v/use-verified-ffd.init.gradle" -I "$repo/src/r68DataSmoke/build.init.gradle" cleanTest build reobfJar verifyFfdMapping r68DataSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
python -B -X utf8 "$repo/src/r68DataSmoke/run-release.py" run --systems `
  --port-jar $pin.port.path --port-sha256 $pin.port.sha256 --probe-jar $pin.probe.path --probe-sha256 $pin.probe.sha256 `
  --receipt-name 'data-client-ffd171-r69-next.json'
```

## R70：同一原生 Anvil 存档跨 JVM 重开

冻结 R69 的发布成品不变，只重建[冷读侧车](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-r70-anvil-e7bca20e-srg.jar)（`e7bca20edad4f8a2bf7ad65f3102320b84f18c7a6171a52e3f93bcda1258ae64`）。侧车用同一 R69 缓存 `r68DataSrgProbeJar -x compileJava -x processResources` 构建，并用同一官方 FFD 1.7.1。未重建或重签生产包；11 项回执契约测试通过，旧 R69 回执仍可重放。

[最终回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r70-01.json) `45df82ed17c552d62fae7bbe0fab959b1ad3c713026fc25faa728280be61239a`：`PASS` / `PASS_REPLAY`，写入 JVM `23372`、读取 JVM `23908`，均退出 `0`。同一个 profile、启动参数和存档目录串行复用：先存盘关进程，记录 `level.dat`、目标 `region/r.-3.1.mca` 和该玩家进度 JSON 的哈希；冷客户端在打开世界前重新计算并逐一比较，不新建世界、不执行 `/reload`、不补写待查的方块、实体或玩家数据。

- [写入证词](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r70-01-trace.json) `00d60fde8542d696f5f74c8c5a17f090d34ab1ae7bf77d125bfb78413c90b746` 在世界刻 `117` 结束。[冷读证词](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r70-01-cold.json) `58c83d6258bebc96429e2a4ab89d9f6d72751ebb8ec50381e9aa2fffdcfa6106` 在刻 `177` 观察。
- 原生流蜜蜂箱 `(-1357, 4, 649)` 仍有 `431 mB` 普通蜂蜜、`gold` 批次、精确的 `TAG_Long 9007199254740993`；重新写出的 `Nectar` 与实际罐完全相等。冷启动发布的世界配方和相应玩家端视图也保持这份结果。
- 同一玩家的进度和客户端／服务端配方书都保留。`#c:wax` 接受木炭，不接受普通煤和木棍；`#minecraft:wax` 仍接受木棍。读取原生报价 NBT 而不调用生成报价的入口，原交易为 `2` 张纸/`1` 次使用/村民 `3 XP`，新交易为 `1` 张纸/`0` 次使用/村民 `0 XP`；两位的 UUID、等级、两个买入项、报价 XP 及完整 `Offers` 摘要都与写入时一致。
- 先归档验证证据，再释放唯一 `run/rb-active-instance`；此次只证明这些定点的原生存档重开。没有运行标准 TCP 专服或真人野蜂，也不是跨 Minecraft 版本加载旧世界。

```powershell
# 沿用上节的 $v、$repo 及冻结 R69 $pin
$coldSha = 'e7bca20edad4f8a2bf7ad65f3102320b84f18c7a6171a52e3f93bcda1258ae64'
python -B -X utf8 "$repo/src/r68DataSmoke/run-release.py" verify `
  "$v/receipts/data-client-ffd171-r70-01.json" --systems --anvil --port-sha256 $pin.port.sha256 --probe-sha256 $coldSha
```

实跑把 `verify` 换成 `run`，保留两项模式参数，提供 `--port-jar $pin.port.path`、`--probe-jar "$v/inputs/rb-r70-anvil-e7bca20e-srg.jar"` 与新 `--receipt-name`。有专用槽占用时不启动第二份实例。
