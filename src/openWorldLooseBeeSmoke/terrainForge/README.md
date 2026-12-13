# Forge 2859 主世界 Plains 盲地形采集

**已完成 Java 8 离线编译、缓存 SpecialSource 重映射、LaunchWrapper 来源测试、SRG 字节码检查和 14 项 runner 测试。** 三组 Java 合成输出均通过冻结的双端 `verify.py`。主窗使用 Gradle SRG 制品完成 Forge 勘察。

## 采集对象与站立边界

- 用 Forge `1.12.2-14.23.5.2859` universal、原版 1.12.2 server、主窗冻结的 Port release 和官方 FFD `1.7.1`（Curse `9983436`）。JVM 重算实际加载的 Forge、Port、FFD 和 sidecar 的 SHA-256。runner 核对原版 server 和冻结协议字节。新进程在共享槽的空 profile 建专用 `blind-plains-scout` Anvil 世界，使用 seed `1313166164`、Normal 原生主世界、结构开启、FFD 默认现代村庄。全程没有玩家、世界 tick 和常规服务器监听，勘察世界结束后随槽回收。
- `WorldServer.init` 用正常 provider。缓存 SRG 的 `ChunkProviderServer.func_186025_d` 先尝试从磁盘加载，缺失时调用 `IChunkGenerator.func_185932_a`，再注册新区块、触发 Load、检查相邻区块是否满足 population。起始 provider 必须空。冻结中心在整 64 方块格，中心 chunk 两轴索引均为 `0 mod 4`；52 个格点的两轴 chunk 偏移均为奇数。全部请求的 chunk 两轴索引同奇偶，任意正交相邻均不在请求集。`Chunk.func_186030_a` 的四个 2×2 条件都缺正交邻居，故采得的是**已生成、装饰前**的原生地形。原版 world-gen 实体生成在 population 内，Forge 的 `GameRegistry.generateWorld` 在原生 population 返回后进入。若加载范围超出请求集、出现预加载、区块替换或任一请求块已 population，整次拒收。sidecar 不安装 transformer、agent 或采样监听器，不调用 population 或刷怪，不读取巢、方块实体或实体样本。
- 地表从 `Chunk.getTopFilledSegment` 的最高 section 顶部扫描到该列最高的非原版空气方块，保留方块 Y 与 chunk 的原生列 biome registry ID。海面可以出现在格点结果里。直接读取 `Chunk.getBiomeArray`，缺项或未注册 ID 会失败，避免 `Chunk.getBiome` 默认成 Plains。候选脚部 Y 为中心地表方块 Y 加 1。`dry_clear` 要求脚下可阻挡移动、非液体、上表面实心、拥有完整方块碰撞盒且非岩浆块，脚和头两个方块是原版空气。碰撞检查只给已读取的三格，遇到需额外方块、方块实体或其他世界上下文的调用即拒绝。缺地形、生境、Y 越界或读取出错均为失败。判据会保守排除部分可站形状，通过的点只证明装饰前的局部净空和支撑。
- 以 `(x²+z²,z,x)` 顺序取 `[-256,256]` 间隔 64 的候选，每处完整读取半径 128 中 52 列。首个 `dry_clear`、中心 `minecraft:plains` 且至少 39 列为确切 Plains 即停止。无合格点时读完 81 处。原始 JSON 只有 `rb-open-world-loose-bee-terrain/v1` 的冻结字段。第一个候选需 53 个不同区块，全框最多 645 块。装饰后的落脚和来路留待真人在新测量存档确认。无法安全到达或原位落脚时，该侧窗口不可用，锚点保持冻结。两侧用同 seed 和同协议独立选点，生成器、生境维度和地表不同，允许命中不同 XYZ。

## 主窗合批构建

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$t = "$repo\src\openWorldLooseBeeSmoke\terrainForge"
$ref = "$repo\src\openWorldLooseBeeSmoke\reference"
$b = "$v\port-build\build"
$j = 'C:\Program Files\Java\jdk1.8.0_202'
$g = "$env:USERPROFILE\.gradle"
$port = "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$b\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar"

$env:JAVA_HOME = $j
$env:GRADLE_USER_HOME = $g
$env:GRADLE_OPTS = '-Xmx3G'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
Set-Location -LiteralPath $repo
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$t\build.init.gradle")
.\gradlew.bat @flags openWorldLooseBeeTerrainForgeSrgJar
if ($LASTEXITCODE) { throw 'Forge terrain sidecar build failed' }
```

合批时加 `-I "$t\build.init.gradle"` 和 `openWorldLooseBeeTerrainForgeSrgJar`。这项只编诊断源码和 SRG 打包，可复用已冻结的生产 JAR。运行输入是 `$probe`。保持勘察与后续 Forge 窗口使用同一个 Port SHA。以下取得当前制品哈希，先与主窗冻结值核对再运行。

```powershell
$portSha = (Get-FileHash -LiteralPath $port -Algorithm SHA256).Hash.ToLowerInvariant()
$probeSha = (Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant()
$pins = @('--gradle-home', $g, '--port-jar', $port, '--port-sha256', $portSha,
          '--probe-jar', $probe, '--probe-sha256', $probeSha, '--ffd-jar', $ffd)
python -B "$t\run.py" check @pins
if ($LASTEXITCODE) { throw 'Forge terrain input check failed' }
```

`check` 只读已有制品、协议和 Forge 缓存，返回 `INPUTS_CHECKED_NOT_OBSERVED`，无须 Gradle、JVM 或槽。

## 主窗单槽勘察与复核

主窗获授权且 `$v\run\rb-active-instance` 空闲时运行，每次选用新的回执名。预算可先排约 5 分钟，实际耗时待测。JVM 硬上限 900 秒，终止确认另给最多 30 秒。`run` 固定使用现有共享槽及 fresh profile。

```powershell
$name = 'open-world-forge-plains-loose-terrain-01'
$base = "$v\receipts\$name"
python -B "$t\run.py" run @pins --java "$j\bin\java.exe" --receipt-name "$name.json"
if ($LASTEXITCODE) { throw 'Forge terrain scout failed; inspect the receipt or retained slot' }
python -B "$t\run.py" verify --receipt "$base.json"
if ($LASTEXITCODE) { throw 'Forge terrain receipt failed verification' }
$forgeTerrain = "$base.terrain.json"
python -B "$ref\verify.py" anchor --side forge --scout $forgeTerrain
```

- 期望 `RB12_BLIND_TERRAIN BEGIN` 与同次 `COMPLETE`、JVM 退出 `0`，原始 JSON 与 marker/hash/候选数/不同区块数吻合。宿主核验 fresh 世界只产生 `session.lock`、原版空目录和已请求 region 内可选的 8,192 字节全零 Anvil 查询头。`level.dat`、玩家文件、序列化结构或已写 chunk 一律失败。确认进程退出并发布回执后，以同一槽身份回收。无法确认退出或发布失败时保留原槽。失败只归档可确认的日志、协议和回执。
- `ANCHOR_READY` 给出 XYZ、52 格中的 Plains 计数、实际候选数和源勘察哈希。`UNAVAILABLE` 表示完整 81 处均未满足，runner 同样返回 0。两者只覆盖盲地形候选和格点。`FAIL` 或提前拒绝输入时停在证据检查，锚点规则照旧。
- 成功的 `$base.json` 绑定 `$base.terrain.json`、`$base.protocol.json`、`$base.forge.log` 和实际输入哈希。归档以后用 `run.py verify` 复核账本与来源，再用 `reference/verify.py anchor` 复核协议选点。单独 `anchor` 只验证内容形状与选点规则。

## 与 26.3 接线

现代侧须先产出并签收其独立 fresh 的真勘察原件 `$referenceTerrain`，格式为同一 `rb-open-world-loose-bee-terrain/v1`，`side=reference`。此目录提供 Forge 端勘察。两份真实勘察都给出 `ANCHOR_READY` 后，用各自**窗口 recorder** 的 SHA、两个新的 run ID 和未用世界名制作计划。把 `$referenceTerrain` 设为签收后实际文件的绝对路径。现代 recorder 下列路径是[既有离线编译入口](../reference/README.md#离线执行本次已运行的路径)的 `--jar-out` 示例，若主窗已放在别处，使用审核过的实际路径。两份计划和 Forge 绑定以 `verify.py` 的原始 UTF-8 stdout 独占写入。

```powershell
python -B "$ref\verify.py" anchor --side reference --scout $referenceTerrain
$forgeWindowProbe = "$b\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar"
$referenceWindowProbe = "$v\tools\rb26-open-world-loose-bee-probe.jar"
$forgeWindowSha = (Get-FileHash -LiteralPath $forgeWindowProbe -Algorithm SHA256).Hash.ToLowerInvariant()
$referenceWindowSha = (Get-FileHash -LiteralPath $referenceWindowProbe -Algorithm SHA256).Hash.ToLowerInvariant()
$pair = "$v\receipts\open-world-plains-loose-pair-01"
@'
import subprocess
import sys
from pathlib import Path
from uuid import uuid4

verify, forge_scout, ref_scout, forge_probe, ref_probe, pair = sys.argv[1:]
forge = pair + '.forge.plan.json'
reference = pair + '.reference.plan.json'
binding = pair + '.forge.binding.json'
command = [sys.executable, '-B', verify]
for output in (forge, reference, binding):
    if Path(output).exists() or Path(output).is_symlink():
        raise FileExistsError(output)

def save(path, *args):
    raw = subprocess.check_output([*command, *args])
    with open(path, 'xb') as destination:
        destination.write(raw)

save(forge, 'plan', '--side', 'forge', '--scout', forge_scout,
     '--run-id', str(uuid4()), '--world', 'rb12loose01', '--probe-sha256', forge_probe)
save(reference, 'plan', '--side', 'reference', '--scout', ref_scout,
     '--run-id', str(uuid4()), '--world', 'rb26loose01', '--probe-sha256', ref_probe)
save(binding, 'bind-forge', '--scout', forge_scout, '--plan', forge)
subprocess.run([*command, 'check-pair', '--forge-scout', forge_scout, '--forge-plan', forge,
                '--forge-binding', binding, '--reference-scout', ref_scout, '--reference-plan', reference], check=True)
'@ | python -B - "$ref\verify.py" $forgeTerrain $referenceTerrain $forgeWindowSha $referenceWindowSha $pair
```

`PAIR_PLANS_VALID_NOT_OBSERVED` 标志计划就绪。主窗按 [Forge 真人单槽](../INTERACTIVE_SLOT.md) 和 [26.3 真人窗口](../reference/README.md#规划中的真人阶段本次未授权未执行) 串行新建两个真实测量存档。真人正常操作和退出后，用主窗归档的实际 witness 路径执行双端验证。

```powershell
python -B "$ref\verify.py" verify --side forge --scout $forgeTerrain --plan "$pair.forge.plan.json" `
    --binding "$pair.forge.binding.json" --witness $forgeWitness
python -B "$ref\verify.py" verify --side reference --scout $referenceTerrain --plan "$pair.reference.plan.json" `
    --witness $referenceWitness
```

野蜂窗口的有效分母仍为每侧一人、一锚点、水平半径 128、6,000 世界 tick（另有 1,200 预热）。原生到达的叠栈、tick 末存在和零到达正控沿用冻结契约。

## 离线自测

用上文绝对路径变量执行，Python 3.11+。JDK 8 检查读取本地 MCP/SRG Forge、映射、FFD 与 release，Java 合成与来源用例使用 Gson、LaunchWrapper 和 Log4j。编译和合成文件位于 `$v\tmp` 的独占子目录，按目录身份回收。测试没有启动 Minecraft、Gradle 或共享实例。

```powershell
python -B -m unittest discover -s $t -p 'test_runner.py' -v
python -B "$t\offline\check_java.py" --jdk $j --gradle-home $g --build $b --port-jar $port --ffd-jar $ffd
```

离线覆盖了 38/39 边界、非 Plains / 不可站中心、完整前缀与穷尽、缺柱失败、冻结 parser、原生区块调用及无相邻请求几何、残缺/篡改 marker、严限世界脚手架和模拟超时下的退出确认。下次须由主窗确认 Forge FML 实际加载、真实 FFD 地形，以及首个锚点或完整穷尽。现代勘察来源和两侧真人可达性仍待现场确认。

## Forge 单槽实测

`open-world-forge-plains-loose-terrain-01` 归档回放为 `ANCHOR_READY`。先按冻结顺序完成 80 个候选和 637 个不同的原生地形区块，首个候选脚部 `(-256,64,256)`，52 个采样格中 42 个为 Plains。JVM 退出 `0`，原始地形的 SHA-256 为 `a4d49bb2703a0f5d584ae2467849dcdfc9aa4731c0a580adfd4e7e71dbcb7074`。[运行回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/open-world-forge-plains-loose-terrain-01.json) SHA-256 为 `281d057e07c1bf6f34e8ab623570310d9f64eb3443c42a5db7b2e401f1144a3e`。同一槽已清理。装饰后是否可达、现代端锚点和真人野蜂窗口须另行实测。
