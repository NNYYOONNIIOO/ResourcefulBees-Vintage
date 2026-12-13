# Forge 1.12.2 发布客户端：双 JVM 回环验证

## Honey Dipper：英文整合端 → 简中 TCP 客户端

`--scenario dipper-chat` 只运行一个新场景，不启动旧资源同步场景。两端都是 stock Forge `14.23.5.2859` 客户端，加载相同的 SRG 本体、探针和未重映射的官版 FFD `1.7.1 / 9983436`。英文主机建空白平坦整合世界，在 `127.0.0.1` 临时监听；访客从自己的 `zh_cn` 游戏目录走真实 TCP 登录，不加载本地存档。不给公网/LAN 开监听、不开专服、不写 EULA、不登录真实账号。此结果不代表标准 Forge 独立服或不同机器的组网已验证。

夹具只布置现场、蜂和访客手中的蜜棒。访客调用原版 `PlayerControllerMP` 的实体交互、方块交互，不伪造 GUI 输入、聊天或网络包。每只蜂先选中，再设置目标，等服务器经实际游戏包返回消息及清除蜜棒选择后才继续：

| 蜜蜂 | 英文主机实际名称 | 简中访客应收到的名字 | 第二次操作 |
|---|---|---|---|
| 默认煤炭蜂 | `Coal Bee` | `煤炭蜜蜂`（嵌套翻译键） | 指定橡木蜂巢 `(8, 64, 10)` |
| 默认 FFD 原生蜂 | `Bee` | `蜜蜂`（FFD 嵌套翻译键） | 指定虞美人 `(7, 64, 9)` |
| 自定义名恰为英文默认名的煤炭蜂 | `Coal Bee` | 字面 `Coal Bee`（不翻译） | 指定煤炭块 `(9, 64, 9)` |

验收需要两端各退出 `0`、独立的 `PASS`、主机三行真实目标与名称状态，以及访客六行按顺序收到的 `SYSTEM` 聊天。访客检查外层消息键、嵌套键或字面名、坐标、实体 UUID/悬停样式和完整简中文本；runner 还要求这六句出现在原版 `GuiNewChat` 的 `[CHAT]` 记录里。夹具不拦截或显示这些消息；共享目录只协调端口、完成状态和取证，访客不会从中读取聊天。这里查的是实连聊天链路和聊天历史，不是截图或像素对比。

### 主窗合批构建

在原合批里加 `-I "$repo\src\networkSmoke\release.init.gradle"` 和 `networkWorldSrgProbeJar` 即可，保留 `reobfJar`。探针和本体为不同 JAR；已有本轮同批 SRG 产物时跳过，不并发开另一份 Gradle。需要单独复现构建时：

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$env:USERPROFILE\.gradle"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-XX:-UsePerfData -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$env:TEMP"
$ga = @('--offline', '--no-daemon', '--console=plain', '--max-workers=2', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-PportWorkDir=$v\port-build", "-Drb.pinnedMaven=$v\inputs\maven",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$repo\src\networkSmoke\release.init.gradle")
Push-Location -LiteralPath $repo
try {
    .\gradlew.bat @ga verifyFfdMapping jar reobfJar networkWorldSrgProbeJar
    if ($LASTEXITCODE -ne 0) { throw 'Forge network probe build failed' }
} finally { Pop-Location }
```

### 主窗串行取证：只跑新场景

同一 PowerShell 变量环境，使用同批 `reobfJar` 产物和新的回执名。只在唯一槽已空闲时运行；两 JVM 同处一个槽的 `host/` 和 `guest/` 独立子目录。复用已有 Gradle 缓存和资产，不下载；两端游戏目录、home、natives 和 TEMP 都在该槽内。

```powershell
python -B "$repo\src\networkSmoke\run-release.py" --scenario dipper-chat `
    --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
    --installer "$v\inputs\forge-installer.jar" `
    --port-jar "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar" `
    --probe-jar "$b\network-world-probe\srg\rb-network-world-probe.jar" `
    --private-launcher "$repo\src\smoke\tools\win_private_desktop.py" `
    --scratch "$v\run" --receipt-name dipper-chat-ffd171-r1
if ($LASTEXITCODE -ne 0) { throw 'Dipper chat failed; inspect the retained runtime before releasing the slot' }
```

成功生成 `$v\receipts\dipper-chat-ffd171-r1\verified-results.json` 及 SHA-256 绑定的双端 TSV、客户端 JVM 日志、启动器日志与 `PASS` 标记。两端退出、证据校验通过并发布后，runner 才释放 `$v\run\rb-active-instance`。失败或超时保留诊断现场，不发成功回执。`host-dipper-state.tsv` 三行绑定英文整合世界的实际名称与目标；`guest-dipper-chat.tsv` 六行绑定访客解包和语言结果。审查时同时检查 `guest.log` 的六条 `[CHAT]` 与 TSV。

### 本地离线核验

```powershell
python -B "$repo\src\networkSmoke\test_run_release.py" -v
```

11 项测试通过，覆盖两角色证据绑定以及错误语言、默认名回退、自定义名误翻译、缺失或重排聊天、未重映射探针等拒绝分支。另用 Java 8u202、缓存的 Forge/FFD 映射依赖编译两份探针源码，再用合编任务同版本的 SpecialSource `1.8.3` 和已有 `createMcpToSrg/output.tsrg` 离线重映射。runner 的 SRG 门槛接受重映射版，拒绝同一探针的 MCP 未重映射版。已核对原版客户端、启动所需库和 natives、资产索引和简中语言对象均在本机缓存。离线编译与重映射产物放在验证目录的 `tmp/network-dipper-offline`，主窗使用合批生成的 SRG JAR 取证。

### R50 主窗发布包实测

英文整合主机和简中访客双 JVM 使用真实 IPv4 回环 TCP，分别退出 `0`。访客六条 `SYSTEM` 消息均进入原生聊天。默认煤炭蜂展示「煤炭蜜蜂」，FFD 默认蜂展示「蜜蜂」，自定义名继续显示 `Coal Bee`。主机的三项实际目标和同一实体 UUID 与访客解包一致。发布 SRG SHA-256 为 `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`，探针为 `ec461c72b5dc7d508ec94a6dde0068a2772e5ee074803fa6da594ae03b61983c`。[回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/dipper-chat-ffd171-r50/verified-results.json) SHA-256 为 `1c5ac5ac3430887204a0f9ee1810e5edfa37daf872f74c3a0bb1eb0da2968eaf`。回执绑定双方 TSV 与日志，发布后唯一槽已释放。标准独立服登入和重载仍单独验收。

## 原有自然喂养／世界资源同步

`--scenario traits`（缺省）保持原来的英文双 JVM 路径。主机用世界数据包将 `#minecraft:flowers` 设为木炭与兰花，再用 `/reload` 替换为空标签；访客查登录、重载、断开后还原，以及原有方块／实体标签、蜂场、机器、育种机和突变视图。

仅维护旧场景时，用上面的构建产物及相同运行参数，去掉 `--receipt-name`、改为 `--scenario traits`，并按旧接口给 `--scratch` 一个新的外部目录（不是现有目录）。旧场景的 `verified-results.json` 留在它的 scratch；本次蜜棒验证无需另跑旧场景。标准 Forge 专服另有[独立夹具和 EULA 授权流程](../dedicatedSmoke/README.md)，不可用本回环结果替代。
