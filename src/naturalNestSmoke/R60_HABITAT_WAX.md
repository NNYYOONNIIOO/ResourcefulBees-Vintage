# R60：自然巢纵向群系 + 两种蜡木各轴，一份 stock SRG 冷验

**主窗实测已通过，见末节。** 此模式只复用 R16 的 stock Forge 2859 LaunchWrapper、SERVER 线程、真实 `WorldServer` 和单槽 runner；不重跑 R16、End、野蜂、离线生产红绿或世界普查。`--scope` 不传时依旧走 R16。

## 同一存档、两个顺序 JVM

| 案例 | 原生写端要看到 | 严格冷端要看到 |
|---|---|---|
| 主世界蜡木／去皮蜡木 × X/Y/Z | 六个独立空点，每点只有相应原木状态作为最高支撑；真实区块 population 各写一个东侧封闭、西向、tier 1、无蜂的巢，轴不变。 | 相同六个方块、支撑轴和空巢 tile；不调用 `provideChunk`，没有巢写入。 |
| 主世界蜡木木板 | 本来也满足该种子的稀有度抽签，仍只留西侧开口，最高支撑为蜡木木板；零巢、零 tile、零写。 | 同点仍为空，木板原样。 |
| 下界 FFD 已加载纵向群系 | 固定 `(4507,64,-1613)`，种子采样在候选 Y=0 与落点 Y=64 都是 `nether_wastes`。先确认真实加载的原生块也如此；只替换目标块调色板为低层 `crimson_forest`、高层 `warped_forest`，再触发原生 population。要得到 `crimson_nylium/1` 巢和恰好一只 `warped_fungus_bee`（elapsed `13`、minimum `2400`），不是同一高度或相同蜂池。 | Anvil 根标签的 FFD 原生 v4 palette、cell 摘要与 zoom seed 可读；冷载后两高度仍由官方 FFD manager 报出两种不同群系；巢朝向、蜂种、elapsed 与 minimum 完全一致。 |

固定 [八行输入](r60-plan.json)（LF SHA-256 `817605b14c62e8129ff5c32652bba2771582a5a483807ad1918f3e672d0895e8`）在运行前由现有种子 `0x4e455354` 的 Forge 随机抽样推导。没有探针随机数注入或依据生成结果换点；蜡木支撑案 cap=0，调色板案 cap=1，两端不推进 tick。观察器只记录真实 world 写入返回成功且调用栈带 `NaturalBeeNests.generate` 与 `GameRegistry.generateWorld` 的巢；不替生产放巢、造 tile、写蜜蜂 NBT、保存或重载调色板。写端唯一人为准备为地形支撑、固定开口及竖向调色板。

写端原生保存、flush 后直接读 `.mca` 的已填充标志、方块元数据、tile/住民和 palettes；冷端在 `loadChunk` 前直接读同一已存原始证据，不补块、不保存、不复演新世界。之后通过保存好的 `level.dat` 实际注册表和 `loadChunk` 恢复。回执要有两进程退出 `0/0`、同一 run ID、不同 JVM、匹配的八行 live/raw/cold 数据、目标块真实生产写记录 `7/0`、负对照为零、且 `level.dat` 和**全部** `.mca` 文件集合和 SHA-256 完全未变。Java 同时校验生成器/支撑器从 staging 的 R60 JAR 加载，FFD 调色板管理器/下界区块生成器从官方依赖加载。

## 主窗：只重建同一个探针，不重建 R60

以下均从现有唯一工作树和验证根运行；须等共享构建和 `rb-active-instance` 槽空闲。实际使用只有一个存档（主世界 + 下界）、一个槽、两个依次退出的 JVM。不是普通专服启动，不写 EULA、不开游戏端口或客户端。

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$s = "$r\src\naturalNestSmoke"
Set-Location -LiteralPath $r
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$s\run.init.gradle")
.\gradlew.bat @flags naturalNestSrgProbeJar -x compileJava
if ($LASTEXITCODE -ne 0) { throw 'R60 natural nest sidecar build failed' }

$port = "$v\inputs\resourcefulbees-1.12.2-r60-48e333dd.jar"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$b\natural-nest-probe\srg\rb-natural-nest-probe.jar"
$probeSha = (Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant()
python -B "$s\run.py" --scope r60-habitat-wax --expected-probe-sha256 $probeSha `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --port-jar $port --probe-jar $probe --ffd-jar $ffd --scratch "$v\run" `
    --receipt-name 'natural-nest-habitat-wax-ffd171-r60-replay.json'
if ($LASTEXITCODE -ne 0) { throw 'R60 natural nest smoke did not pass; see receipt/failure logs' }
```

R60 成品 SHA-256 `48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c`；`NaturalBeeNests.class` `2f5d0f46f220a6e38b392eab579d9b3947405b86b0353e4be556f310e4ded7c9`、`NestTerrain.class` `1c83aa62fdf0e235a12dbca3a1ee87b4272562e0990d25d71485be34f398e1d2`；FFD **1.7.1 / 9983436** `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。探针用本次主窗构建的 SHA（不是 R16 旧 JAR）。每个 JVM 沿用 240 秒上限；失败后换新回执名，保留原失败日志。仅在确认子进程已经结束且已有回执后回收槽。

## 已证／待证

- 离线已过：Java 8 编译五份侧车源；用现有映射与缓存 SpecialSource 隔离改名，`javap` 检查两 world override 的 SRG `func_180501_a`、冷端磁盘 `loadChunk`、Anvil 读 API；R60 与新 SRG 结构前检接受，相邻 R59（虽两类相同）因整包 SHA 被拒；官方 mapped FFD 的纯 seed sampler 给固定下界列 `nether_wastes/nether_wastes`。无实例、无世界启动、无 Gradle；隔离临时文件已回收。
- 回执契约：`python -B D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\naturalNestSmoke\test_r60_contract.py` 11 项，原 `test_run.py` 11 项；都是离线检查，不是验收回执。
- **证据边界：** 实际 population、两进程退出和 Anvil 冷读取下节的正式回执。样点为固定工程夹具，不是自然蜡木地形、垂直层天然分布、生成率、26.3 对种或普通 TCP 登录的证据。未重复已签两份 mapped 专项，不把它们当 stock PASS。

## 主窗 R60 验收

首场 [-01 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/natural-nest-habitat-wax-ffd171-r60-01.json) 的 JVM 确认退出 `1`，写端在 `CodeSource` 使用不透明 `jar:file:…` 的校验阶段停止，没有采集生成场景。新版只调整验证入口，从 `JarURLConnection` 获取实际归档路径并仍核对 staging 文件、类名及官方 FFD 来源；保持真实 population 和所有冷读判据。

新版 [-02 正式回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/natural-nest-habitat-wax-ffd171-r60-02.json) SHA-256 `fdc11285b987f2a7d0042a28c24f742edada198002c5a1217ad74c25e5bedf70`。侧车 `rb-natural-nest-habitat-wax-r60-srg-02.jar` SHA-256 `612f0ec62aafc7d82dcb36dc85244e17ac5c41d48a83eb8c6c5c6ed6ab616a7c`。同槽两个 JVM 均确认退出 `0`。原生写端 7 次有效写入：两种蜡木各三轴均生成，蜡木木板阴性保持空；下界巢按低层取得绯红菌岩材质，住蜂按高层为诡异菌蜂。冷读原 Anvil 的八行全部一致、零写入，`level.dat` 与七个 `.mca` 的文件集合及散列不变。主窗再从归档两个 witness 独立运行回执合同通过；唯一实例已回收。
