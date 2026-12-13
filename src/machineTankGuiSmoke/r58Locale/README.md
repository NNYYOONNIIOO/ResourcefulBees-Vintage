# R58 · 蜂蜜壶／发电机双语实机回放

**主窗已完成双语实机及冷回放。** 本范围复用 stock Minecraft 1.12.2 + Forge `14.23.5.2859` 私有 Windows 桌面客户端；运行 mod 只有归档 R58、官方未 remap 的 FFD `1.7.1` Curse `9983436`、独立 SRG sidecar。`en_us` 与 `zh_cn` 分别冷启动到 fresh 整合世界，同一共享槽串行；不用真人鼠键、正版账户、联网下载、资源包、JEI 或额外实例。需要可用的本地 Windows OpenGL/LWJGL 环境、Java 8 x64、Python ≥ 3.11 及已有 Forge 客户端/原版资源缓存（包括 stock `zh_cn`）。

## 1. 主窗补编 sidecar（仅共享 Gradle 空闲时）

R58 已归档；**不需要再构建生产 JAR**。以下假定 `port-build` 仍保留这次 R58 的已编译生产类；否则仅由主窗重新在匹配的 R58 源上合批，原 `verifyFfdMapping test build reobfJar` 加同一个 `-I`/`machineTankGuiSrgProbeJar`，不要使用 `-x compileJava`。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
if (-not $env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = "$env:USERPROFILE/.gradle" }
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = '-Xmx3G'
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Djava.io.tmpdir=$v/tmp -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v/project-cache",
    "-Drb.pinnedMaven=$v/inputs/maven", "-PportWorkDir=$v/port-build",
    '-I', "$v/use-verified-ffd.init.gradle", '-I', "$repo/src/machineTankGuiSmoke/build.init.gradle")
.\gradlew.bat @flags machineTankGuiSrgProbeJar -x compileJava
if ($LASTEXITCODE -ne 0) { throw 'R58 locale sidecar build failed' }
```

构建输出为 `$v/port-build/build/machine-tank-gui-probe/srg/rb-machine-tank-gui-probe.jar`。交接时原有 `a0e24b430f5a52c456b98610aff8675b90ee08249f24f36bd15530f7391e66dc` 缺 R58 类，已实证被冷前检拒绝。不要复用旧包或非 SRG 包。新 SHA 从刚产出的 SRG 包读取，两次运行共用该 pin；期间不要重建或交换该包。

## 2. 双语冷前检与串行实机

接续上述变量设置。冷前检可以在槽忙时执行：核对安装器、FFD、两包 SHA/字节码 marker、原版资源索引及中文语言资源，不启动 Java、不预占槽；其通过不证明运行时图形环境。

```powershell
$port = "$v/inputs/resourcefulbees-1.12.2-r58-50ff5309.jar"
$portSha = '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7'
$probe = "$v/port-build/build/machine-tank-gui-probe/srg/rb-machine-tank-gui-probe.jar"
$probeSha = (Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant()
$run = "$repo/src/machineTankGuiSmoke/run-release.py"
$common = @('--scope', 'r58-locale-tanks', '--scale', '2', '--scratch', "$v/run",
    '--java', "$env:JAVA_HOME/bin/java.exe", '--gradle-home', $env:GRADLE_USER_HOME,
    '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--private-launcher', "$repo/src/smoke/tools/win_private_desktop.py",
    '--port-jar', $port, '--port-sha256', $portSha, '--probe-jar', $probe, '--probe-sha256', $probeSha)
foreach ($locale in @('zh_cn', 'en_us')) {
    python -B $run @common --locale $locale --check-only
    if ($LASTEXITCODE -ne 0) { throw "R58 cold check failed: $locale" }
}
```

仅主窗确认单槽授权且空闲后，再执行以下步骤。任何失败都停止，检查回执（有界日志尾、已取得的 PNG）和槽；未确认子 JVM 退出会保留槽，不自动重试或强删。重试需新回执名。

```powershell
$slot = "$v/run/rb-active-instance"
$zh = 'machine-tanks-ffd171-r58-zh-01.json'
$en = 'machine-tanks-ffd171-r58-en-01.json'
if (Test-Path -LiteralPath $slot) { throw "Shared slot occupied: $slot" }
python -B $run @common --locale zh_cn --receipt-name $zh
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath $slot)) { throw "Inspect $v/receipts/$zh and the slot" }
python -B $run @common --locale en_us --receipt-name $en
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath $slot)) { throw "Inspect $v/receipts/$en and the slot" }
python -B "$repo/src/machineTankGuiSmoke/r58Locale/scope.py" verify-pair --zh "$v/receipts/$zh" --en "$v/receipts/$en"
if ($LASTEXITCODE -ne 0) { throw 'R58 bilingual receipt/PNG replay failed' }
```

## 3. 通过标准与边界

- 每种语言应有 `11` 条有序见证、`22` 张 `1024×768` 实机截图（GUI scale `2`），通过原生 JVM 退出证明及 fresh `level.dat` 检查。回执为 `$v/receipts/<name>.json`，图在同级 `<stem>-screenshots/`，`in_game` 是客户端的 `rb-machine-tank-r58-locale/v1` 原始见证。`verify-pair` 不启动、不占槽，按两端相同输入校验回执和 PNG SHA。只使用主窗实跑生成的回执作为现场证据。
- 壶与发电机实际前景标题分别为 `蜂蜜壶 / Honey Pot`、`发电机 / Honey Generator`；观测 `流体： / Fluid:`、`数量：0 mB / Amount: 0 mB` 及壶 `数量：500 mB / Amount: 500 mB` 的绘制位置与字体宽度。壶在同一窗内的 hover：空为 `空气 / Air` + `0 mB`（不是面板空标签）；`499` → `猫薄荷蜂蜜 / Catnip Honey` + `499 mB`；`500` → `0.5 桶 / 0.5 Buckets`；Shift+`500` → `500 mB`。这些量同时核对同步后的客户端与整合服务端。
- 发电机同一窗内第 `0–3` 个**空升级槽**依序为 `储罐容量升级`、`能量容量升级`、`能量传输升级`、`能量生成升级`，英文对应 `Tank Capacity Upgrade`、`Energy Capacity Upgrade`、`Energy Transfer Upgrade`、`Energy Generation Upgrade`。共享旧夹具也检查罐体、RF 和热区；截图不是跨版本逐像素对齐。
- 实际 GUI 渲染、Forge tooltip 和真实整合世界同步；置块、灌注、指针位置、Shift 状态由测试夹具安排，**不是**自然游玩或真人输入见证。未覆盖已装升级槽、热切语言、其他 GUI 缩放、凝固组件、其他语言资产/创造栏，或 JEI 繁殖。JEI 需要机器两轮槽均回收后另行串行验证；本回执不签收 JEI。

交接检查：对归档 R58 + Forge mapped API 做 Java 8 缓存编译通过（非 SRG 制品）；两语关键字节及缓存前提已核对；新增离线契约 14 项、原凝固两套离线契约 27 项通过。未运行 GUI。离线复跑（合成契约不计作实测）：

```powershell
$env:RB_VALIDATION_TMP = "$v/tmp"
python -B -m unittest discover -s "$repo/src/machineTankGuiSmoke/r58Locale" -p test_scope.py -v
python -B -m unittest discover -s "$repo/src/machineTankGuiSmoke" -p 'test_solidification*.py'
git -C $repo diff --check -- src/machineTankGuiSmoke
```

## 主窗实测与冷回放

2026-12-08 只补编独立 SRG 侧车，生产包不改。侧车 SHA-256 `c1715bdbdce9b435cefa39683b57bd0dceddf6a5a64edfbd75b27cb739f46ef1`；14 项双语及 27 项相邻凝固侧车合约通过。两场先各自冷前检，再按 `zh_cn → en_us` 执行；每场 11 条真实绘制/悬停证据、22 张 PNG，JVM 退出均为 0，各有新存档、回执和已回收的单槽。主窗再从磁盘运行 `verify-pair` 并抽查中文发电机和英文蜂蜜壶的实际截图。

| 语言 | 回执 SHA-256 | 图例 |
| --- | --- | --- |
| 简中 | [24a33dd8f9e7069abd5eb7cef5700dfb0a5bfd0a920e2851d0ba7b0a1858a362](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-tanks-ffd171-r58-zh-01.json) | [发电机第 4 空升级槽](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-tanks-ffd171-r58-zh-01-screenshots/honey-generator-empty-upgrade-hover-3.png) |
| 英文 | [80156b12e55ae28aef1390e75b71f27223decec241983f3e6dc1de4d1b4e8b3d](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-tanks-ffd171-r58-en-01.json) | [蜂蜜壶 500 mB 无 Shift](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/machine-tanks-ffd171-r58-en-01-screenshots/honey-pot-500-hover.png) |

两种语言都匹配面板文本、0/499/500 mB 边界、Shift 显示及四种空升级槽提示；没有用机器 GUI 代签 JEI 繁殖、蜂群控制器、热切语言或现代端布局。
