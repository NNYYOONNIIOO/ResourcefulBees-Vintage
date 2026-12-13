# R66 固化仓：单模式 stock 出料边界

生产修复在 `7361796b`；侧车不进入发布包，不改生产、发电机或加速器场景。[固定 26.3 的递增前比较、旧 Tile 红测和候选 15 绿](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/docs/SOLIDIFICATION_TICK_PARITY.md)。本场只复用 headless stock Forge `14.23.5.2859` 的 `WorldServer` 入口，不开窗口或网络服，不碰 EULA。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$java = 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'
$cache = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
$port = "$v/inputs/resourcefulbees-1.12.2-r66-7b4b7fba.jar"
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$probe = "$v/tmp/solidification-srg-r66/rb-solidification-r66-srg.jar"
$portSha = '7b4b7fbad65541d4f70d2e6670be874761211637878da868362134677b507760'
$probeSha = '2dae7762f454e14fae066a6761e5b15d2faade664b8edff367e2894ea1493bc8'

python -B -m unittest discover -s "$repo/src/generatorRuntimeSmoke" -p 'test_*.py'
# 由主窗等唯一槽释放后执行；复跑须使用新回执名，不覆盖。
python -B "$repo/src/generatorRuntimeSmoke/run-release.py" --solidification-only `
  --java "$java" --gradle-home "$cache" --ffd-jar "$ffd" --scratch "$v/run" `
  --port-jar "$port" --expected-port-sha256 "$portSha" `
  --probe-jar "$probe" --expected-probe-sha256 "$probeSha" `
  --receipt-name solidification-tick-ffd171-r66-01.json
```

已离线用冻结 R66 类、缓存映射 Forge／FFD、Java 8u202 `javac`、SpecialSource `1.8.3 --live` 重映射并反汇编；侧车 `20,168 B`。`check_inputs` 已核对 R66、官方 FFD `1.7.1 / 9983436`、原版 server、Forge 与侧车，无槽占用。Python 合约 10 项通过，包括拒绝两种旧的提前出料。主窗实机结果见下方回执。如果归档侧车不在，可在主窗后续合批复用 `-I "$repo/src/generatorRuntimeSmoke/build.init.gradle" generatorRuntimeSrgProbeJar`，输出 `$v/port-build/build/generator-runtime-probe/srg/rb-generator-runtime-probe.jar`，对该**新**产物计算 `--expected-probe-sha256`。

## 只判这一条生产边界

- 写 JVM 放置真实注册固化仓，经流体能力注入各 `1000 mB`。普通仓 `(7,96,8)` 用发布包原配方；短仓 `(9,96,8)` 预先同 ID 设 `time: 1`、每批 `250 mB` 彩虹蜜 → `1` 铁锭。只走生产配方 `prepare/publish` 布置，不冒充 `/reload` 或右键桶覆盖。
- 两仓相差 199 个世界刻装液。`WorldServer.tick()` 后走原生 `updateEntities()`，从实际 Tile 分别读两次相邻更新：普通 **200 / 201** 为 `1000 mB / 空` → `0 mB / 1 FFD 蜜块`；短配方 **1 / 2** 为 `1000 mB / 空` → `750 mB / 1 铁锭`。回执有装液时间、原始世界刻、坐标、液体名和产物 ID／数量／meta，无直接 `Tile.update()`。
- 201 刻采样后立即保存。第二 JVM 在**同一个** `run/rb-active-instance` 串行重开相同 `level.dat` 和 `r.0.0.mca`（启动冷读前核对写端 SHA-256），在任何新 tick 前于原位置读取同样最终内容。不重放合成，不重新布置仓。
- 预期 `receipts/solidification-tick-ffd171-r66-01.json` 的 `scope=solidification-only`、`passed=true`；两相是 `solidification-write` / `solidification-read`，独立 JVM 各 `0` / 已确认退出，`anvil_before_read` 非空，冷读世界刻与写端最终刻相同。回执落盘且退出确认后回收槽。不重复老场景，不覆盖 UI、配方重载、产物取出或现代端新实拍。

## R66 主窗实机回执

[原始回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/solidification-tick-ffd171-r66-01.json) `scope=solidification-only`、`passed=true`，SHA-256 `3c0322b7d220726a0307aa8aa87d6c7c2864b468db60421dd568a22eede2f33b1`。离线重算本机官方 FFD `1.7.1 / 9983436` 的 SHA-256 为 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，与回执一致。以下均为回执的实际世界刻与原坐标：

| 固化仓 | 写端装液刻 | 写端世界刻 200 | 写端世界刻 201 | 冷读世界刻 201 |
| --- | --- | --- | --- | --- |
| 普通 `(7,96,8)` | 0，普通蜜 `1000 mB` | 合格刻 200：`1000 mB`，无产物 | 合格刻 201：`0 mB`，`1× farmers_future_delight:honey_block` | 同址 `0 mB`，同一蜜块 |
| `time: 1` `(9,96,8)` | 199，彩虹蜜 `1000 mB` | 合格刻 1：`1000 mB`，无产物 | 合格刻 2：彩虹蜜 `750 mB`，`1× minecraft:iron_ingot` | 同址彩虹蜜 `750 mB`，同一铁锭 |

两件产物的 meta 均为 `0`。写端（PID `23952`）和冷读端（PID `11916`）同槽串行，两次 `exit_code=0` 且 `child_exit_confirmed=true`。回执记录冷开前核对的 `level.dat` SHA-256 `131949f2991d6b6b16e0c26809009b21936c1f35ce7123f41ebd31a862296321` 与 `region/r.0.0.mca` SHA-256 `28883cc91299319bc25518e86f13b85dd7766953f3808cfcb8278679567bf510`；冷读未推进新刻，单槽已回收。本次仅核对原回执及 FFD 字节，未重跑。
