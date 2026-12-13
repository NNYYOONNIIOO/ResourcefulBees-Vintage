# Forge 1.12.2 R72：八个板块，同一个整合世界

固定 Java 8u202、Forge `14.23.5.2859`、官方 Farmer’s Future Delight **1.7.1**（Curse `9983436`）及 JEI `4.16.1.1013`。只用一个源码仓库和既有 `run/rb-active-instance`；不启动 FFD 1.7.0，不把对应物缺失的 26.3 原版内容带回发布包。

## 已签成品与证据

- 正式 SRG 包 SHA-256 `7601869e258c763b44321e528912821bb8bc32d7ee3a52c64b69151f675fcab7`；独立 SRG 侧车 `a21b7f8e5ce4889cc7afcb51752fc6b2117e7ac5b4a438d1f1c34242e00d4eba`。归档源码 `88c7b85b`；生产与侧车代码在构建至归档间未变（`112336d1` 的 Beepedia 源已纳入该侧车）。对比 R71，全部 1,308 个 `assets/`／`data/` 文件逐字节相同；未打入 26.3 原版资产、FFD 或测试类。
- 正式 `build`／`reobfJar`／`verifyFfdMapping`、侧车 SRG 和 `testCentrifugeJei` 均已通过：主套件 862 通过、2 跳过（864 总计）、JEI 4 项全过、R72 Python 契约 65 项和共用工具 98 项全过。前次蜂蜜罐注册／旧版 Gson／JEI 单测访问的失败已分别修复，未把失败记录算作通过。
- `-01` [最终回执](evidence/parity-ffd171-r72-01.json) SHA-256 `98f03538caa950e4d67b906ab6cab0b569f7df6580a871c3e9504397133261cd`；[原生轨迹](evidence/parity-ffd171-r72-01-trace.json) `9189da4cc31f1899a673527ab0f970cf2770ab35a1d66a8810ead8e84b2974bb`。原生 `/reload` 在刻 56 完成，整合世界观测 `56→456`；八条服务端、两条客户端证据通过，退出 `0`、`PASS_REPLAY`，唯一槽已回收。
- 人工复看两幅原始 1024×768 截图：[离心机 JEI](evidence/parity-ffd171-r72-01-centrifuge.png)（具名木炭悬停、流体和概率组）、[蜂种图鉴](evidence/parity-ffd171-r72-01-beepedia.png)（凋灵蜂 Nether 特性的下界岩悬停）。两幅是 Forge 实拍，不是和 26.3 的双端全帧比较。

## 验收入口

侧车用原生 `/reload` 装入各板块夹具，在同一个 Forge 平地整合存档的八块独立平台上观察连续 400 个世界刻。离心机和 Beepedia 还从真正打开的客户端页面采集数据及 framebuffer 两帧。Python runner 对八个服务端结果及两个客户端结果逐一复核，记录正式包、侧车、依赖、原始证词、PNG 和 Anvil 存档的 SHA-256，确认进程退出后回收实例。测试侧车不会打入发布包。

| 板块 | 实机签收点 |
| --- | --- |
| [信使物流](../../docs/R72_COURIER.md) | 56 格线路、32 格寻路范围；原生派单 `+1`、取装了标记的 16 木炭 `+3`、横跨五列区块后原批货在 `+381` 到达。 |
| [离心机](../../docs/R72_CENTRIFUGE.md) | 八次真实曲柄后产两枚具名木炭和 250 mB 水；纸对照完整保留。JEI 分别复核备选、权重、概率、超大正数液量和真实悬停。 |
| [蜂箱（Bee Box）](../../docs/R72_BEEBOX.md) | 临时巢拒捕；可重复巢用原生交互捕获，潜行收起保留 UUID，重放后站立开采在 `+20` 释放相同 UUID。 |
| [蜂场（Apiary）](../../docs/R72_APIARY.md) | T4 在 `+300` 按出口及输出容量处理空、部分满、全满三态，入库 `8/4/0` 且不抛地；堵口对照延到 `+301` 后释放并入库 8。 |
| [蜂蜜罐](../../docs/R72_HONEYPOT.md) | 原生重载后 `#c:honey` 接收水、拒绝未标记岩浆；逐面验证能力及其模拟，另查桶、蜜瓶、更新 NBT、信号和罐状态。 |
| [蜂种图鉴](../../docs/R72_BEEPEDIA.md) | 重复发现不覆盖时间；读原生玩家 NBT，核对客户端收到同一时间。验证锁定搜索、蜂种／蜂蜜分类切换和 Nether 特性悬停。 |
| [蜜蜂定位器](../../docs/R72_LOCATOR.md) | 原生定位器找到有效煤炭蜂位置；失败的绿宝石蜂重搜先保留旧记录，搜索耗尽后清除。 |
| [破巢附魔](../../docs/R72_HIVEBREAK.md) | FFD 诡异菌柄正例成巢、菌核木及失败概率不成巢；三次都验证末次耐久与普通掉落，清掉掉落实体并恢复共享 RNG。 |

准备平台、直接驱动交互和使用测试数据包不等于自然刷蜂或真人游玩，不签独立专服或跨 JVM 读档，也不把两个页面的 frame 当作与 26.3 全屏逐像素比较。

## 复跑

以下在仓库根运行，沿用原有 `port-build`、`project-cache`、`tmp` 和输入镜像；若运行槽已占用则不另开实例。`--receipt-name` 必须未使用。`$port` 只指向已执行 `reobfJar` 的正式 JAR；不要安装 `$probe` 到玩家环境。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = "-XX:-UsePerfData -Djava.io.tmpdir=$v/tmp"
.\gradlew.bat --offline --no-daemon '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  "-Drb.pinnedMaven=$v/inputs/maven" --project-cache-dir "$v/project-cache" "-PportWorkDir=$v/port-build" `
  -I "$v/use-verified-ffd.init.gradle" -I 'src/r72ParitySmoke/build.init.gradle' -I 'src/jeiCentrifugeTest/test.init.gradle' `
  r72ParitySrgProbeJar cleanTest build testCentrifugeJei reobfJar verifyFfdMapping
if ($LASTEXITCODE -ne 0) { throw 'R72 build failed' }
$port = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$v/port-build/build/r72-parity-probe/srg/rb-r72-parity.jar"
$portPin = (Get-FileHash -Algorithm SHA256 -LiteralPath $port).Hash.ToLowerInvariant()
$probePin = (Get-FileHash -Algorithm SHA256 -LiteralPath $probe).Hash.ToLowerInvariant()
python -B -X utf8 src/r72ParitySmoke/run-release.py run --port-jar $port --probe-jar $probe `
  --port-sha256 $portPin --probe-sha256 $probePin --receipt-name 'parity-ffd171-r72-local.json'
if ($LASTEXITCODE -ne 0) { throw 'R72 native validation failed' }
python -B -X utf8 src/r72ParitySmoke/run-release.py verify "$v/receipts/parity-ffd171-r72-local.json" `
  --port-sha256 $portPin --probe-sha256 $probePin
```

历史回执复核不需要启动游戏或重建 JAR，可在仓库根直接运行；验收保存的是 Anvil 指纹，不是再次打开存档：

```powershell
python -B -X utf8 src/r72ParitySmoke/run-release.py verify src/r72ParitySmoke/evidence/parity-ffd171-r72-01.json `
  --port-sha256 7601869e258c763b44321e528912821bb8bc32d7ee3a52c64b69151f675fcab7 `
  --probe-sha256 a21b7f8e5ce4889cc7afcb51752fc6b2117e7ac5b4a438d1f1c34242e00d4eba
```
