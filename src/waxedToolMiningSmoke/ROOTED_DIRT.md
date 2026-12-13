# R58 蜡铲 × FFD 缠根泥土：stock SRG 单场见证

只用 Forge `14.23.5.2859`、Java 8u202、FFD `1.7.1 / 9983436` 与合批 R58 正式包。`--rooted-dirt` 构建独立侧车，JAR **不包含**蜡斧／蜡锄脉络探针。复用既有缓存、私有桌面和唯一 `work/forge-validation/run/rb-active-instance`；没有新运行目录、Gradle 任务或生产包内容。

## 原样运行（主窗）

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$repo/src/waxedToolMiningSmoke/fixture.py"
$probe = @('--probe-jar', "$v/tmp/rb-waxed-shovel-r58-srg/rb-waxed-shovel-rooted-dirt-probe.jar",
    '--probe-sha256', '3205d358c46c608bd02d797e8ec54090a95f1f1ea9b961eff103707e44eb6ba8')
$r58 = @('--port-jar', "$v/inputs/resourcefulbees-1.12.2-r58-50ff5309.jar",
    '--port-sha256', '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7')
python -B $runner run --rooted-dirt --mode fixed @probe @r58 --preflight-only
if ($LASTEXITCODE -ne 0) { throw 'R58 rooted dirt preflight failed' }
# 只在唯一槽空闲时运行，回执名必须尚不存在。
python -B $runner run --rooted-dirt --mode fixed @probe @r58 --receipt-name waxed-shovel-r58-ffd171.json
if ($LASTEXITCODE -ne 0) { throw 'Inspect waxed-shovel-r58-ffd171.json' }
```

可单编：`python -B $runner build --rooted-dirt --out-dir "$v/tmp/rb-waxed-shovel-r58-rebuild"`（目标必须尚不存在；使用打印的 JAR 路径和哈希）。独立离线契约：`python -B "$repo/src/waxedToolMiningSmoke/test_rooted_dirt.py" -v`。R57 对照 (`4f0e8c24c64e63d6f589869905b9baf31bba7c43bbcfd4521ccd87799bcffb4d`) 和 R58 修复均已通过 `--preflight-only`，未启动实机；本次只需跑 R58。侧车已用 SpecialSource `--live` 生成并核对 `PlayerControllerMP.func_187099_a`、`EntityPlayerSP.func_174822_a` 和原生 Forge 事件入口。

## 同一场的五个真实点击

新超平坦整合服，服务端安装实际 `BlockRootedDirt` 和未附魔的命名铲子。客户端等待方块、遮挡、物品及损耗同步，用真实玩家射线命中南面，再经 `PlayerControllerMP.processRightClickBlock` 原生点击；不直接调用 `Item.onItemUse`、伪造 Forge 事件或替代服务端网络流程。每案必须两端各见一次 `RightClickBlock`，客户端预测时不改原方块或耐久，等实际整合服和客户端的最终状态一致再收录。

| 行 | R58 期望 |
| --- | --- |
| `clear` | 无遮挡；蜡铲 `SUCCESS`，双端最终 `minecraft:grass_path`，损耗 0→1；一次原生 `PlaceEvent`。 |
| `repeat` | 同一土径、同一把蜡铲再次点，`PASS`，损耗仍为 1；无 `PlaceEvent`。 |
| `covered` | 上方石头，侧面仍可见；`PASS`，保留缠根泥土，损耗 0。 |
| `vanilla` | 无遮挡，原版铁铲 `PASS`，保留缠根泥土，损耗 0。 |
| `veto` | 新蜡铲的本地预测是 `SUCCESS`；侧车只对该次真实服务端 `PlaceEvent` 设取消。双端最终仍是缠根泥土，损耗 0，且只观察到一次 placement/veto。 |

回执 `receipts/waxed-shovel-r58-ffd171.json` 必须有 nonce、固定包哈希、五条原始 TSV 动作行及其哈希、`PASS WITNESS native-shovel-right-click`、实存 `level.dat`，并确认 JVM 退出 `0`；没有实机回执不称通过。五案只验证这条侧面右键路径及基本耐久。不覆盖底面／副手／盾牌、附魔或末次折断、其他材质、掉落、速度、声音或截图、专服、多模组兼容矩阵。原离线生产测试不在本次写集内。

## 主窗 R58 实测

[R58 五点击回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-shovel-r58-ffd171.json) SHA-256 `031cef86529ff91fda322a6a143554075f1901655c4557f10bd0d1b89620e367`。原生点击五案都通过：只有 `clear` 留下一格土径及 1 点损耗；复点不再扣；压石与原版铁铲都保留 FFD 方块；服务端撤回使双方读回缠根泥土、耐久仍为 0。正式包及 FFD 固定指纹匹配，存档写出，私有进程实际退出 0，实例回收。主窗重读回执内原始动作文本（SHA-256 `787c15810c1c1ec3cf6de76c702a6b4fc409ffbaa8a5f4dcb078a112e11560b8`）再跑 `parse_shovel_witness`，结果一致；新旧侧车的 11 个离线契约也通过。此处没有签未跑的 R57 实机对照或第二 JVM 重开。
