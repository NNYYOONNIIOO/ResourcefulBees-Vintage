# R74: Forge 原生野蜂位置谓词与资源包重载

**运行端：** Minecraft 1.12.2 / Forge `14.23.5.2859` / Java `1.8.0_202` / 官方 Farmer’s Future Delight **1.7.1，Curse 文件 `9983436`**。没有运行或依赖 FFD 1.7.0。

## 主窗完成的验证

使用正式 reobfuscated Resourceful Bees 包 SHA-256 `30e3c53edc4a4f5336ea702fee1490bf041912a64461a44667db91f553259b8f`，隔离的 SRG 见证侧车 SHA-256 `0428097c4cb00d55550e64cd782c29f70fc6839602287d40bce955fc04dbd834`，官方 1.7.1 FFD SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。回执和完整轨迹分别为：

- [R74 回执](evidence/location-ffd171-r74-local-20261209.json)：Forge 客户端带整合服实际启动并正常退出（exit `0`），正式包、侧车、FFD 文件哈希在启动前后不变；游戏存档和输入运行后已回收。
- [完整原生轨迹](evidence/location-ffd171-r74-local-20261209-trace.json)：世界 `rb112-r74-worldgen`、正常地形 seed `9983436`；开服初始 `ChunkEvent.Load` 在 `ServerStarting` 前的原版 `PotentialSpawns` 候选含 `resourcefulbees:r74_location_bee`（weight `37`，群大小 `2–4`），且只加载的区块数仍为 `1`。受控正向位置和方块／流体／坐标对照均通过。

同一 JVM 内执行五步：初始 dry-air + 准确坐标允许候选；标准 `/reload` 将流体 tag 改为 water 后拒绝；再改为 redstone wire + weight `53` 后，仅匹配目标 wire；提供格式错误的新资源时，命令报告保留前一份有效数据、weight `53` 及位置结果不变；恢复原资源包字节并重载后恢复 weight `37` 与 air 正例。所有阶段维持其他原生蜜蜂候选列表原样。源水和流动水、wire、X/Y/Z 越界均作定向否例。

定向 `CheckSpawn` 只验证位置资格筛选；它不把探针实体加入世界，不是自然出生或出现率测试。世界生成规则不放宽 Forge 的普通实体碰撞／液体碰撞拒绝条件。

## 谓词覆盖与限制

- 位置、维度、群系、光照、天光可见性继续由共用规则解析器判断。
- `block` 支持方块 ID、列表与已解析 tag，方块状态属性，以及部分匹配方块实体 NBT；仅查已加载格。NBT 类型或旧版本无法表达的新 SNBT 结构拒绝该条件。
- `fluid` 使用冻结的 fluid tag 视图，保留流体源态、流动态及 empty ID；测试/候选判断还检查实际 Forge 流体和 FFD 含流体方块状态。不能把标签 ID 本身当成方块或假造流体。
- `smokey` 按固定上游点燃篝火的原生碰撞形状逻辑做有界投影；`structures` 只投影已验证的 Stronghold、Fortress、Monument 原生结构分片。未映射字段不会变成无条件匹配或生成新版结构。
- 数据包标签在开服候选快照及正常 `/reload` 中一起准备；解析失败时保留上一份完整快照。无法投影的单独 modifier 仍会被跳过并记录，不削弱检查。

完整差异范围见 [R74 位置谓词说明](../../docs/R74_SPAWN_PREDICATES.md)、[结构](../../docs/R74_SPAWN_STRUCTURE.md)、[篝火](../../docs/R74_SPAWN_SMOKE.md)、[流体](../../docs/R74_SPAWN_FLUID.md)。

## 回归与复跑

- 一个 Forge 合批完成 `r74WorldgenSrgProbeJar build reobfJar verifyFfdMapping`；Java 全量 **919 通过、2 跳过、0 失败、0 错误**。
- R74 Python 合约回归 **22 项通过**，其中 10 项核查原生条件／数据包场景，12 项核查单槽 runner 的输入锁定、冷重放、轨迹防篡改、失败归档与安全回收；发布证据冷复核 `PASS_REPLAY`。
- [Gradle 回执日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r74-build.log)、[Python 回归日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r74-python.log)、[原生运行日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r74-native.log)保存在现有 `work/forge-validation/receipts/`。只使用 `port-build`、`project-cache`、`tmp` 与一个 `run/rb-active-instance`；没有新建仓库、工作树或游戏实例。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = "-XX:-UsePerfData -Djava.io.tmpdir=$v/tmp -Dfile.encoding=UTF-8 -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=2000 -Dsun.net.client.defaultReadTimeout=3000"
.\gradlew.bat --offline --no-daemon --max-workers=3 '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  "-Drb.pinnedMaven=$v/inputs/maven" --project-cache-dir "$v/project-cache" "-PportWorkDir=$v/port-build" `
  -I "$v/use-verified-ffd.init.gradle" -I 'src/r74WorldgenSmoke/build.init.gradle' `
  r74WorldgenSrgProbeJar build reobfJar verifyFfdMapping --console=plain
```

生成正式与侧车 JAR 后，以其实际 SHA-256 调用 `run-release.py run`；随后 `verify` 本目录回执可不启动游戏地独立重放契约。
