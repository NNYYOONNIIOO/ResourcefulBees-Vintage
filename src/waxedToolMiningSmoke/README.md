# 蜡锄／蜡斧挖掘 FFD 幽匿脉络：stock Forge 客户端见证

专证 [68b9aed6 的挖掘速度修复](../../docs/WAXED_TOOL_MINING_PARITY.md)。侧车不进生产包；同一份 Java 8 SRG 侧车可测 R55 控制与 R56 修复。它不读版本预期、不调用 `ForgeHooks.blockStrength` 造证据，旧／新期望仅由 runner 解释。

## 实际路径与判据

1. 私有桌面启动 Forge `14.23.5.2859` + 原版 FFD `1.7.1 / 9983436`，开一个全新超平坦整合服。用同 UUID 的真实生存玩家，站在地面，无药水、无水、手持从服务端同步的未附魔蜡工具。
2. 服务器在有石质支撑的位置放置实际注册的四个 `farmers_future_delight:sculk_vein{,_1,_2,_3}`。每种块 ID 的低位 metadata 为 `1`（下附着面），两端从真实状态读回 FFD 合并面位掩码 `1/17/33/49`；后两位由不同注册块携带，不将四个 ID 误写成同一块的四个低位值。
3. 每种状态分别持蜡斧／蜡锄，通过实际射线命中上表面，调用原生 `PlayerControllerMP.clickBlock` 和一次 `onPlayerDamageBlock`。必须看到两端各一次 Forge `LeftClickBlock`、客户端开始及续挖的 `BreakSpeed`、以及原生 `START_DESTROY_BLOCK` 到达整合服后触发的服务器 `BreakSpeed`。读真实客户端控制器进度（`field_78770_f`，不写字段）。
4. 普通样本的临时 Forge 监听器只对指定玩家和脉络限制最终速度不超过 `3`，避免快速工具直接破坏。另对基础 ID 的蜡斧做一次 `newSpeed=2` 的探针，证明真实控制器尊重事件。每次立即走原生 `resetBlockRemoving` 产生 ABORT，等服务端退出挖掘状态、两端仍有原脉络才记一行。不发送 STOP，不实际采收，不生成或检查掉落，不做 UI 或独立专服测试。

| 样本（双端原速 → 事件速度；实际客户端续挖增量） | R55 控制 | R56 修复 |
| --- | --- | --- |
| 四个 ID × 蜡锄 | `6 → 3`；`0.5` | 同左 |
| 四个 ID × 蜡斧 | `6 → 3`；`0.5` | `1 → 1`；`1/6` |
| 基础 ID × 蜡斧单项事件改速 | `6 → 2`；`1/3` | `1 → 2`；`1/3` |

完整回执须有同轮 nonce、九行按序的精确 ID／双端 metadata／掩码／事件值／客户端进度、`PASS WITNESS native-dig-aborted`、真实整合存档及私有 JVM 退出 `0`。控制组 `PASS` 只表示复现旧斧错误加速。刻意不让任一动作完成破坏；这不是玩家原速单击破坏动画的测试。

## 现成 SRG 侧车与主窗命令

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$smoke = "$repo/src/waxedToolMiningSmoke"
$runner = "$smoke/fixture.py"
$probe = @('--probe-jar', "$v/tmp/rb-waxed-tool-mining-srg/probe/rb-waxed-tool-mining-probe.jar",
    '--probe-sha256', 'b712fd10dae11f468236ab02280926eebae3976f2fc9da5ff7ccd48e19f1198a')
$r55 = @('--mode', 'control', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar",
    '--port-sha256', 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c')
$r56 = @('--mode', 'fixed', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar",
    '--port-sha256', '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b')

# 只读；不占槽、不启动 JVM。两条均已通过：INPUTS_READY_NOT_LAUNCHED。
python -B $runner run @probe @r55 --preflight-only
python -B $runner run @probe @r56 --preflight-only

# 仅主窗在唯一运行槽空闲时执行；只验修复可以直接用 R56 这一条。
python -B $runner run @probe @r55 --receipt-name waxed-mining-r55-control.json
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) { throw 'Inspect the R55 result and slot first' }
python -B $runner run @probe @r56 --receipt-name waxed-mining-r56-fixed.json
```

复用已有 stock 缓存、`runtime_slot.py` 和 `win_private_desktop.py`，只从同一 `run/rb-active-instance` 运行；JVM home/tmp 在槽内。默认 FFD 原件是验证根 `inputs/farmers-future-delight-9983436.download`（也接受 `--ffd-jar` 指向同 SHA-256 的原件）。回执在 `receipts/waxed-mining-*.json`，含原始 TSV 与哈希；重跑换回执名。必须确认子 JVM 已退出才回收启动过的槽，异常保留时不要强占。

## 可重建与当前状态

```powershell
# 需已有映射缓存；从未调用 Gradle，不下载或占运行槽。
python -B $runner build --out-dir "$v/tmp/rb-waxed-tool-mining-srg-rebuild"
python -B "$smoke/test_fixture.py" -v
```

已用 Java 8u202 与缓存 SpecialSource 1.8.3 `--live` 完成编译／SRG 重映射。`javap` 已核对控制器 `func_180511_b`、`func_180512_c`、`func_78767_c`，以及真实世界／元数据和 FFD `BlockSculkVein.mask` 调用；用正确哈希提供同一份未重映射的 MCP 侧车仍会被预检拒绝。六项回执契约测试通过。离线阶段未启动游戏；主窗实机见下。

## 主窗 R55／R56 实测

两场共用同一份 SRG sidecar、Forge `14.23.5.2859`、Java 8u202、官方 FFD `1.7.1 / 9983436`，每场九条真实生存玩家控制器采样，全部通过。四种实际脉络 ID 的面位 `1/17/33/49` 在两端一致。R55 斧原速 `6`，经过夹具的事件上限变成 `3`，实际续挖增量 `0.5`；R56 斧两端原速均为 `1`，不碰上限，实际增量 `0.16666667`。锄两版都保持原速 `6` 和受控增量 `0.5`。另一个监听器对斧主动设速 `2`，两版实际都得到 `0.33333334`。全部原生 ABORT 后方块完好，两 JVM 确认退出 `0`，回收唯一槽。

| 归档 | JSON SHA-256 | 原始 TSV（嵌入回执）SHA-256 |
| --- | --- | --- |
| [R55 对照](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-mining-r55-control.json) | `8fb9674a1ee5d3af13074ccc96c322a879360296643e89dcc0fa792a3aa9b98e` | `489831a088a421a660bfdd7ad0d99bf56cc116c9b05d8a2bde7f509c9b5e86ab` |
| [R56 修复](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-mining-r56-fixed.json) | `eaf7051789157c7977a0ce5bc46d7b7feb5118f7173f0a844e07a0ba99355002` | `2360ea1101d2e96fa46f34eaa61e9d0ef70d4575a05f5d99aaf2a9a0173c0d54` |

主窗以嵌入的原始 UTF-8 动作表重算哈希并独立复核九行。这是控制器和 Forge 事件路径，不签完成破坏、采收、掉落、挖掘画面或专服。
