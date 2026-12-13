# R81：自定义数据真实 Forge 验收

只用 Java 8u202、Forge `14.23.5.2859`、官方 FFD **`1.7.1 / 9983436`**。单独的 SRG QA 侧车不进入生产 JAR，不接触玩家世界，不启动专服或第二个测试实例。

| 部分 | 实机门槛 |
| --- | --- |
| [刷新及 `/reload`](SPAWN_LANE.md) | 第一个 Overworld 区块加载事件中采样（Forge `SERVER_ABOUT_TO_START`、tick 0）；同一世界原生候选表、候选标签切换、同 ID 禁用、拒绝坏包后完整保留上一张候选表。不是野蜂自然出生或种群统计。 |
| [`R81CombAndHoney.observe`](java/local/rb112/r81/R81CombAndHoney.java) | 已注册 T2 蜂巢用实体进出和原生采收掉落，核对独立物品栈的 damage、repair、unbreakable 及 64 位自定义 NBT；已注册 T3 蜂场两轮真实产物槽取出。用实际物品的食物与效果入口、方块/桶/流体注册、客户端已注册着色处理器作为消费者，不把颜色回调当作 GPU 帧。 |
| 启停 | 私有桌面、实际整合服与同一个玩家；记录存档事件、退出并冷核对 Anvil 文件存在、输入哈希与探针夹具。该场景不测下一 JVM 重开或标准 TCP 专服。 |

R81 原包此前只做了 `INPUTS_READY`，仍复用同一份已重混淆的侧车。[与 R87 正式包配对已实机通过](#与-r87-发布包配对实机通过)。后续仍仅使用同一个槽，不验证 FFD 1.7.0。

## 使用同一测试槽

在仓库根运行。下例引用已冻结的输入，不重建另一份代码或游戏实例。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$port = "$v/inputs/resourcefulbees-1.12.2-r81-5e6e74c5.jar"
$probe = "$v/tmp/r81-forge-data/rb-r81-data-srg.jar"
$portSha = '057b6fa589321fd875a7f08007127225c24fc458455e69fe39a33ae824428978'
$probeSha = '9f8950daed5c8932c7db16c59597f5b9f8085cac8edbb3dcccebf28d72d5e90a'
python -B src/r81DataSmoke/run.py run --port-jar $port --port-sha256 $portSha `
  --probe-jar $probe --probe-sha256 $probeSha --receipt r81-data-ffd171-01.json --preflight
```

侧车不在时，可用同一脚本的 `build --out-dir <工作区 tmp 下的新产物目录> --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --port-jar $port --port-sha256 $portSha`，按产物计算新哈希。确认唯一槽的旧证据已归档且目录已清理后，去掉 `--preflight` 实际运行。成功和失败均先落回执；不递归清理预先存在的目录，不改 EULA。若运行已启动，先确认 JVM 退出与回执归档，再回收这一槽。

### 冷核对回执

实际运行成功、槽已停机后，把同一次尝试的 `run` 子命令换成 `verify`，保留原来的 4 个 JAR / SHA 参数和 `--receipt`，不要传 `--preflight`。它重新核对 Forge、FFD 1.7.1、生产包和侧车原件的哈希；重新读取已归档的 `*-trace.json`、进程正常退出见证和保存文件清单，复核原生候选、两次 `/reload` 及实际消费断言。`PASS_REPLAY` 指**同一次游戏结果的归档复验**：不占用实例槽、不启动 JVM、不重开世界，也不证明跨 JVM 可读。

`python -B -m unittest discover -s src/r81DataSmoke -p test_replay.py -v` 的五项样例是内存合成数据，只验证工具接受匹配归档、拒绝未启动、替换输入／trace、缺 Anvil 清单及篡改玩法观测，不是本次运行通过。当前仍未生成实际游戏回执。

### 与 R83 历史包配对

仍复用上面的同一份 R81 SRG 侧车：把 `$port` 改为 `D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r83.jar`，`$portSha` 改为 `da84ee525404d9d7493370e59dda298cd4760c57e08969892d03977a9dee3e37`，使用未生成的 `--receipt r81-data-ffd171-r83-01.json`。前检通过但旧 R80 目录仍占槽；须在确认停机、归档且回收整个旧目录后去掉 `--preflight`。此场景实测的仍是表中 R81 路径，不代签 R83 的流水、Icy 突变或其他新变化。

### 与 R84 现行包配对

仍用上述同一个 R81 SRG 侧车和 `$probeSha`。把 `$port` 改为 `D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r84.jar`，`$portSha` 改为 `f959859400a6cf54cde5dd0f954a8ffe660d82af89d827ea1cf40a10aba94913`，使用尚未创建的 `--receipt r81-data-ffd171-r84-01.json`。[只读前检](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r84-preflight.log)返回 `INPUTS_READY; slot occupied`；等停机且已归档的旧测试目录由操作者回收后，再去掉 `--preflight` 执行。没有另开实例。R81 探针只验上表原生数据，不代签 R84 键盘窗口、野蜂自然出生、跨 JVM 或独立 TCP 专服。

### 与 R85 发布包配对

复用上面的 R81 SRG 侧车和 `$probeSha`。将 `$port` 换成 `D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r85.jar`，`$portSha` 为 `5f7de7671626edcda6f020fc0eca574223acb26e1f3fb11acfe541ef3be5e41a`，回执使用 `r81-data-ffd171-r85-01.json`。实际只做了[只读前检](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r85-preflight.log)，得到 `INPUTS_READY; slot occupied`。待旧归档槽由操作者回收，不另开实例或改动 FFD 1.7.1。此侧车不代签 R85 新生产逻辑、渲染、真人野蜂或标准专服验收。

### 与 R86 发布包配对

复用同一份 R81 SRG 侧车和 `$probeSha`。将 `$port` 改为 `D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r86.jar`，`$portSha` 改为 `91c198e523fb08a62c072dc43bea784712fc58cc7d0569420e230e0801e2e57c`，`--receipt` 使用尚不存在的 `r81-data-ffd171-r86-01.json`。[新包只读前检](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r86-preflight.log)已通过，唯一停机旧槽仍未回收。只在同一槽可用后去掉 `--preflight`；不是为 R86 的实体、GUI 或跨 JVM 实机表现代签。

## 与 R87 发布包配对：实机通过

同一份 R81 SRG 侧车 SHA-256 `9f8950daed5c8932c7db16c59597f5b9f8085cac8edbb3dcccebf28d72d5e90a`，配 [R87 正式发布包](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r87.jar) SHA-256 `59ce3a0add45207df210b5aaedaa29e1c049d2aa670be6d997a47c8e1e8a4eb3`。只用 Java 8u202、Forge 2859 与官方 FFD **`1.7.1 / 9983436`**。新测试若要重跑，必须另给回执名，仍只用 [`run.py`](run.py) 的同一槽。

- [实际回执 `PASS`](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r87-01.json) 和[同次 trace](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r87-01-trace.json) 为一个私有整合世界。首次 Overworld 区块事件在 `SERVER_ABOUT_TO_START`、tick `0` 已读到包的候选；基准 Plains 站点煤蜂为权重 `53`、两只一组，末影蜂 `41`、`2–4` 只。第一次实际 `/reload` 使末影蜂变为 `67`、三只一组并去掉煤蜂；第二次坏包被拒，上一张表保持。在第二条预期诊断里，**刷蜂**条件的 `minecraft:worldgen/biome` 仍不支持；R87 新增的是**配方**条件支持，不能用该用例代签。
- 已注册 T2 蜂巢真释放 8 只蜂并掉出 8 份独立产物，T3 蜂场放出两只蜂后两次各取三脾；自定义 64 位 NBT、耐久及 `Unbreakable` 保留。默认蜂蜜的食物、方块和流体性质、效果蜂蜜的实际食用效果、客户端已注册着色处理均按场景断言。这里的着色回调不是 GPU 像素证明。
- 记录 1 次保存，私有 JVM 退出 `0`，独立 `verify` 得到 `PASS_REPLAY`。生产回执、trace、Forge 日志和 [约 2.3 MB 的测试世界压缩包索引](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r81-data-ffd171-r87-01-archive.json) 都在外置回执目录。已验证归档内 `level.dat` 与两份区域文件哈希并回收测试槽；尚未用新 JVM 重开该世界。压缩件是夹具，不是额外游戏实例。
