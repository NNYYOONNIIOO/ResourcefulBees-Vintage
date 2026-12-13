# R75 自然出生：交给主窗的单槽清单

**当前停在盲选门禁，不开窗口。** 这是 seed `1313166164`、原框主世界 Plains、Forge 2859 / 官方 FFD 1.7.1（Curse `9983436`）对固定 26.3 的观察。协议原件是 [protocol.json](../openWorldLooseBeeSmoke/reference/protocol.json)，SHA-256 `f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6`。勘察和测量是两件事，不复用存档。以下 `check` / `verify` / `--preflight-only` 都**不占槽、不启动游戏或 Gradle**。凡是真正启动的 `run` 或可见客户端步骤，只能由主窗另获授权后执行。

## 1. 现有输入和现在能跑的命令

2026-12-09 已冷验两端原框归档（不是野蜂观测）：

| 盲勘察原件（下文 `$v` 为既有验证根） | 重算结果 |
| --- | --- |
| `$v\receipts\open-world-forge-plains-loose-terrain-01.json` 及其 `.terrain.json` | `ANCHOR_READY`：第 80 个候选，脚块 `[-256,64,256]`，42/52 Plains。只证明装饰前地形；路线、实际落脚、驻点尚未确认。绑定的是 R50 正式 SRG `fe8a512d…`，不是滚动 R75 包。 |
| `$v\receipts\rb26-loose-terrain-plains-01\receipt.json` 及同目录 `terrain.json` | `UNAVAILABLE`：81 个候选和 4,212 格完整耗尽，无合格锚点；**不是零只蜂**。这一结果不因换 Forge 包而改变。 |

实物和缓存（哈希用独立记录的预期值核对，不能把重算的当前 SHA 直接当预期值）：

| 用途 | 定位 |
| --- | --- |
| Forge Java | `C:\Program Files\Java\jdk1.8.0_202\bin\java.exe`，64 位；SHA-256 `c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47` |
| Forge installer / client / libraries | `$v\inputs\forge-installer.jar`（清单，不投放）；`$g\caches\forge_gradle\maven_downloader\net\minecraftforge\forge\1.12.2-14.23.5.2859\forge-1.12.2-14.23.5.2859-universal.jar`，`$g\caches\forge_gradle\minecraft_repo\versions\1.12.2\client.jar`。`stage-release.py:organize` 从 Forge 安装清单、原版清单和 `$g\caches\modules-2\files-2.1` / `maven_downloader` 解出 **53 个 classpath 文件、11 个 DLL**；原版 assets 用 `$g\caches\forge_gradle\assets` 的 `1.12`，离线核过索引和 1,290 个去重对象。只用这些缓存，不下载。 |
| 现有 R75 正式包 / 窗口 probe | `$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar`（名字虽有 `-dev`，这里是已有 `reobfJar` 产物，`18db036e…`）；`$b\r75-natural-spawn-probe\srg\rb-r75-natural-spawn.jar`（`d277ef54…`，根部 `mcmod.info`，已查 SRG ABI）。见 [R75 原构建日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r75-build.log)。不要用旁边 `*-mcp.jar`，也不要放旧 Forge 窗口 observer。 |
| Forge 旧地形绑定包 / 地形 probe | R50 原件 `$v\tmp\honey-contact-static\forge-r50-control.jar` 仍在，实测 SHA-256 `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`；此包只可解释旧地形归档，不是 R75 正式包。勘察 probe 为 `$b\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar`。 |
| 固定官方 FFD | `$ffd`（见下）；仅此 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。不用映射版、自制补丁、其他 Curse 文件或下载残留。 |
| 26.3 Java / 原版对照 | `D:\java25\bin\java.exe`（`25.0.3+9-LTS`，SHA-256 `bf7c8ebce9af267b8871743f172f01f050fa34c3ed60054a7c20d1fb99bb40b0`）；原版对照 `D:\curseforge\minecraft\Install\versions\26.3\26.3.jar`，以 `$v\inputs\mc-26.3.json` 校验，不直接由这个 JAR 启动。 |
| 26.3 正式输入 / 库 | `$v\colony-controller-ui\source-rebuild-26.3\build`。读取 `moddev\clientRunClasspath.txt`、`clientRunVmArgs.txt`、`clientRunProgramArgs.txt` 和现有依赖，固定 NeoForge `26.3.0.46-beta` / Olympus `1.9.5` / RB `2.0.1-alpha.1`。`libs\resourcefulbees-2.0.1-alpha.1.jar` 是查验基准；实际加载已核对的 `classes\java\main`、`resources\main` 与 `moddev\artifacts\minecraft-patched-26.3.0.46-beta.jar`。资产用 `$v\inputs\assets-26.3-official` 索引 `34`。不从上游目录重建，不用现存游戏账户 profile。 |
| 26.3 探针 | 地形 JAR `$v\tools\rb26-open-world-loose-bee-terrain.jar` 已在。真人窗 JAR `$v\tools\rb26-open-world-loose-bee-probe.jar` 尚未导出；已用 Java 25 离线试编验字节码，SHA-256 `e306432f5e5a2cab3bfbebb84b68f7b933ddd1e0a18e644c9ef27d6365b53b27`。两者不可互换。 |

主窗现在只需在 PowerShell 运行下面这段；不写回执、不创建实例。后续代码块按条件分别执行，不整页连跑：

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = "$repo\src\r75NaturalSpawnSmoke"
$env:TMP = $env:TEMP = $env:TMPDIR = "$v\tmp"
$l = "$repo\src\openWorldLooseBeeSmoke"
$ref = "$l\reference"
$b = "$v\port-build\build"
$g = "$env:USERPROFILE\.gradle"
$java8 = 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe'
$modern = @('--java-home','D:\java25','--client-jar','D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
$port = "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
$probe = "$b\r75-natural-spawn-probe\srg\rb-r75-natural-spawn.jar"
$portSha = '18db036e077713ee31a8752434552eb44c618c15c6b1a82a71fd7a4a66b326b7'
$probeSha = 'd277ef54c556b1cda274274c67d4df24007b55d84971cfb63eab2de918830368'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$forgeReceipt = "$v\receipts\open-world-forge-plains-loose-terrain-01.json"
$refReceipt = "$v\receipts\rb26-loose-terrain-plains-01\receipt.json"
$forgeReceiptSha = '281d057e07c1bf6f34e8ab623570310d9f64eb3443c42a5db7b2e401f1144a3e'
$refReceiptSha = '3ec30217698eed2c62961a09e7c58399df73091b3219ab30c08db09466759fde'
$ffdSha = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
function R75Pins {
    @('--forge-receipt',$forgeReceipt,'--forge-receipt-sha256',$forgeReceiptSha,
      '--reference-receipt',$refReceipt,'--reference-receipt-sha256',$refReceiptSha,
      '--port-jar',$port,'--port-sha256',$portSha,'--probe-jar',$probe,'--probe-sha256',$probeSha)
}
$pins = R75Pins
python -B "$s\handoff.py" check @pins
if ($LASTEXITCODE) { throw 'R75 preflight rejected' }
python -B "$ref\check_offline.py" @modern --preflight-only
if ($LASTEXITCODE) { throw '26.3 cached client rejected' }
```

预期 `PAIR_BLOCKED_NOT_OBSERVED`（退出 **0** 表示冷验完成，不是配对就绪），列 `REFERENCE_NO_QUALIFYING_ANCHOR`、`FORGE_TERRAIN_PORT_SHA_MISMATCH`。`check` 经既有两个 terrain receipt verifier 核对归档字节；也核对实际 Port、窗口 SRG 和官方 FFD。`LAYOUT_NOT_LAUNCHED` 只表示 26.3 参数可渲染。`prepare` 在任一 blocker 存在时退出 **2**，不写计划；不会因只找到 Forge 锚点就运行。即便用 R50 原件精确匹配旧勘察，也只消除 Port 不匹配，不能给现代补点。不要把 ring/multiframe/巢 census/其他 seed 的资料改签为本协议输入，不补造 `dry_clear`，不在测量档找替代点。

## 2. 之后若授权补盲勘察：先 Forge，归档并回收后才到 26.3

**当前现代原框已经完整耗尽，通常无需重跑，不为等待 A/B 空占槽。** 以下是新真实勘察需要时的命令。新 Forge 制品必须另取以同一个 Port SHA 为输入的原框地形回执；不能重用旧坐标并改 SHA。两侧候选各自按 `(x²+z²,z,x)` 枚举 `[-256,256]` 每 64 格的 81 处；整份无跳号，每候选采 52 列；第一处 `dry_clear` 且中心 Plains、至少 39/52 Plains 即停止。只准看地表/生境，不读蜂或巢。Forge 装饰前列生境、现代噪声列和 3D 生境并不证明实地净空。[Forge 勘察](../openWorldLooseBeeSmoke/terrainForge/README.md) 和 [26.3 勘察](../openWorldLooseBeeSmoke/terrainReference/README.md) 是既有 terrain 入口；它们不是现场输入的替代。

```powershell
$slot = "$v\run\rb-active-instance"
$forgeScoutJar = "$b\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar"
$fs = @('--gradle-home',$g,'--port-jar',$port,'--port-sha256',$portSha,'--ffd-jar',$ffd,
        '--probe-jar',$forgeScoutJar,'--probe-sha256','4912d686294cf2363b564aaf727b0d9a62185447bf33a5f968a9ab8eb940bfd4')
python -B "$l\terrainForge\run.py" check @fs
if ($LASTEXITCODE) { throw 'Forge scout input check rejected' }
python -B "$l\terrainReference\run.py" check @modern
if ($LASTEXITCODE) { throw '26.3 scout input check rejected' }
```

如要采 **新 R75 Forge 勘察**，先把本次正式包身份冻结，主窗获单槽授权后使用新回执名：

```powershell
if (Test-Path -LiteralPath $slot) { throw 'Slot retained/busy; do not launch or clean it' }
$fName = 'r75-natural-forge-terrain-' + [guid]::NewGuid().ToString('N')
python -B "$l\terrainForge\run.py" run @fs --java $java8 --receipt-name "$fName.json"
if ($LASTEXITCODE) { throw 'Forge scout failed; inspect its archive/retained slot' }
$forgeReceipt = "$v\receipts\$fName.json"
python -B "$l\terrainForge\run.py" verify --receipt $forgeReceipt
if ($LASTEXITCODE) { throw 'Forge scout archive rejected' }
# Review the result/status. Independently log the admitted receipt hash, then pin that value:
$forgeReceiptSha = (Get-FileHash -LiteralPath $forgeReceipt -Algorithm SHA256).Hash.ToLowerInvariant()
if (Test-Path -LiteralPath $slot) { throw 'Exit/reclaim not confirmed; stop here' }
```

**只在现代原始勘察确有缺失或主窗明确授权一次独立复验时**，才在 Forge 正常归档/回收后的同一槽调用下段。不是失败后调 seed 或再挑一个站点的入口。原有归档绝不覆盖。

```powershell
if (Test-Path -LiteralPath $slot) { throw 'Slot retained/busy; stop here' }
$rName = 'rb26-loose-terrain-r75-' + [guid]::NewGuid().ToString('N')
python -B "$l\terrainReference\run.py" run @modern --receipt-name $rName `
  --probe-jar "$v\tools\rb26-open-world-loose-bee-terrain.jar" `
  --probe-sha256 1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8
if ($LASTEXITCODE) { throw '26.3 scout failed; inspect its archive/retained slot' }
$refReceipt = "$v\receipts\$rName\receipt.json"
python -B "$l\terrainReference\run.py" verify --receipt $refReceipt
if ($LASTEXITCODE) { throw '26.3 scout archive rejected' }
$refReceiptSha = (Get-FileHash -LiteralPath $refReceipt -Algorithm SHA256).Hash.ToLowerInvariant()
if (Test-Path -LiteralPath $slot) { throw 'Exit/reclaim not confirmed; stop here' }
```

两条 `run` 都使用既有独占槽，总是先确认子 JVM 退出、归档证据再按原槽身份回收。留槽或非零退出则停。**退出 0 仍要看 `ANCHOR_READY` / `UNAVAILABLE`**；完整耗尽不产生锚点，未完整/异常不是耗尽。不得并发预约，也不要另建运行根。盲勘察只采地形，其专用引导不用于下面的真人窗口。

## 3. 仅双锚点齐备时，冻结真实队列（仍不开槽）

```powershell
$pins = R75Pins    # 使用已签收的两份 receipt 和预先冻结的真实 JAR pins
$report = python -B "$s\handoff.py" check @pins
if ($LASTEXITCODE) { throw 'R75 archive/pins rejected' }
$gate = ($report -join "`n") | ConvertFrom-Json
if ($gate.status -ne 'PAIR_INPUTS_READY_NOT_OBSERVED') { throw ($gate.blockers -join ', ') }
$refProbe = "$v\tools\rb26-open-world-loose-bee-probe.jar"
$refProbeSha = 'e306432f5e5a2cab3bfbebb84b68f7b933ddd1e0a18e644c9ef27d6365b53b27'
if (-not (Test-Path -LiteralPath $refProbe)) {
    python -B "$ref\check_offline.py" @modern --jar-out $refProbe
    if ($LASTEXITCODE) { throw '26.3 observer offline build/check rejected' }
}
$q = "$v\receipts\r75-natural-window-" + [guid]::NewGuid().ToString('N')
python -B "$s\handoff.py" prepare @pins --reference-probe-jar $refProbe --reference-probe-sha256 $refProbeSha --output-dir $q
if ($LASTEXITCODE) { throw 'Cannot freeze the paired queue' }
python -B "$s\contract.py" check-plan --plan "$q\plan.json"
if ($LASTEXITCODE) { throw 'R75 plan rejected' }
```

没有槽也可单独离线检查 26.3 probe：`python -B "$ref\check_offline.py" @modern`；只有 `--jar-out` 才在现有 `tools` 下独占发布新 JAR。临时编译在 `$v\tmp`；不要把系统 TEMP 或现有游戏实例当工作目录。

`QUEUE_FROZEN_NOT_OBSERVED` 写入新 `$q`：`queue.json`（原勘察回执路径、SHA、JAR pins、顺序、原件哈希）、源 `forge-scout.json` / `reference-scout.json`、原协议、两侧 base plan、`forge-binding.json`、R75 的 `plan.json` 和 `pair.json`。保留原 terrain 回执包与日志；主窗独立记录 `queue.json` 的 SHA。`forge-plan.json` 仅是盲选绑定，Forge 实际装载 **`plan.json`**；26.3 实际装载 **`reference-plan.json`**。两 run UUID/存档文件夹不同。队列工具没有 launch 子命令；不生成 witness、宿主回执或分布表，也不认证操作者。

在冻结时独立记下 `(Get-FileHash -LiteralPath "$q\queue.json" -Algorithm SHA256).Hash`。每次预约前，从记录取 `$recordedQueueSha`，核对原件并读出真人需要的 `world` 和 `anchor`：

```powershell
if ((Get-FileHash -LiteralPath "$q\queue.json" -Algorithm SHA256).Hash -ne $recordedQueueSha) { throw 'Queue SHA changed' }
$queue = Get-Content -LiteralPath "$q\queue.json" -Raw -Encoding UTF8 | ConvertFrom-Json
if ($queue.status -ne 'QUEUE_FROZEN_NOT_OBSERVED' -or ($queue.order -join ',') -ne 'forge,reference') { throw 'Invalid queue order or status' }
foreach ($name in 'protocol.json','forge-scout.json','reference-scout.json','forge-plan.json','reference-plan.json','forge-binding.json','plan.json','pair.json') {
    if ((Get-FileHash -LiteralPath "$q\$name" -Algorithm SHA256).Hash -ne $queue.files_sha256.$name) { throw "Queue input changed: $name" }
}
foreach ($jar in $queue.forge_port,$queue.ffd,$queue.forge_probe,$queue.reference_probe) {
    if ((Get-FileHash -LiteralPath $jar.path -Algorithm SHA256).Hash -ne $jar.sha256) { throw "Pinned JAR changed: $($jar.path)" }
}
foreach ($name in 'plan.json','reference-plan.json') {
    Get-Content -LiteralPath "$q\$name" -Raw -Encoding UTF8 | ConvertFrom-Json | Select-Object world,anchor,run_id
}
```

## 4. 现场可见窗：先 Forge，正常退出并归档后才运行 26.3

1. **主窗**核对 `queue.json` 及所有 `files_sha256`、实际 JVM 与 JAR/库 SHA，确认确有可见 Windows 输入桌面和在场操作者。用 [`runtime_slot.py`](../smoke/tools/runtime_slot.py) 的 `reserve_runtime(Path($v) / 'run')`（Python 中 `$v` 为上面的绝对路径）原子预约 **`$v\run\rb-active-instance`**，保留 `(runtime, identity)`。每侧分别预约；**不在 Forge 窗口结束时自动续到现代端**，由主窗确认归档再明确预约下一段。同场 `Test-Path` 只是预检，不是锁；槽已存在即停，不读/删他人的实例。只在该槽建新的 `home`、`tmp`、本侧原生客户端目录。`HOME/USERPROFILE/APPDATA/LOCALAPPDATA` 和 `TMP/TEMP/TMPDIR` 指回自有槽目录，清除继承 `CLASSPATH`、`JAVA_TOOL_OPTIONS`、`JDK_JAVA_OPTIONS`、`JDK_JAVAC_OPTIONS`、`_JAVA_OPTIONS`。
2. **Forge** 使用 [stock 单槽接线](../openWorldLooseBeeSmoke/INTERACTIVE_SLOT.md#2-有授权才可写入预备同一个槽) 的现有 `stage-release.py` 函数，不运行它的 fixture CLI。用 `organize(Path($g), Path($v) / 'inputs/forge-installer.jar', runtime / 'client')` 生成本槽 `natives`、classpath、asset index；建 `client/mods` 后用 `stage` 普通拷贝，只投放被冻结的 Port、`$ffd`、R75 SRG observer。核对拷贝 SHA 与冻结包，且 `$ffd` 的 SHA 必须等于 `$ffdSha`；核对 organizer 返回的**实际** universal SHA `bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d`、原版 client SHA `8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f`、installer SHA `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76`。不传旧 `rb.openWorldLooseBee.*` 属性。以下是原 argv 的具体替换（`profile=runtime/'client'`、`home/tmp` 为自有槽子目录，`cp,natives,assets,index,forge` 来自 `organize`，`java8` 来自 §1）；把 `$q\plan.json` **原字节**独占拷贝到 `runtime/'plan.json'`，`runtime/'witness.json'` 必须不存在：

   ```python
   argv = [str(java8), '-Xmx2G', '-XX:-UsePerfData',
           f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
           f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
           f'-Dnet.java.games.input.librarypath={natives}', '-Dforge.logging.console.level=info',
           f'-Drb.r75NaturalSpawn.plan={runtime / "plan.json"}',
           f'-Drb.r75NaturalSpawn.witness={runtime / "witness.json"}',
           '-cp', ';'.join(map(str, cp)), forge['mainClass'],
           '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
           '--version', forge['id'], '--versionType', 'Forge', '--gameDir', str(profile),
           '--assetsDir', str(assets), '--assetIndex', str(index),
           '--username', 'RBLooseBeePilot', '--uuid', 'd1a75b0b7f844c01ae7ae19ff13b4115',
           '--accessToken', '0', '--userType', 'legacy']  # existing local-only test session
   ```

   由已登录的**可见输入桌面**直接以该 argv、净化的 env 和 `cwd=profile` 启动并保留真实 JVM 句柄、PID、合并控制台 stdout/stderr。不要用 private desktop、服务、headless server 或 fixture verdict runner。主窗被动看日志，不替人按键。Forge 日志为 `RB_R75 PLAN_FROZEN <run_id> <plan_sha256> <pid>` → `RB_R75 WINDOW_START <run_id> <first_total_tick>` → `RB_R75 WINDOW_COMPLETE <run_id> <witness_sha256>`。`PLAN_FROZEN` 不是已经开测量窗。
3. **26.3** 仅在 Forge 的 JVM 正常退出、证据归档冷验且原槽身份已回收后再预约。同一槽使用 `game` 及其空 `mods`，不继承 Forge 档或旧 controller fixture。重跑 `python -B "$ref\check_offline.py" @modern --preflight-only`，按 `LAYOUT_NOT_LAUNCHED` 的 `argvfile`、`spec.executable`/`args`/`cwd`/`environment`、`options` 与 `observer` 投放：槽根 `java.args` 为该 `argvfile` 的 **UTF-8 无 BOM**，`game/options.txt` 为 10 render / 10 simulation / 保持失焦暂停的 `options`，槽根 `plan.json` 为 `$q\reference-plan.json` 原字节，`observer` 处只复制过哈希的窗口 JAR，槽根 `witness.json` 保持不存在。保持现成 `net.neoforged.devlaunch.Main` 入口及固定 classpath，既有 layout 已去除 `rb26.controller.*`。`-Drb26.looseBee.plan=…` 和 `-Drb26.looseBee.witness=…` 已在 main 前；不要附加 Forge 属性、FFD、terrain probe 或其他模组。用相同方法直接在可见输入桌面启动，不使用私有桌面包装器；主窗的 argv 为 `[spec["executable"], *spec["args"]]`，cwd 与环境覆盖取同一个 spec。

   **核实的 26.3 日志：** `RB26_LOOSE_WINDOW PLAN_FROZEN <run_id> <plan_sha256>`（FML load complete、监听器注册后）→ `RB26_LOOSE_WINDOW WINDOW_START <run_id> <first_game_tick>`（真正武装）→ `RB26_LOOSE_WINDOW WINDOW_COMPLETE <run_id>`（已独占写入原 witness）。现代这三条没有 Forge 的 PID/完成哈希参数。PID、退出码、witness SHA 要从同一真实进程句柄和归档字节独立补记，不能从日志猜。`DISABLED`、`WINDOW_ABORTED`、写失败或缺 marker 均不许算窗口完成。

### 必须由真人操作（两侧分别完成）

- 主菜单设视距 **10**（26.3 同设模拟距离 **10**）。在 `Singleplayer → Create New World` 以该侧 plan 的 `world` 创建唯一新档：准确输入 seed `1313166164`、默认主世界/Normal 地形、生存、难度 Normal、结构开、奖励箱和作弊关，绝不开放 LAN。首次打开的存档目录必须和 plan 一致。保留默认原生刷怪/昼夜/天气、自然巢与住蜂上限 2、开发者/赞助者蜂；Forge 还要保持官方 FFD 的现代村庄设置。冻结条件不合格就停，不先在同一测量档试跑再重进。
- 从出生点**正常步行**到冻结的脚块，用原版 F3 核对 `floor(X),floor(Y),floor(Z)`、生境与可站立性，记录实际路线和耗时。不用命令、传送、飞行、搭路、清怪、睡觉、额外玩家或脚本按键；不得从蜂/巢结果挑点。无法安全到达或地形装饰使脚位不成立，就停在不可用。到场自然落地，放开移动键，保持实际 XYZ 不变、客户端前台、不暂停；只等自然晴晨 `[0,1000)`。真正确认 `WINDOW_START` 后等 1,200 预热 + 6,000 观察世界 tick，约 6 分钟只是 20 TPS 下的估计；不缩短、延长或模拟 tick。Forge 在 6,000 观察 tick 每 200 tick 采样一次，共 30 次；每次保存已加载且相交的区块坐标、活体蜂 UUID/物种、巢坐标及住蜂 NBT，26.3 无此 census。两侧的原生蜂／蝙蝠加入只算水平 128 格内，且必须在同一 tick 末复核同 UUID、同对象仍在世界内并存活。
- 主窗从宿主单调钟分段记录：启动→入世 ≤300 秒，入世→安全到达 ≤600 秒，到达→arm ≤1,500 秒，arm→完成 ≤600 秒，正常退出 ≤120 秒。无正常到场、未 arm、扰动、超时或未完成时按失败/不可用归档，不换点、不补样。结束或失败均由真人正常 `Save and Quit to Title → Quit Game`。不得按完成标记直接杀 JVM、抢槽或自动续跑另一侧。

## 5. 保留原件、正常退出后冷复核，再交下一侧

分别保存为新文件：实际 `argv`（26.3 原 `java.args`）、经过核对的 launch spec 与 classpath/asset/JAR/Java pins、原 `plan.json` 字节、冻结 `queue.json`/`pair.json`/协议/绑定/勘察原件与两份原 terrain 归档、同一 JVM 的完整合并 stdout/stderr、原 `witness.json`、主窗的真人路线/可见输入/站位/阶段单调钟记录、PID/子进程零退出和正常退出证据。记录各原件 SHA；不截取或转码日志替代原件，不用 `latest.log` 冒充控制台日志，不把 session 凭据或存档搬入归档。核对 `WINDOW_START` tick 对应原 witness 第一对 PRE/START 的左值（不是去掉预热后的 tick）。Forge 核对日志的同 run/plan SHA/PID 和 witness SHA；26.3 核对同 run/plan SHA、完成时序和独立宿主 SHA/PID。证据落盘并复验、确知 JVM 已退出后，才 `discard_runtime` 回收自己同身份的槽；退出/归档不明就保留。前一侧没结算时，不启动后一侧。

假定主窗把两个原始 witness 分别独占归档为 `$q\forge.witness.json` 和 `$q\reference.witness.json`，直接运行：

```powershell
python -B "$s\contract.py" cold-replay --plan "$q\plan.json" --witness "$q\forge.witness.json"
if ($LASTEXITCODE) { throw 'Forge raw R75 witness rejected' }
python -B "$ref\verify.py" verify --side reference --scout "$q\reference-scout.json" `
    --plan "$q\reference-plan.json" --witness "$q\reference.witness.json"
if ($LASTEXITCODE) { throw '26.3 raw witness rejected' }
```

Forge 用 R75 契约，**不用**旧 Forge `check_forge_window.py` / `verify --side forge`。分别在每侧退出并归档后运行对应那条；不要等待第二侧才冷验 Forge。冷验是原件一致性，不是对真实启动和操作的签收代替。`REPLAYED_EVIDENCE_ONLY` 仅报告这个完成窗口的描述性计数，即使零蜂、零蝙蝠也不做自然生成结论；没有同窗确认蜂/蝙蝠时，不晋级为可比的正控零。26.3 退出 0 可是 `UNAVAILABLE`（确认蜂与蝙蝠都没有，无 `data`）；只有确认原生蝙蝠才允许它把零 RB 作为有正控的单窗描述。预热居民、仅在快照中发现的现存蜂、巢和住蜂不算原生新加入。缺锚点、没真人、缺 witness/退出、未 arm 或中止都不是观察零。即便两端有足够证据，也只比较同 seed、各自盲选站点、相同 tick 预算下的原生入世轨迹；不推每区块 spawn rate、版本等价、自然生成通过，或 26.3 的巢/住蜂数量。
