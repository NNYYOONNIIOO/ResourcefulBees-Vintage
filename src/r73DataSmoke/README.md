# Forge 1.12.2 R73：生成配方与自定义自然生成

固定 Java `8u202`、Forge `14.23.5.2859`、官方 Farmer’s Future Delight **1.7.1（Curse `9983436`）**。只使用原来的一份仓库和一个 `run/rb-active-instance`。两次按顺序启动真实 Forge 客户端与整合服：第二次打开同一原生 Anvil 存档，不另建世界、不启动旧版 FFD。本轮实机不加载 JEI。

## 已签成品与证据

- 制品源码 `dea17f72`；正式 SRG JAR `5470644b6622c389f6ae32350d7d923576814ab2b8f2965faff099066f5e1e41`，独立 SRG 侧车 `131b1f149b2e22de4b0de8560f7625046416757ede9bdec2a7b3e2cd7b1da714`。FFD JAR `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，实际文件的 mod 元数据为 `1.7.1`，包含原生幽匿催化体和幽匿感测体。与 R71 比较，1,308 个 `assets/`／`data/` 条目逐字节未变；不打入 FFD、侧车或新增原版资产。
- 正式 `build`／`reobfJar`／`verifyFfdMapping`、R73 侧车 SRG、离心机 JEI 离线专项均通过：主套件 **873 通过、2 跳过**，JEI **4 通过**，R73 Python **62 通过**，共用工具 **98 通过**。
- [最终回执](evidence/data-ffd171-r73-02.json) `0bd36897d0e643e3fb9fe8eddd6e62e47b09fce3832ec2eb8debc20fa0305d9b`；[原生写入轨迹](evidence/data-ffd171-r73-02-write-trace.json) `7e9aac94a989cca180ab13b2d6aaa25c00d644b632f1792c455fdb7e10cd0557`；[原生重开轨迹](evidence/data-ffd171-r73-02-read-trace.json) `fb6086e49dc87981dbf79efda9b305bc509f7354661e1a47ef20fc9cdb2dbc81`。两个独立 JVM `26492 → 30688` 均退出 `0`；同一玩家与世界 `rb112-r73-data`，写／读刻 `40 → 115`。两个板块均 `PASS`，离线复核 `PASS_REPLAY`，唯一槽已回收。

| 板块 | 已通过的原生场景 |
| --- | --- |
| [自然刷蜂候选和巢](../../docs/R73_WORLDGEN.md) | 正常地形种子 `9983436`。受控 Ocean 的 Forge 候选包含新蜂（权重 37、群大小 2–4）；Deep Ocean 黑名单不生成且不入候选，非目标 Plains 保持原十种候选。实际 `Chunk.populate` 在 `(5239, 224, 5227)` 生成朝西的海晶石巢，含两只自定义蜂（初始计时 `9859/2463`，最短占巢均 `24000`）；下一 JVM 从 Anvil 冷读同坐标、方块、朝向和两条住蜂类型，计时仅正常前进至 `9899/2503`。 |
| [生成命令与工作台](../../docs/GENERATE_COMMAND_1_12_2.md#use-the-generated-ordinary-recipes-r73) | 冷启动八项皆未注册。服务器真实运行 `generate recipe honey`／`honeycomb`，导出六份自定义蜂蜜、两份自定义蜜脾 JSON；当次不改注册表或工作台结果。下一 JVM 加载相同字节，真实工作台取物验证八项扣料、玻璃瓶／桶返还以及玩家背包不多料。保留两种内置配方，拒绝两种错误摆放。两块堆叠蜜脾块取一次只消耗一块，另一块使下一份四枚蜜脾的结果继续预览，不会自动发第二份。 |

`-01` 的首次检查误把堆叠蜜脾块的下一份预览当作应该为空。`162d80df` 更正独立 Python 判定并加入负对照，原 FAIL 未改写；`-02` 用**相同两个 JAR**重新跑两次，以上证据来自新运行。

**验收范围：**原生候选表不是活蜂自然出生或出现率；受控区块不测首批出生区块、真 `/reload` 或重启撤包。真实工作台不是玩家亲自用桌面鼠标操作，也不签 JEI 页面。标准 TCP 专服、真人自然野蜂和固定 26.3 配对对照仍待签；不据此声明全模组 1:1。

## 复跑

在仓库根运行。沿用 `port-build`、`project-cache`、`tmp` 和官方输入镜像，不另开实例；若已有槽则停止。`-D` 的回环代理和短超时用于阻止老 ForgeGradle 在 `--offline` 模式仍进行的网络探测。`--receipt-name` 必须全新。侧车只用于验证，不安装进玩家整合包。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = "-XX:-UsePerfData -Djava.io.tmpdir=$v/tmp -Dfile.encoding=UTF-8 -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=2000 -Dsun.net.client.defaultReadTimeout=3000"
.\gradlew.bat --offline --no-daemon --max-workers=3 '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  "-Drb.pinnedMaven=$v/inputs/maven" --project-cache-dir "$v/project-cache" "-PportWorkDir=$v/port-build" `
  -I "$v/use-verified-ffd.init.gradle" -I 'src/r73DataSmoke/build.init.gradle' -I 'src/jeiCentrifugeTest/test.init.gradle' `
  r73DataSrgProbeJar build testCentrifugeJei reobfJar verifyFfdMapping --console=plain
if ($LASTEXITCODE -ne 0) { throw 'R73 build failed' }
$port = "$v/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$v/port-build/build/r73-data-probe/srg/rb-r73-data.jar"
$portPin = (Get-FileHash -Algorithm SHA256 -LiteralPath $port).Hash.ToLowerInvariant()
$probePin = (Get-FileHash -Algorithm SHA256 -LiteralPath $probe).Hash.ToLowerInvariant()
python -B -X utf8 src/r73DataSmoke/run-release.py run --port-jar $port --probe-jar $probe `
  --port-sha256 $portPin --probe-sha256 $probePin --receipt-name 'data-ffd171-r73-local.json'
if ($LASTEXITCODE -ne 0) { throw 'R73 native validation failed' }
python -B -X utf8 src/r73DataSmoke/run-release.py verify "$v/receipts/data-ffd171-r73-local.json" `
  --port-sha256 $portPin --probe-sha256 $probePin
```

归档冷复核只重新校验两份轨迹和回执，不启动游戏，也不假称还能重开已经回收的世界：

```powershell
python -B -X utf8 src/r73DataSmoke/run-release.py verify src/r73DataSmoke/evidence/data-ffd171-r73-02.json `
  --port-sha256 5470644b6622c389f6ae32350d7d923576814ab2b8f2965faff099066f5e1e41 `
  --probe-sha256 131b1f149b2e22de4b0de8560f7625046416757ede9bdec2a7b3e2cd7b1da714
```
