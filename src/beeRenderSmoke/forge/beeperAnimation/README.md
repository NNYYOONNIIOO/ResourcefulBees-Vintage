# Beeper：stock Forge 动画纹理验收

只运行一只品种的平静/愤怒对照，不装 `beeRenderSrgProbeJar`，不跑显示矩阵、R49 AbBee 或离心机/曲柄 JEI。沿用 `stage-release.py` 的官方发布件装配、`runtime_slot.py` 的排他槽以及 `win_private_desktop.py`。无需桌面输入。固定资产与反汇编见 [Beeper 专项](../../../../docs/BEEPER_ANIMATED_TEXTURE_1_12_2.md)。

## 主窗复跑

配套 Java 为 8u202、stock Forge 为 `14.23.5.2859`、FFD 仅用官方 `1.7.1 / 9983436`。无需再次编译 R53 生产 JAR。下例给出已离线映射和预检的 sidecar；若主窗用统一构建重做 sidecar，在既有 `-PportWorkDir` 和 FFD pin 参数上追加 `-I src/beeRenderSmoke/forge/beeperAnimation/build.init.gradle beeperAnimationSrgProbeJar`，取 `port-build/build/beeper-animation-probe/srg/rb-beeper-animation-probe.jar` 并替换对应的路径和 SHA。

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$r/src/beeRenderSmoke/forge/beeperAnimation/run.py"
$port = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$v/tmp/bee-animated-beeper/beeper-animation-probe-srg.jar"
$beeperArgs = @(
    '--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', 'C:/Users/wubid/.gradle',
    '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--port-jar', $port, '--expect-port-sha256', 'c46c324e3f75567a2bb817e17ffcca85d9d2f04f70378521b857ca22134fd982',
    '--probe-jar', $probe, '--expect-probe-sha256', '7e31ed4aab35da3ad8b5d05561eb1b1b214ce953ae306447b1e07e0e69b7b59b',
    '--scratch', "$v/run", '--evidence-name', 'beeper-animation-ffd171-r53-01'
)
python -B -X utf8 $runner @beeperArgs --check-only
if ($LASTEXITCODE -ne 0) { throw 'Beeper input preflight failed' }
# 仅由主窗在唯一槽释放后执行；重跑请换回执名。
python -B -X utf8 $runner @beeperArgs
if ($LASTEXITCODE -ne 0) { throw 'See Beeper session.json and client.log' }
```

若当前构建覆盖了 JAR 路径，用主窗存档的 R53 原件替换 `$port`，保持 R53 pin。对照旧生产包时用独立回执名和其已核实的 SHA；同一探针接受固定资产未改的旧 SRG 包作为负对照，预期观察到原始 `64×128` 上传，不能签为通过。

## 真正观测的路径

- stock SRG 整合世界加载后，真实客户端的 `Minecraft.runTick()` 自然推进 `TextureManager.tick()`。探针只数 Forge `ClientTickEvent.END`，从第一次绘制后的 `0` 取到 `5 / 10 / 20`。不手推帧、替换纹理对象或用已有矩阵的 `Trace`。
- 分别进入登记的 `RenderManager.renderEntity` 与 `RenderResourcefulBee.renderPreview`，以固定姿势、关闭光照变数的 FBO 取证；同时对原资源 ID 的真实 GL level 0 执行读回，比较 64×64 ARGB SHA-256。两条路径在 0、5、10 的图像不同，20 回到 0。预览证据是 GUI 共用的实际模型分支，不是打开整个 JEI/蜂百科或改变其平静预览规则。
- 在同一客户端把已封装的平静 PNG 作为愤怒位置的无动画元数据覆盖，调用真实 `refreshResources()`，应 0/10 tick 都静止；移除包后应从第 0 帧重新开始并在 10 tick 到第二帧。全程检查同一愤怒纹理对象和平静负对照。
- `receipts/beeper-animation-ffd171-r53-01/` 归档 `session.json`（输入哈希、nonce、私有 JVM/启动器退出码及证据哈希）、`result.json`（10 个样本）、`contact.png`（左列 atlas、中列 world、右列 preview）、运行日志。不是自然激怒、26.3 GPU 像素等同或异端渲染器的签收。

## 已做的离线检查

R53 JUnit XML 中 `BeeperAngryTextureTest` 显示 `3` 项、`0` failures/errors。sidecar 用映射 Forge 和官方 FFD 对应映射副本 `javac`，独立 SpecialSource `1.8.3 --live` 成功，检查了实际世界绘制入口 `func_188391_a`、资源刷新 `func_110436_a`、纹理读取 `func_110581_b` 和正式 SRG 实体字段。`--check-only` 接受 R53 + SRG 新夹具、拒绝 MCP JAR；回执校验器另用构造数据检查了 8 个拒绝分支。无真实客户端已运行；GPU 仍待主窗取证。
