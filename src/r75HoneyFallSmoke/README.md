# R75 / R76 原生蜂蜜累计跌落距离侧车

一次 Minecraft 1.12.2 / Forge `14.23.5.2859` 整合服运行保留两类独立证据：R75 的 [六组静止基础 tick 清零对照](../../docs/R75_HONEY_FALL.md)，以及 R76（`3e7b895b`）的 [入蜜空中下落步不再累计](../../docs/R75_HONEY_AIRBORNE_DISTANCE_DELTA.md)。只接受官方原始 FFD **1.7.1 / Curse 9983436**，不另开槽。

## R76 运动证据

旧六组四轮采样完成后，在同一个真实服务端 `WorldTickEvent.END`，于同区块的独立夹具生成三只新的原版猪。每只生成前只种入一次 `fallDistance = 4.0F`。侧车在第一次实体 tick 之前，对每只猪进行一次受控的 `move(MoverType.SELF, 0, -0.75, 0)`。Forge 2859 的 `EntityLivingBase` 继承 `Entity.move`；该方法先解算碰撞，再把实际 `dy` 交给虚调用 `EntityLivingBase.updateFallState`，后者可重新查询原生水接触，再委托 `Entity.updateFallState`。侧车不直接调用 `updateFallState`、基础 tick 或 `fall()`，也不调用生产蜂蜜 hook；`isInWater()` 只读取旧水旗标。

| 运动场景 | 接触变化 | 预期 `fallDistance` |
| --- | --- | --- |
| `dry_air`（干对照） | 空气 → 空气 | `4.0 → 4.75` |
| `honey_source`（普通蜂蜜源，level 0） | 空气 → 正深度接触 | `4.0 → 4.0` |
| `rainbow_shallow`（彩虹蜂蜜浅流，level 1） | 空气 → 正深度接触 | `4.0 → 4.0` |

三组均从格底 `+1.50` 下移到 `+0.75`；合同从移动前后 bbox 重算 `resolved_dy`，要求与实际记录及 `-0.75` 一致。蜜面分别为 `8/9` 和 `7/9`，下移后仍为正深度接触，而旧水扫描向内收 `0.401` 后不会访问蜂蜜格。两次采样要求原生水/岩浆旗标为假、实体 age 为 `0`、没有无碰撞模式、碰撞、着地或 `LivingFallEvent`。这是**注入起始累计值的受控原生移动**，不是自然坠落实验、落地伤害验收或持续运动测试。

组合回执及轨迹使用 `v2`；静止部分仍为 `native-world-tick-stationary`，`airborne.path = native-entity-move-airborne` 单独标记受控移动。`v1` 仍可只读冷复核，**不**算 R76 运动通过；新的实机 `run` 必须交出两类证据才能标 `PASS`。此前带 `r76` 文件名的旧回执也仅有静止数据。本切片未启动游戏，运动一项等待主窗合批运行。

## 构建和离线检查

仅由主窗在现有 Java 8u202／离线 ForgeGradle 合批中加入下面的 init 和目标，生产 JAR 需含 `3e7b895b` 的移动保护。保留现有 `-PportWorkDir`、`--project-cache-dir`、`-Drb.pinnedMaven` 及 `use-verified-ffd.init.gradle` 参数，不另建构建目录。init 依赖 `verifyFfdMapping`，侧车与生产 JAR 分开。

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r75HoneyFallSmoke'
# 给既有共享合批命令加：-I "$s/build.init.gradle" r75HoneyFallSrgProbeJar
# 只读离线合同（不构建、不启动客户端）：
python -B -m unittest discover -s $s -p test_contract.py -v
```

本切片离线验证：Python 合同 **16 项通过**（含旧逻辑负例、范围错配及缺少 SRG 移动引用的负例）；Java 8u202 用已缓存 Forge 2859 mapped 与固定 FFD 1.7.1 / 9983436 做侧车 API 编译，`javap` 确认 `invokevirtual EntityLivingBase.move(MoverType, double, double, double)`。两个旧 `v1` 回执均可冷复核。没有运行 Gradle、生成 SRG 包、启动客户端或占用实例。

## 单槽原生运行与冷复核

仅由主窗在其他验收完成并释放既有 `run/rb-active-instance` 后执行。以下默认正式 JAR 路径可替换为这次合批产出的正式 SRG 包。Python runner 校验两份 JAR 的显式 SHA-256、固定 Forge 安装器与未映射的 FFD，之后才申请槽；其本地 `home`、`tmp` 与配置、存档全在槽内。请不要使用个人游戏目录。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r75HoneyFallSmoke'
$p = "$v/port-build/build/r75-honey-fall-probe/srg/rb-r75-honey-fall.jar"
$m = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$pSha = (Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash
$mSha = (Get-FileHash -LiteralPath $m -Algorithm SHA256).Hash
$n = 'r76-honey-fall-ffd171-move-01.json'  # 每次用未占用的名字
python -B "$s/run-release.py" run --port-jar $m --port-sha256 $mSha --probe-jar $p --probe-sha256 $pSha --receipt-name $n
if ($LASTEXITCODE -ne 0) { throw 'Stationary / airborne witness failed; inspect the receipt and trace' }
python -B "$s/run-release.py" verify "$v/receipts/$n" --port-sha256 $mSha --probe-sha256 $pSha --require-airborne
```

侧车的 `MEASURED` 只表示成功取样。runner 对照 `check_ticks.py` 严格检查所有行，连同 JVM 子进程 PID 和正常退出、运行前后的输入哈希与原生存档哈希生成 `PASS`。独立原始轨迹为同名 `-trace.json`；`verify` 依据回执哈希重新计算合同，不启动游戏。先归档再回收；无法确认子进程退出或未完成归档时保留当前槽。离线合约测试用合成证据，不是原生验收结果。

## 2026-12-09 主窗实机回执（静止 v1）

- [原生运行回执](evidence/r75-honey-fall-ffd171-20261209-01.json)；[四轮完整轨迹](evidence/r75-honey-fall-ffd171-20261209-01-trace.json)。tick `61–64`，6 组原版猪同一整合世界，退出 `0`，运行前后的输入字节不变，确认退出并归档后已回收唯一运行槽。
- 浅层彩虹蜂蜜一级流体由 `18 → 0`，四轮的旧水旗标都为 `false`。两种深蜜和原版水也清零；空气保持 `18`，岩浆保持原版 `18 → 9 → 4.5 → 2.25 → 1.125`，全程无落地事件。
- 正式包（源码 `9e993d5a`）SHA-256 `18db036e077713ee31a8752434552eb44c618c15c6b1a82a71fd7a4a66b326b7`，SRG 侧车 `882e83f06326a0ecc22155f72b1a95f8f5791a6882295176f54aa6a9e1e3b8b5`，官方 FFD **1.7.1 / 9983436** `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。测试包未随正式包分发。
- 独立执行下列命令返回 `PASS_REPLAY`，只读已归档证据，不开启游戏或重开存档。观察项不包括自然坠地伤害、持续移动中入蜜、固态蜜块或双端实机物理对照。

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/r75HoneyFallSmoke'
python -B "$s/run-release.py" verify "$s/evidence/r75-honey-fall-ffd171-20261209-01.json" `
  --port-sha256 18db036e077713ee31a8752434552eb44c618c15c6b1a82a71fd7a4a66b326b7 `
  --probe-sha256 882e83f06326a0ecc22155f72b1a95f8f5791a6882295176f54aa6a9e1e3b8b5
```

## 2026-12-09 主窗运动实机

[R77 回执](evidence/honey-fall-move-ffd171-r77-20261209-01.json)与[原始轨迹](evidence/honey-fall-move-ffd171-r77-20261209-01-trace.json)通过 `PASS_REPLAY --require-airborne`。同一原生解析下降 `-0.75` 格，干空气累计 `4→4.75`，从空气下移进入普通蜂蜜或浅层流动彩虹蜜都保留 `4`，并且两侧未着地、无 `LivingFallEvent`。静止六景基准也保留。没有测实际着地伤害。
