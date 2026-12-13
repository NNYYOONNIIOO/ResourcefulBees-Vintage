# P3：`b8a0f095` 在途闲逛交接的 Forge 原生侧车

**已离线制备；尚无本侧车的原生运行回执。** 生产依据：[交接修复](../../docs/P3_WANDER_RETURN_HANDOFF.md)。[现有计划](../../docs/PORTING_PLAN.md) 已覆盖定向选点、寻路容差／重算、改派长航迹及实际入巢；本侧车只补「活跃闲逛路线被更高优先级 MOVE 接管」的两个受控案例，不重采这些项目，也不计入开放世界覆盖。

## 场景与判据

沿用 `manualModeSmoke --wander-selection --phase default` 的私有桌面及集成超平坦世界。新侧车只替换**冻结探针副本**里的 `WanderSelectionWitness`，没有改生产包、原来的 R62 侧车或启动器。使用 Forge 注册的煤炭蜂、默认 AI、真实玩家和石面上的干燥空气；两只蜜蜂分别受控地走生产选择器、导航跟随、控制器和 `travel`，不加入自由实体 tick，也不注入路径、改节点索引、mock 导航或替换目标。

两案都以带花蜜、**无巢地址**（故不能直接朝巢选点）、无活跃诱饵起步。种子 `0`、偶数实体 ID `100000`，按相同几何跑完前 3 步。仅在第 4 步的选择器前后取样，后样本先于导航跟随；此时两种选择节拍都到期。正常节点推进单列在后续跟随样本，不能冒充交接时重置或掉路。

| 案例 | 触发 | 必须看到 |
| --- | --- | --- |
| `return` | 在身后放置官方 FFD 蜂巢，调用与蜜棒指令末端相同的 `setHivePos`。摆巢／指巢之后、选择器之前还必须是同一路线和索引。 | 归巢抢到 MOVE，但 `Path` 引用相同，长度、终点、已前进的索引和当前节点完全不变；继续用老路线朝远离巢的方向飞，出现新的途中节点并自然走完。首个可归巢的后续选择步才换到新路线，终点是巢的北侧入口 `(0,0,-7)`。 |
| `tempt`（替换反例） | 保持无巢地址，让真实集成玩家在 `(5,0,0)` 主手拿正常的煤蜂食物虞美人；距离在可诱引范围，且没有近到只触发清路。 | 生产 `BeeTemptGoal` 抢到 MOVE，立即安装指向玩家的另一条活动路线，而不是无条件锁住旧路径或只清空它。此对照不主张归巢和诱引在同一步同时可用时的胜负。 |

坐标相对石面基准；侧车不操作蜜棒 UI，不证明自然入世、开放世界时序、多目标全组合或最终入巢。`WANDER_HANDOFF` 专用回执必须齐备：头、两案、`COMPLETE`，且官方 FFD、默认档、三件输入 SHA、私有 JVM PID／退出码和单槽回收策略全部匹配。旧 R62 的 `PASS` 或离线轨迹不能代替它。

## 离线制备与单测

在已有 `forge-validation` 根内复用 Java 8、Forge `14.23.5.2859` 映射缓存和官方 **FFD 1.7.1 / 9983436**。`build` 只读现有 `port-build` 的映射表和 MCP `-dev.jar`，`javac`、SRG 转换、日志和进程临时输出只进验证根的 `tmp/bee-wander-hive-bearing-release/handoff-<attempt>`。不跑 Gradle；若共享编译产物正被主窗替换，用下面的已制备侧车即可，无需立即重制。重制需新的 `--attempt`，不覆盖产物。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\beeWanderHiveBearingSmoke'
python -B "$s\handoff.py" --validation $v build --attempt rebuild-01
python -B -m unittest discover -s $s -p 'test*.py' -v
```

实际离线结果：`javac` 和 SRG 条目校验通过；Python **15/15**（新 7 项，旧 R62 8 项）。同一个观测器的航迹逻辑在内存石面世界复放：旧 `BeeWanderGoal` 在归巢交接处预期失败，`tempt` 通过；修复版两案通过。修复版 `return` 的索引在交接前后都是 `2/5`（当前节点 `(1,1,2)`），第 9 步才观测到 `3/5`，第 42 步走完、第 44 步取得归巢路线；`tempt` 在第 4 步换成另一条 `0/6` 的路线。以上内存复放使用映射 Forge／FFD 及移植版的资源蜂巢替代已注册的 FFD 蜂巢，不加载 FML，不是正式包实跑。验证根专用 `tmp/bee-wander-handoff-mapped` 下保留 `green.log`、`red-return.log`、`red-tempt.log`。

## 单槽原生运行（仅主窗，槽空闲后）

主窗提供含 `b8a0f095` 的已冻结正式 **SRG** 发布候选路径和独立 SHA-256（不要用 `-dev.jar`，不要从运行回执反取预期值）。使用已有 `run/rb-active-instance`，不会创建第二个槽；启动器只在确认子进程退出并写出回执后回收该槽。下面使用本次已制备的探针；如自行重制，改用对应的新路径与摘要。

```powershell
$port = Read-Host '含 b8a0f095 的正式候选 SRG JAR 绝对路径'
$portSha = Read-Host '独立核验过的候选 SHA-256（小写）'
$probe = "$v\tmp\bee-wander-hive-bearing-release\handoff-main-ready-01\rb-wander-handoff-srg.jar"
$probeSha = 'abbd655794d565964c1737fece9073ea24d885853933336a296124f0bf234d96'
$prefix = 'wander-handoff-ffd171-main-01'
python -B "$s\handoff.py" --validation $v run --port $port --port-sha256 $portSha `
  --probe $probe --probe-sha256 $probeSha --receipt $prefix
if ($LASTEXITCODE -ne 0) { throw 'WANDER handoff did not pass; inspect the managed receipt' }
```

通过时输出 `PASS controlled native WANDER handoff 2/2` 及回执 SHA。之后只读冷验（不需要 Java 或再次开游戏）：

```powershell
$receipt = "$v\receipts\$prefix-default.json"
$receiptSha = Read-Host '原生通过时独立留存的回执 SHA-256（小写）'
python -B "$s\handoff.py" check --port-sha256 $portSha --probe-sha256 $probeSha `
  --receipt $receipt --receipt-sha256 $receiptSha
```

## 2026-12-09 主窗实机

[R77 原生回执](evidence/wander-handoff-ffd171-r77-20261209-01-default.json)使用官方 FFD `1.7.1 / 9983436`。`return` 的活动 MOVE 已交接，路径和当前节点在第 4 步实测保留 `2/5`，第 9 步进到 `3/5`，第 44 步获得归巢路线；`tempt` 在同一交接点换成新路 `0/6`。`PASS ... 2/2` 与只读回放均通过，无新增槽或真人自然出生结论。
