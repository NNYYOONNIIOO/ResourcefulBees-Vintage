# Stock Forge 2859 SRG：标准专服双 JVM 验收

这个入口不是 ForgeGradle `runServer`/`runClient`，也不是 no-EULA 报文探针。服务端直接 `java -jar` 启动 Forge universal 的 **`ServerLaunchWrapper` → `FMLServerTweaker` → `MinecraftServer.main` → `DedicatedServer`**；真实客户端由另一个 JVM 通过 stock `LaunchWrapper` + `FMLTweaker` 启动。两端只加载 reobf 发布 JAR、官方 FFD **1.7.1 / 9983436 原始 SRG JAR**、本侧独立 SRG 见证 JAR。服务端只绑定回环地址，禁用在线认证、query、RCON；不接入真实服、真实客户端目录或已有世界。

## 1. 只读检查已有缓存

从仓库根目录运行。`inspect` 不检查/声明 EULA，不占用槽，不创建目录，也不启动 Java、Gradle 或安装器。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$runner = 'src/dedicatedSmoke/run-stock.py'
python -B $runner --validation-root $v inspect
```

| 输入 | 已验证来源 |
| --- | --- |
| Java | `C:\Program Files\Java\jdk1.8.0_202`，Windows x64，可用 `--java-home` 改用其他 x64 Java 8。 |
| Forge 2859 | `$v\inputs\forge-installer.jar`（只读版本/库元数据，不执行）；`%USERPROFILE%\.gradle\caches\forge_gradle\maven_downloader\net\minecraftforge\forge\1.12.2-14.23.5.2859\forge-1.12.2-14.23.5.2859-universal.jar`。服务端 22 个 manifest 库均从本地缓存按 installer SHA-1 验证；暂存时保持相对 `libraries/` 路径。 |
| 原版 1.12.2 | 同一缓存下 `mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar`（暂存名 `minecraft_server.1.12.2.jar`）；`minecraft_repo/versions/1.12.2/{version.json,client.jar}`。已找到 53 个客户端 classpath 输入、3 个 Windows native 归档，以及资产索引的 1,290 个对象。 |
| FFD | `$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar`。SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`；拒绝映射缓存包。 |
| 发布 JAR | 默认 `$v\port-build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar`；用 `--port-jar` 指定本轮发布候选。版本文件名里的 `-dev` 不是映射判据：验收检查发布 manifest、SRG 方法、无 FFD / 见证夹具嵌入。 |
| 两端见证 JAR | 默认 `$v\port-build\build\dedicated-stock\srg\rb-dedicated-stock-{server,client}.jar`。首次缺少时按下节在同一构建目录产出；R73 后续已重建并通过只读输入前检。支持在 `inspect`/`run` 子命令之前显式传入 `--server-probe`、`--client-probe`。映射版、角色颠倒、合并版均拒绝。 |

`INPUTS_READY` 只是输入齐备，`stock_srg_acceptance` 仍为 `false`。缓存或输入缺少即拒绝，不尝试联网、重建 Forge 或改用 dev-mapped 输入。`--gradle-home` 是**读缓存路径**，并不执行 Gradle。

## 2. 主窗口产出两份见证，不运行游戏

共享 Gradle 空闲后，由主窗口在已有构建目录执行这一个构建目标。它复用现有映射编译环境和 SpecialSource 1.8.3，只产出分离的 SRG 见证；不要传开发专服的 `dedicated.init.gradle`。运行时不会用编译用的 FFD 开发映射包。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$v\tmp -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9"
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' `
    '-Dnet.minecraftforge.gradle.test_certs=false' "-Drb.pinnedMaven=$v\inputs\maven" `
    -I "$v\use-verified-ffd.init.gradle" -I 'src/dedicatedSmoke/stock.init.gradle' `
    --project-cache-dir "$v\project-cache" "-PportWorkDir=$v\port-build" dedicatedStockSrgProbeJars
```

若主窗口已在同一外部 `portWorkDir` 构建控制器，保留控制器的 `-I src/colonyGuiSmoke/build.init.gradle`，追加 `-I src/dedicatedSmoke/stock.init.gradle`，在同一次调用请求 `build colonyGuiSrgProbeJar dedicatedStockSrgProbeJars`。stock 聚合任务依赖 `dedicatedStockServerSrgJar`、`dedicatedStockClientSrgJar` 和 `verifyFfdMapping`；不需要 EULA。

再次 `inspect` 应返回 `INPUTS_READY`（退出 `0`）。`stock.init.gradle` 拒绝同时执行 `runServer` 或 `runClient`。若指定其他路径，`--port-jar`、`--server-probe`、`--client-probe` 应放在子命令前，`inspect` 和最终 `run` 使用同一套输入。

## 3. 仅由已授权操作者运行一次

在 Dipper 等测试结束、唯一共享槽已回收后，且操作者已接受并获准为这次运行使用 Minecraft 服务端 EULA，才执行本节。`prepare` 只预留现有 `rb-active-instance` 并创建空服务端目录，**不接受、生成、复制或修改 `eula.txt`**。不要用 dev-mapped runner 的 `prepare` 代替。

```powershell
python -B $runner --validation-root $v prepare
$eula = "$v\run\rb-active-instance\server\run\server\eula.txt"
```

若已接受本次使用，**自行**在 `$eula` 放置一份普通、未重定向文件，含一条精确 `eula=true`（允许空白行和注释，不允许其他属性）。必须显式传入这个绝对路径；其他服/客户端的 EULA 路径、缺失、否定、改动记录均不授权。启动前重验字节，运行期间按 Windows 文件共享模式只准其他进程读取，不准写入或删除；回执记录哈希、不复制文件内容。

```powershell
python -B $runner --validation-root $v run --authorized-eula $eula `
    --receipt-name dedicated-stock-ffd171-r1.json --dry-run
# 确认上面的预检通过后，以下一条命令启动并编排两个 JVM：
python -B $runner --validation-root $v run --authorized-eula $eula `
    --receipt-name dedicated-stock-ffd171-r1.json
$stockExit = $LASTEXITCODE
```

`--dry-run` 不启动也不暂存输入。正式运行需要能打开游戏窗口的 Windows 会话。两个游戏目录都在同一槽内；默认 `127.0.0.1:25567`，可用 `--port` 改用空闲端口。默认 300 秒内等正确的专服就绪文件，提前退出（包括退出 0）、失败或错误端口不启动客户端。就绪后默认 420 秒内须结束两端进程，可用 `--ready-seconds`、`--session-seconds` 调整外层限时（不延长游戏内六分钟 watchdog）。失败时只关闭 runner 自己的 Windows job，保留日志/原槽。

## 4. 回执门槛与证据边界

- `$stockExit == 0` 且 `$v\receipts\dedicated-stock-ffd171-r1.json` 为 `PASS` / `stock_srg_acceptance: true` 才算通过。要求两个 Java 命令均退出 `0`、进程树退出、两份夹具 `PASS`、无 crash report、暂存的双端发布 JAR / 原始 FFD / 本侧 SRG 见证仍匹配输入哈希、授权文件字节不变。
- 同目录归档 `*.server.log`、`*.client.log` 和哈希，且日志要按序证明双端 FML 实际加载了 **Forge 2859、同一发布包、原始 FFD**；物理专服 `CommonProxy` 启动；不同客户端 JVM 的 Forge TCP 登录；同连接 `/reload`；以及登出、恢复客户端内置数据。初版应为 431 mB 水 / 5 青金石，替换版为 723 mB / 7 青金石。缺日志、仅有报文、仅有结果标记、错序均不算通过。
- `stock-log4j2.xml` 只给本次两端配置明文控制台格式，不改 Forge 或生产资源。旧 stock no-EULA Sculk 回执出现过 `%minecraftFormatting` 取代消息正文；这里不依赖该 converter。
- 失败先看同目录控制台日志和回执 `errors`。若无完整回执，或 `all_children_exited` 为 `false`，先人工核对进程退出。runner 从不自动删除槽；按 [已有回收步骤](README.md#回收共享槽) 保存所需证据、确认已退出后再回收，重试用新回执名。
- 已有 `dedicated-ffd171-eight-diagnostics.json` 只证明 dev 的 EULA 拒绝和专服侧内嵌报文（`standard_dedicated_tcp: false`）；`advancement-ffd171-r19.json` 证明相同 stock Forge / 原版服务端 / FFD 的 no-EULA 独立读写探针。两者都不是本次真专服 TCP 登录。

本次只读 `inspect` 已验证缓存和发布候选，缺少的是正式产出的两份见证。离线用 Java 8 `javac` 编译了 server/client/probe，使用同一 MCP→SRG 映射和本地 SpecialSource 1.8.3 成功重映射两份临时见证并通过本 runner 的 JAR 校验；用临时见证再次 `inspect` 得到 `INPUTS_READY`（仍非验收通过），验证后已清理，没有在共享构建目录留产物或占槽。另以本地 Log4j 2.15.0 验证明文日志哨兵、以 Java 8 `FileInputStream` 验证可读已加只读锁的测试文件。真正标准专服及客户端仍待本次授权后验收。

离线单测已通过：stock 9 项、共享 runner 10 项。Java 8 手动编译和重映射已验证，但不等同于运行了 `dedicatedStockSrgProbeJars` 的 Gradle 任务链；由主窗口在合并构建中确认。

```powershell
python -B src/dedicatedSmoke/test_stock.py "$v\tmp" -v
python -B src/dedicatedSmoke/test_run.py "$v\tmp" -v
```

## 主窗口合批构建确认

主窗口在 R28 离线合批执行 `verifyFfdMapping colonyGuiSrgProbeJar dedicatedStockSrgProbeJars` 成功，和已有 R27 reobf 成品配套。标准 `inspect` 返回 `INPUTS_READY`，`stock_srg_acceptance` 仍为 `false`；没有创建 EULA 或启动任何一端。[合批日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/colony-and-dedicated-stock-ffd171-r28-probe-build.log) SHA-256 `cbd9cd8cc8854a72c319ea36a16a9b657fe423427f7175f5057e539312f67f4d`。构建输出的 server 探针 SHA-256 `5216f7e561df878287db8a2ceb2a295d2b1a761fd34a4d6a725c666c48584e07`，client 探针 `4b38e7f3d9731add7603ea070f9f136d21dad0c735ab5d72d7851323eb87d4ae`。主窗复跑了共享 runner 10 项、stock runner 9 项离线测试。
