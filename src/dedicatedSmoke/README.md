# Forge 1.12.2 专服 TCP 资源同步夹具

本文是 ForgeGradle **dev-mapped** 路线。用原始 Forge 2859、发布 JAR 和原始 SRG FFD 验收，请走 [stock SRG 专服独立入口](STOCK_SRG.md)。

专服模式走 ForgeGradle `MainServer` → `FMLServerTweaker` → `MinecraftServer.main` → `DedicatedServer`。客户端在另一个 JVM 中走 `MainClient`。两边使用分离的游戏目录和夹具类路径，只有专服在 `RBDedicatedSmoke/datapacks/rbdedicated` 写入 world pack。共享的 `state` 目录用于就绪、触发重载和汇总结果，资源数据走 Forge TCP。夹具独立于发布 JAR。

## 固定输入

使用 Java 8、Forge `14.23.5.2859` 和官方 Farmer’s Future Delight **1.7.1**（CurseForge 文件 **`9983436`**）。原始 SRG JAR 的 SHA-256 是 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。主构建的 `verifyFfdMapping` 要求编译与运行类路径解析到 `9983436_mapped_snapshot_20171003-1.12`，并拒绝字节仍与原包相同的 JAR。`runServer` 和 `runClient` 沿用主构建的暂存逻辑。专服、客户端和报文探针都检查 FML 实际加载的是本侧 `mods/farmers-future-delight-9983436-dev.jar`、版本为 `1.7.1`，并记录 SHA-256、拒绝原包哈希。

以下 PowerShell 命令从当前 checkout 根目录执行。每个使用 Gradle 的终端先运行此段以复用本地镜像和已填充的缓存。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$slot = "$v\run\rb-active-instance"
$tmp = "$v\tmp\dedicated-ffd171"
$mirror = "$v\inputs\maven"
$ffd = "$mirror\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$expectedSha = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
if ((Get-FileHash -LiteralPath $ffd -Algorithm SHA256 -ErrorAction Stop).Hash -ne $expectedSha) {
    throw "Unexpected official FFD SHA-256: $ffd"
}

New-Item -ItemType Directory -Path $tmp -Force -ErrorAction Stop | Out-Null
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:GRADLE_OPTS = '-Xmx2G'
$env:TEMP = $env:TMP = $env:TMPDIR = $tmp
# 将 FG3 在 --offline 下的额外 HTTP 查询限制到回环地址。
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$tmp -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=3000"
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=2', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', "-Drb.pinnedMaven=$mirror",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', 'src/dedicatedSmoke/dedicated.init.gradle')

function Enter-DedicatedSmokeSlot {
    @"
import sys
from pathlib import Path
sys.path.insert(0, 'src/smoke/tools')
from runtime_slot import reserve_runtime
reserve_runtime(Path(sys.argv[1]))
"@ | python -B - "$v\run"
    if ($LASTEXITCODE -ne 0) { throw "Could not reserve $slot" }
}
```

只做编译时，在共享 Gradle 空闲后执行下段。`compileDedicatedSmoke` 会执行映射校验并编译三套夹具。

```powershell
.\gradlew.bat @flags --project-cache-dir "$v\project-cache" "-PportWorkDir=$v\port-build" `
    -PdedicatedSmoke=probe compileDedicatedSmoke
if ($LASTEXITCODE -ne 0) { throw 'Dedicated smoke compilation failed' }
```

## 单槽无 EULA 诊断

每轮复用 `run/rb-active-instance`。`Enter-DedicatedSmokeSlot` 调用共享槽工具原子占槽，遇到正在使用或保留诊断的实例会拒绝。等待占用方退出并回收后再试。负测和报文探针用同一次预留，按下列顺序执行。保留 `-I src/dedicatedSmoke/dedicated.init.gradle` 和每条命令指定的模式。

**负测先跑，不需要预编译、下载新文件或手工暂存 FFD。** Gradle 和 ForgeGradle 配置阶段仍需已有的离线缓存。预期在任务图就绪时拒绝，早于 `verifyFfdMapping`、`prepareRunServer`（包括资源准备）和 `runServer` 的任务动作；若先报依赖缺失，不能记为 EULA 负测通过。不要在槽内预放任何旧 JAR 或原始 SRG 包。

获准启动的任务在依赖完成后、任务动作开始前（`beforeTask`）第二次检查目录与启动条件，再由主构建的 `doFirst` 自动暂存映射 FFD 和开发用 AT。因此本轮生成的 `mods` 不会被自己的 freshness 检查拒绝。`runServer` 仍使用 `MainServer`、`mainClass=net.minecraft.launchwrapper.Launch` 和 `nogui`。只有 `probe` 模式将 `tweakClass` 从 `FMLServerTweaker` 换为 `DedicatedPacketTweaker`。夹具关闭 ForgeGradle 自动退出，以保留 JavaExec 返回后的 PASS 和 EULA 字节检查。

```powershell
Enter-DedicatedSmokeSlot
$slotFlags = @('--project-cache-dir', "$v\project-cache", "-PportWorkDir=$slot")
$serverRun = "$slot\run\server"

# 两种未授权情况：无授权属性、指向正确位置但文件缺失。
foreach ($case in 'no-authorization', 'missing-eula') {
    $auth = @()
    if ($case -eq 'missing-eula') { $auth = @("-PdedicatedSmokeAuthorizedEula=$serverRun\eula.txt") }
    $log = "$tmp\$case.log"
    .\gradlew.bat @flags @slotFlags -PdedicatedSmoke=server @auth runServer 2>&1 | Tee-Object -FilePath $log
    $exitCode = $LASTEXITCODE
    if ($exitCode -eq 0 -or !(Select-String -LiteralPath $log -SimpleMatch 'Refusing to launch: an operator who has accepted the EULA' -Quiet)) {
        throw "Expected the pre-launch EULA refusal: $log"
    }
    foreach ($path in 'eula.txt', 'server.properties', 'RBDedicatedSmoke', `
            'mods\farmers-future-delight-9983436-dev.jar', 'logs\latest.log') {
        if (Test-Path -LiteralPath "$serverRun\$path") { throw "Unexpected server output: $serverRun\$path" }
    }
    if (Test-Path -LiteralPath "$slot\state") { throw 'Unexpected launch state' }
}

.\gradlew.bat @flags @slotFlags -PdedicatedSmoke=probe verifyFfdMapping compileDedicatedSmoke runServer 2>&1 |
    Tee-Object -FilePath "$tmp\probe.log"
if ($LASTEXITCODE -ne 0 -or (Get-Content -LiteralPath "$slot\state\probe-result.txt" -Raw -ErrorAction Stop).Trim() -cne 'PASS' `
        -or (Test-Path -LiteralPath "$serverRun\eula.txt")) { throw 'Packet probe did not pass' }
```

负测应在任务执行前报 `Refusing to launch`、非零退出，并且只可能留下 ForgeGradle 配置阶段创建的空运行目录。`probe` 模式通过专服侧 FML、测试世界和 Netty `EmbeddedChannel` 检查生产登录订阅者发出的 `resourcefulbees` custom payload（discriminator `5`），以及解码后的 trait、flower tag、431 mB 水和三级蜂场 5 个青金石。通过判据为退出 0、`probe-result.txt` 为 `PASS`，且没有 `eula.txt`。探针不执行 `MinecraftServer.main`、`DedicatedServer.init()` 或实际 TCP 登录。结束后按下方步骤回收槽。

## 由已授权的操作者运行真实双 JVM 验收

**仅在你已接受且获准为这次测试使用 Minecraft 服务端 EULA 时提供授权文件。** 下列命令从仓库根目录执行，需要 Windows、Python 3.11+ 和已有的离线缓存。先确认主窗口已完成其他共享槽任务并回收槽；不要同时使用诊断模式的 `Enter-DedicatedSmokeSlot`。`prepare` 原子预留同一个 `rb-active-instance` 并输出预期文件路径，**不创建、复制或修改 EULA**。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$slot = "$v\run\rb-active-instance"
$runner = 'src/dedicatedSmoke/run.py'
python -B $runner --validation-root $v prepare
# prepare 成功后，只有已接受本次服务端 EULA 的操作者才自行在此路径放入记录：
$eula = "$slot\server\run\server\eula.txt"
```

`$eula` 必须是上述位置的普通、未重定向文件，包含一条精确的 `eula=true` 记录（可有空行和注释，不能有其他属性）。不接受指向其他安装目录的路径，也不会替操作者复制、接受或改写文件。命令必须显式传入该绝对路径；runner 只读检查，并沿用 Gradle 的 `-PdedicatedSmokeAuthorizedEula` 启动前、后检查。

```powershell
# 只读预检：核对授权、固定输入和新回执名；不启动，不写证据。
python -B $runner --validation-root $v run --authorized-eula $eula `
    --receipt-name dedicated-ffd171-dev-tcp-r1.json --dry-run
# 仅在确实要启动双 JVM 时执行。需要可打开游戏窗口的 Windows 会话。
python -B $runner --validation-root $v run --authorized-eula $eula `
    --receipt-name dedicated-ffd171-dev-tcp-r1.json
$dedicatedExit = $LASTEXITCODE
```

runner 直接使用已有 Gradle 4.9 发行缓存，以 `--offline --no-daemon` 运行现有 ForgeGradle `runServer`/`runClient`，不下载 Gradle，不改变专服/客户端夹具。两个角色的构建、项目缓存、游戏及临时目录均分开，位于同一个槽内。默认 `127.0.0.1:25567`，可用 `--port` 选其他空闲端口；服务器关闭在线验证、query 和 RCON。预检校验原始官方 FFD 1.7.1 `9983436`；主构建及两个夹具仍要求实际运行的是它的 **开发映射包**。

默认最多等 300 秒（`--ready-seconds`）等专服写入正确端口和 JVM 标识的 `server-ready.txt`。专服提前退出（包括退出 0）、提前给出结果或就绪内容无效时，不启动客户端。就绪后最多再等 420 秒（`--session-seconds`）等待双端结果和进程退出；这两个外层限时不延长 Java 夹具自己的六分钟 tick 限时。超时、失败或中断时 runner 停止自己 Windows job 内的进程（包括后代 JVM），不清理槽，也不停止其他测试的进程。

| 阶段 | 判据 |
| --- | --- |
| 启动 | 标准 `DedicatedServer` 加载指定存档，Resourceful Bees 使用 `CommonProxy`，专服不定义客户端入口点或模组客户端类。客户端使用不同 JVM，连接前使用内置数据。两端日志均记录预期的 FFD 版本、暂存路径和 SHA-256。 |
| 登录 | 专服捕获真实 `PlayerLoggedInEvent`，双端验证同一 Forge MODDED TCP 会话。客户端收到 `rbdedicated:initial`、石英蜂花标签含虞美人且不含兰花、431 mB 水展示和三级蜂场 5 个青金石。 |
| 重载 | 客户端确认初版快照后，专服替换自己的 world pack 并从控制台执行 `/reload`。客户端在同一连接上收到 `rbdedicated:reloaded`，旧 trait 消失，标签切到兰花，水变成 723 mB，青金石变成 7 个。 |
| 断线 | 客户端正常退出世界，观察同一连接的 Forge 断线事件、通道关闭和内置数据恢复。专服观察同一个玩家退出后正常停止。 |

验收必须同时有两份 `PASS`、两个 Gradle 退出码 `0`、Windows job 内进程全部退出、相同的两端映射 FFD SHA-256（且不是官方 SRG 原始字节）、授权文件字节不变。`$dedicatedExit` 为 `0` 且 `$v\receipts\dedicated-ffd171-dev-tcp-r1.json` 为 `PASS` 才算通过。回执附就绪标识、双端退出码/结果、输入哈希和同目录的 `*.server.log` / `*.client.log` 控制台日志哈希（已启动的一侧才有日志）。失败时看回执 `errors` 和控制台日志；原槽下的游戏 `logs/latest.log` 也保留。若没有完整回执，或 `all_children_exited` 为 `false`，必须先人工确认进程退出再回收。

`acceptance: forgegradle-dev-mapped` 只证明开发环境的标准 `DedicatedServer` 真 TCP 登录与重载，**不能充当原版 Forge 发行环境（reobf 模组 + 原始 SRG FFD）的回执**。本 runner 始终报告 `stock_srg_acceptance: false`。`--dry-run` 只输出 `PLAN_ONLY`，两种诊断探针也不替代上述通过条件。

离线测试只运行 Python 替身，使用 `$v\tmp` 下的临时目录，不占共享槽，不启动 Gradle 或游戏：

```powershell
python -B src/dedicatedSmoke/test_run.py "$v\tmp" -v
```

## 回收共享槽

确认本轮占槽的游戏及 Gradle JVM 都已退出后，先保存结果、输入指纹和必要诊断到 `$v\receipts`，再由预留槽的操作者回收。排查失败时保留原槽，重试时清理后复用同一路径并换新回执名。手工清理会移除槽内的授权文件；runner 不会自动回收。固定输入、共享构建目录和缓存留在槽外。

```powershell
$expectedSlot = Join-Path (Resolve-Path -LiteralPath "$v\run" -ErrorAction Stop).Path 'rb-active-instance'
$entry = Get-Item -LiteralPath $slot -Force -ErrorAction Stop
if ($entry.FullName -ne $expectedSlot -or !$entry.PSIsContainer -or
        ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Unexpected slot path' }
Remove-Item -LiteralPath $entry.FullName -Recurse -Force -ErrorAction Stop
```

## 本次迁移验收记录

- 已校验本地原包的 SHA-256，以及原包和缓存映射包的 ZIP CRC 与 `mcmod.info`（`farmers_future_delight`、`1.7.1`、`1.12.2`）。缓存映射包的 SHA-256 为 `ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7`，运行时记录实际映射包哈希。
- 已用 Java 8 `javac` 分别编译 server、client、probe（只读复用缓存的主模组类和依赖，不启动 Forge 或 Gradle）。已核对缓存中 Forge 2859 的运行配置与 Gradle 4.9／ForgeGradle 3.0.197 的任务动作；独立 Groovy mock 覆盖两种缺授权、两种 `doFirst` 暂存顺序、非空目录／错误入口拒绝以及退出后判据。README 的 PowerShell 命令已做语法检查。
- 2026 年 12 月 7 日，主窗口在唯一共享槽通过 `verifyFfdMapping` 和 `compileDedicatedSmoke`。未授权与传入不存在的授权文件两次都在任务动作前拒绝（退出 `1`），均未生成 EULA、服配置、世界、暂存 FFD 或启动日志。
- 同槽 `probe` 模式的实际专服侧 FML 加载了上述映射 FFD `1.7.1`；生产登录监听器发出一份 `resourcefulbees` discriminator `5` 报文（161,981 字节），解码含测试特性、花标签、431 mB 流蜜和三级蜂场 5 青金石。`ffd_biomes` 是 FFD 的无关报文。探针 `PASS`、Gradle 退出 `0`、未生成 EULA；确认已退出后回收共享槽。
- 外部回执 `work/forge-validation/receipts/dedicated-ffd171-eight-diagnostics.json`（SHA-256 `00e5484638fff9c82a81fa2ca5d52db161f313a35330030e81bd1ab16ede69a6`）保留两个拒绝结果、专服报文记录和三份日志哈希。没有初始化正常标准专服或打开 TCP 套接字，不把此证据写成实际客户端登录。
- 待授权操作者验收双 JVM 的专服启动、TCP 登录、同连接重载及断线恢复。
