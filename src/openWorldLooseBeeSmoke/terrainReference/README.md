# 固定 26.3 Plains 盲地形勘察

本诊断为 [双端松散野蜂协议](../reference/README.md) 生成独立的 `rb-open-world-loose-bee-terrain/v1` 原始地形，`side=reference`。它与 [Forge 勘察](../terrainForge/README.md) 使用同一 seed `1313166164` 和协议 SHA-256 `f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6`。侧挂 mod 只包含采集代码，沿用固定 `26.3`、NeoForge `26.3.0.46-beta`、RB `2.0.1-alpha.1`、Olympus `1.9.5` 和现有离线 classpath。宿主复用 [source-rebuild 预检](../../colonyGuiSmoke/reference/preflight.py) 对 RB 展开的 classes/resources 逐项核对，与固定 JAR 的哈希一起归档。JVM 核验实际活动 mod 及 patched、NeoForge、Olympus、探针的来源和哈希，并报出 RB 类目录给宿主比对。

## 采集与分母

- 在独立 fresh Normal 生存档创建时，用原生 Overworld 的 `LevelEvent.Load`，在 `MinecraftServer.createLevels` 的出生点初始化前采集。采集入口和结束都要求未初始化、server tick/game time 为 0、Overworld chunk holders 为 0。只走该世界 `NoiseBasedChunkGenerator#getBaseColumn` 和其 `RandomState`。每次从 `-64..319` 内找最高的非空气状态，包含流体表面。中心脚下要求无流体、原生完整碰撞方块，脚/头两格要求空气、无流体、空碰撞。形状仅能读取已经测得的同列三格。地形状态缺失、查询需要额外上下文或中心脚/头越界都会停止采集。
- 生境使用世界自己的 `BiomeManager` zoom seed，通过 `withDifferentSource(level::getUncachedNoiseBiome)` 调用固定引擎的 3D lookup。中心查脚部 Y，52 格各查实测表面方块 Y。原生 resolver 直接取噪声 quart 生境，所以勘察本身可以保持零 chunk holders。噪声柱的 aquifer、地表高度和生境由 26.3 引擎计算。该阶段早于地表规则、雕刻、结构地形修饰和特征装饰，实地脚位、表面状态与路线留给后续真人核查。
- 候选为冻结的 81 个 X/Z，按 `(x²+z², z, x)`。逐处读中心，再以 Z 外层、X 内层读圆内全部 52 格。围窗至少 `39/52` Plains，且中心脚部是 Plains、几何 `dry_clear`，即停止于首次合格处。任何未合格的中心也要读完其 52 格。完整无候选需要 `81 × 52 = 4,212` 格和 81 个中心，包含重叠列在各候选中的原始记录。所有列均纳入原始见证。输出前缀和字段由冻结的 `select_anchor` 复核。
- 探针只读取地形，没有种群、巢、实体或出生点读口。创建世界的客户端走原生启动流程，采集结束后请求客户端正常停止。原版可在结果写出后继续少量启动或保存工作，因此本端凭采集前后边界和进程回执验收，回收时仅保留证据文件。该勘察档始终一次性使用。

| 回执状态 | 对比口径 |
| --- | --- |
| `ANCHOR_READY` | 报候选序号、脚部 XYZ、该候选的 Plains 格数 `/52`，只作为同侧窗口输入 |
| `UNAVAILABLE` | 所有 81 处均完成，冻结选框耗尽，缺窗口锚点 |
| `FAIL` 或前检拒绝 | 来源、几何、协议、JVM 退出或归档未通过。保留失败边界，暂停选锚 |

两代引擎的噪声、地表阶段和生境算法各自固定。同 seed 保证两份预先约定的输入，跨版本对照的是同一顺序、窗口与分母，各侧锚点及其 Y 可不同。结果只覆盖锁定的候选框和采集时点。真人到场后仍按各侧窗口 recorder 核对原版路径、加载后的地形与生境。失败保持原锚点并记录不可用。

## 离线检查与独立打包

以下命令都可与实机槽无关地运行。`build` 只调用 Java 25 的 `javac`、`jar` 和两个离线验证类。scratch 位于既有 `$v\tmp`，结束校验身份后回收。`check` 只读缓存和协议。`build` 的默认结果仅为离线检查状态及 JAR 哈希。`--jar-out` 独占写入既有验证 `tools` 下的指定路径，已有文件时应先核对哈希并复用。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$t = "$repo\src\openWorldLooseBeeSmoke\terrainReference"
$ref = "$repo\src\openWorldLooseBeeSmoke\reference"
$forge = "$repo\src\openWorldLooseBeeSmoke\terrainForge"
$java = 'D:\java25'
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$jar = "$v\tools\rb26-open-world-loose-bee-terrain.jar"
$sha = '1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8'
$pins = @('--java-home', $java, '--client-jar', $client)
python -B "$t\run.py" check @pins
if ($LASTEXITCODE) { throw 'Fixed 26.3 preflight failed' }
python -B -m unittest discover -s $t -p 'test_*.py' -v
if ($LASTEXITCODE) { throw 'Terrain runner contracts failed' }
if (-not (Test-Path -LiteralPath $jar)) {
    python -B "$t\run.py" build @pins --jar-out $jar
    if ($LASTEXITCODE) { throw 'Terrain sidecar build failed' }
}
if ((Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash.ToLowerInvariant() -ne $sha) {
    throw 'Scout JAR differs from the frozen offline build'
}
```

已通过固定缓存 JDK 25 编译、精确 JAR payload、原生调用边与事件时序、地表边界和缺失状态夹具，以及冻结 `select_anchor` 对 Java 生成的首个合格前缀和 81 处耗尽夹具的交叉核验。Python 的 10 项测试覆盖来源、启动参数、退出 PID、marker、篡改、归档和耗尽拒绝。离线打包约 6–7 秒。夹具只在 scratch 或内存运行，正式地形与实机回执待下节采集。

## 主窗串行运行与归档

源码和离线制品哈希已冻结。主窗在 Forge 端退出并确认 `$v\run\rb-active-instance` 空闲后，选新的回执名运行。盲勘察只用既有槽，沿用现有隔离桌面启动包装器。它给 JVM 420 秒和最长 30 秒的终止确认，外层 480 秒。实际耗时和首个锚点待实跑。真人窗口仍走 [可见桌面流程](../reference/README.md)，以后另起独立 fresh 存档。

```powershell
$name = 'rb26-loose-terrain-plains-01'
$archive = "$v\receipts\$name"
python -B "$t\run.py" run @pins --probe-jar $jar --probe-sha256 $sha --receipt-name $name
if ($LASTEXITCODE) { throw 'Terrain scout failed; check receipt or retained slot' }
python -B "$t\run.py" verify --receipt "$archive\receipt.json"
if ($LASTEXITCODE) { throw 'Terrain scout receipt rejected' }
$referenceTerrain = "$archive\terrain.json"
python -B "$ref\verify.py" anchor --side reference --scout $referenceTerrain
if ($LASTEXITCODE) { throw 'Frozen reference anchor contract rejected the terrain' }
```

`receipt.json` 绑定 `terrain.json`、`terrain-source.json`、`protocol.json`、`preflight.json`、`java.args`、`spec.json`、`client.log` 和 `desktop.txt`。Java 的 `BEGIN` 与 `COMPLETE` 绑定 run ID、探针 SHA、原始地形 SHA、状态及候选数。验收还需同一 JVM 的 PID 和退出 `0`，来源与出入边界吻合。退出已确认且证据已归档才按槽身份回收。失去退出确认或归档失败时保留原槽。`run.py verify` 读取归档并复核账本和记录下来的启动边界。直接调用 `anchor` 仅重算协议选点。完整 `UNAVAILABLE` 在两条命令都返回 0，调用者按状态判断是否进入配对。

## 双端交接

先用 Forge 的 `run.py verify` 核验已完成的真实 Forge 回执。以下 `$forgeReceipt` 请设为主窗使用的实际回执文件，示例名来自 Forge 勘察说明。只有两个 `anchor` 都返回 `ANCHOR_READY`，才用两份已归档原件和各自的**窗口 recorder**（下列 `$forgeWindow`、`$refWindow`）制作计划。现代窗口 JAR 的离线导出命令见[窗口文档](../reference/README.md#离线执行本次已运行的路径)。

```powershell
$forgeReceipt = "$v\receipts\open-world-forge-plains-loose-terrain-01.json"
$forgeTerrain = [IO.Path]::ChangeExtension($forgeReceipt, '.terrain.json')
python -B "$forge\run.py" verify --receipt $forgeReceipt
if ($LASTEXITCODE) { throw 'Forge terrain receipt rejected' }
python -B "$ref\verify.py" anchor --side forge --scout $forgeTerrain
if ($LASTEXITCODE) { throw 'Frozen Forge anchor contract rejected the terrain' }
$forgeWindow = "$v\port-build\build\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar"
$refWindow = "$v\tools\rb26-open-world-loose-bee-probe.jar"
$pair = "$v\receipts\loose-bee-plains-pair-01"
$prepare = @"
from hashlib import file_digest
from pathlib import Path
import subprocess
import sys
from uuid import uuid4

verify, forge_terrain, reference_terrain, forge_window, reference_window, destination = map(Path, sys.argv[1:])
def cli(*args):
    return subprocess.check_output([sys.executable, '-B', str(verify), *map(str, args)])
def write(name, raw):
    path = destination / name
    with path.open('xb') as handle:
        handle.write(raw)
    return path
def plan(side, terrain, window):
    run_id = uuid4()
    with window.open('rb') as handle:
        probe = file_digest(handle, 'sha256').hexdigest()
    return cli('plan', '--side', side, '--scout', terrain, '--run-id', run_id,
               '--world', f'rb-loose-{side}-{run_id.hex}', '--probe-sha256', probe)

forge_raw = plan('forge', forge_terrain, forge_window)
ref_raw = plan('reference', reference_terrain, reference_window)
destination.mkdir()
f = write('forge-plan.json', forge_raw)
r = write('reference-plan.json', ref_raw)
b = write('forge-binding.json', cli('bind-forge', '--scout', forge_terrain, '--plan', f))
result = cli('check-pair', '--forge-plan', f, '--forge-scout', forge_terrain, '--forge-binding', b,
             '--reference-plan', r, '--reference-scout', reference_terrain)
write('pair-check.json', result)
sys.stdout.buffer.write(result)
"@
python -B -c $prepare "$ref\verify.py" $forgeTerrain $referenceTerrain $forgeWindow $refWindow $pair
if ($LASTEXITCODE) { throw 'Loose bee window plans were not paired' }
```

预期配对返回 `PAIR_PLANS_VALID_NOT_OBSERVED`。两侧 terrain 对照以候选序号、各自的脚部 XYZ 和 `Plains/52` 为准。真实野蜂随机到达仍以两个独立的人类驻点窗口的签收回执计算。任一端的地形耗尽或路径不可用都只记录该侧原因。


## 主窗现代端实测

`rb26-loose-terrain-plains-01` 启动和 `verify` 均退出 `0`，固定 `select_anchor` 重算同为 `UNAVAILABLE`，81 个候选与 4,212 格围窗完整耗尽。原始 `terrain.json` SHA-256 `9d5f0e812fc97988016f4e78cfcb40da3915164c56ced05b53b2da120318c00a`。JVM 的观测前后保持零世界时钟、零区块 holder，且出生区未初始化。[回执](../../../../../work/forge-validation/receipts/rb26-loose-terrain-plains-01/receipt.json) SHA-256 `3ec30217698eed2c62961a09e7c58399df73091b3219ab30c08db09466759fde`。

Forge 同协议已经选出锚点 `(-256,64,256)`，42/52 格为 Plains。本轮现有两端结果无法配成同种子野蜂窗口。保留这次固定选框及现代无锚点结果，后续额外种子组依自己的预先冻结输入另立回执。
