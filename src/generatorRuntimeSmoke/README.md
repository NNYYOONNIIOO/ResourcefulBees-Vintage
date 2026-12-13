# 蜂蜜发电机发布包验收

以 stock Forge `14.23.5.2859` 的 SRG 发布包、Java 8 和官方 FFD `1.7.1 / 9983436` 在 `WorldServer` 运行真实注册的发电机。探针走方块正常放置和 Tile 调度，调用 RF 与流体能力。启动沿用专用 Forge/FML 探针，不打开窗口，不启动正常专服或监听 TCP，不读写 EULA。本范围不运行窗口、GUI 或 JEI 用例。

## 主窗合批和启动

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$b = "$v/port-build/build"
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$probe = "$b/generator-runtime-probe/srg/rb-generator-runtime-probe.jar"
```

用主窗现有外置 `-PportWorkDir`、验证过的 FFD init、Java 8、缓存和项目缓存配置。将以下参数追加到正在准备的生产构建，或在这些生产 classes 已就绪时单独构建 sidecar。若 `portWorkDir` 有调整，同步更新上面的 `$b`。

```powershell
-I "$repo/src/generatorRuntimeSmoke/build.init.gradle" generatorRuntimeSrgProbeJar
```

`$candidate` 和 `$candidateSha` 分别是包含发电机修复的候选 SRG 发布包绝对路径及其归档 SHA-256。共享槽释放后，由主窗从唯一工作树执行。`$cache` 使用当前主窗的 Forge 缓存。

```powershell
$cache = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
python -B "$repo/src/generatorRuntimeSmoke/run-release.py" `
  --java "$env:JAVA_HOME/bin/java.exe" --gradle-home "$cache" --ffd-jar "$ffd" `
  --port-jar "$candidate" --expected-port-sha256 "$candidateSha" --probe-jar "$probe" `
  --scratch "$v/run" --receipt-name generator-runtime-ffd171-r1.json
```

默认依次启动两个进程并始终占同一个 `run/rb-active-instance`。`--write-only` 只验证写入进程的 tick 和内存 NBT 重建，回执会标识其范围。每次使用新回执名。runner 校验 stock Forge、原版服务端、FFD、生产包和探针的实际输入，确认本轮 probe JSON 与 JVM 退出 `0`，再写入 `receipts`。退出及回执持久化确认后自动回收运行槽，诊断写入失败或 JVM 退出未确认时保留槽。运行产物和进程临时文件都在验证根内。

## 应看到的证据

- 写入进程在同一方块的两个真实 tick 里请求 `100,001 RF / 7 mB`，保留 `40 mB / 0 RF`。换成 `100,000 RF / 7 mB` 后第一 tick 变为 `33 mB / 100,000 RF`。
- 基础储能临时设为 `10,000 RF`。先装 12 个传输升级得到 `10,000 RF` 提取上限，再装一个储能升级得到 `32,500 RF` 总容量，提取上限继续为 `10,000 RF`。两个侧面充电共用电池，并各受同一个单次插入上限限制。
- 写盘前实际为 `95 mB / 20,125 RF`。`TileEntity.create` 的独立 NBT 重建保留蜜、电和升级，提取上限按槽序重算为 `12,974 RF`。原 Tile 原地保存。回执记录真实 `level.dat` 与 `r.0.0.mca` 的哈希。
- 第二个 JVM 只从前一个进程写出的 Anvil 世界取得原位置的方块和 Tile。在同一存档时刻先读出 `95 mB / 20,125 RF` 和已重算的上限。发布第二个内存燃料快照后只推进一个世界 tick，得到 `88 mB / 20,325 RF`。随后把传输升级改为 11 个，观察 `8,649 RF` 提取上限，储能容量仍为 `32,500 RF`。冷读不会把对照数据回填到世界。

配方和基础容量是探针进程内的受控输入。回执覆盖生产配方解析、方块实体 tick、能量能力及原生 NBT/Anvil；公开数据包重载命令、第三方电缆、玩家连接和 GUI 由其他验收负责。离线编译和六项 runner 合约测试也通过。

```powershell
python -B -m unittest discover -s "$repo/src/generatorRuntimeSmoke" -p 'test_*.py'
```

## R51 主窗发布包实测

正常放置并实际 tick 的发电机在单次超过 `100,000 RF` 入口时保留 `40 mB / 0 RF`，等于上限时发电后为 `33 mB / 100,000 RF`。传输槽先装入 12 个升级时上限为 `10,000 RF`；随后只动储能槽，容量变为 `32,500 RF`，传输上限保持 `10,000 RF`。由 NBT 重建后，上限按两个恢复的槽重算到 `12,974 RF`。独立第二 JVM 从相同 Anvil 世界读取 `95 mB / 20,125 RF`、`12,974 RF` 和两槽升级，再走一个实际方块实体 tick。`0/0` 退出，唯一槽已经回收。

[原始回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/generator-runtime-ffd171-r51.json) SHA-256 为 `441168447d5040abcf2e8cb773cdf8d86ced5c982878382e4308656ac7f5620f`。发布包 SHA-256 为 `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`，SRG 探针为 `61e8d53ee81924a850d18ddcdc60a1da58ea1c26259554b233bb112822279917`。写端与只读冷启核对同一 `level.dat` 与区域文件哈希。控制台格式转换器发出警告，证据使用独立探针 JSON 与 JVM 退出状态。

## Accelerator only (R64)

`--accelerator-only` uses this same Forge 2859/SRG launcher and single-slot cleanup,
with one headless JVM and no generator/NBT scenarios or cold reader. It observes a
registered Accelerator, a neighbouring native furnace and ender chest, and a second
set of controls outside the six faces. In both plots an actual falling-water block
is placed beneath a source. The fixture reads each native scheduled update without
removing it, disables ambient random block ticks, and seeds the world's first tile
pass so an incorrect extra `nextInt(40)` water draw would hit. No tile or water
callback is invoked directly.

The receipt must show five consecutive world ticks. On ticks 1–4 both drop cells
are air before and after the tile pass; on tick 5 both are `flowing_water@8` **before**
the tile pass, which isolates scheduled propagation. The initial zero RNG draw
remains unused by the fixture's first tile pass. Ender-chest lids close by one tenth
per tick in both plots; the near furnace loses `385` burn ticks per world tick vs
`1` for the control. This witnesses the server tile state, not GUI animation, sound
packets or lava. Expected receipt scope `accelerator-only`, exactly one `accelerator`
phase, `passed=true`, `exit_code=0`; there is no Anvil proof for this mode.

To reproduce the [signed five-tick R64 run](../../docs/ACCELERATOR_GAMEPLAY_PARITY.md#r64-stock-forge-sign-off),
use the pinned sidecar and a fresh receipt name:

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$probe = "$v/tmp/accelerator-srg-r64-add-on/rb-generator-runtime-probe.jar"
$probeSha = '0c1034f635d877ef68621a28ec625909a1da7b08d0d6b980585338affb2cec98'
if ((Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant() -ne $probeSha) { throw 'Wrong Accelerator sidecar' }
python -B "$repo/src/generatorRuntimeSmoke/run-release.py" --accelerator-only `
  --java 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe' --gradle-home "$env:USERPROFILE/.gradle" `
  --scratch "$v/run" --receipt-name accelerator-ffd171-r64-review.json `
  --port-jar "$v/inputs/resourcefulbees-1.12.2-r64-c878423b.jar" `
  --expected-port-sha256 c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622 `
  --ffd-jar "$v/inputs/farmers-future-delight-9983436.download" --probe-jar "$probe"
```

If the scratch sidecar has been removed, rebuild only the existing
`-I "$repo/src/generatorRuntimeSmoke/build.init.gradle" generatorRuntimeSrgProbeJar`
entry and substitute the resulting SRG sidecar path and its verified digest. Use a
fresh receipt name on each run. The runner binds and checks real release, probe,
stock Forge, vanilla server and official FFD 1.7.1 (`9983436`) bytes; slot cleanup
follows the existing confirmed-exit/receipt rule. The R64 archive contains the
corrected SRG `TileAccelerator.class` (4,030 B, SHA-256
`f6096cac2095e423625ac00dd6b16c5a875c98292a2fd2543ee3b3edfd5657ab`), not the R63
class or the sidecar. The main window passed this entry on stock R64 and confirmed
exit `0` and slot reclamation; the signed `-01` receipt is left untouched.
