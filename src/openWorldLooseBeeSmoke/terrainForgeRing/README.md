# Forge 外环盲地形：geometry-v2

**这是同一冻结外环的采集器修复，不是新采样。** `open-world-forge-plains-loose-terrain-ring320-r53-01` 已启动 FML 并发出 `BEGIN`，但在首个候选 `(0,-320)` 的首列 `(-48,-432)` 缩到区块 `(-3,-27)` 时，旧 `NativeSurface` 的 `abs(chunk) <= 23` 拒绝了合法请求。进程已确认退出（1）；旧日志和 FAIL 回执保留，无 terrain、无锚点，不是 `UNAVAILABLE`。修复版离线已核验，未由此板块启动 Minecraft。

## 固定输入和修复边界

- 仍用 [原冻结外环](../windowNavigation/outer-ring.json)（SHA-256 `0db0327e3b5af1fdf43c44e53d292e2df0953a5f26ac26855f4cc94cef24c6c8`）和同一父协议、同一 seed `1313166164`、Normal 主世界。在新世界、无玩家、时钟为 0，读原生装饰前的地表/生境和脚下支撑。仍按冻结顺序扫 40 个候选，每处完整 52 列，首个脚部 `dry_clear`、Plains 且 `>=39/52` 才停止。完全耗尽才是 `UNAVAILABLE`。无巢、蜂或刷怪观测，不证明锚点在装饰后可走到。
- `build.py` 只读核验原 81 点 scout JAR（`4912d686294cf2363b564aaf727b0d9a62185447bf33a5f968a9ab8eb940bfd4`）和两份源码，在验证根 `tmp` 生成外环 `BlindTerrain` 和 `NativeSurface`，离线用现存 MCP→SRG 映射转换后者。`NativeSurface` 继续在调用 provider **之前**要求整块对齐及区块同奇偶，改由 frame 的**中心或列精确成员**限定相应调用；不是将坐标方框扩大到 ±432。完整 2,080 次列请求覆盖 628 个唯一列区块，另有 40 个中心区块；总计 668，故旧 cap 645 也不能沿用。新区块 cap 由精确集合得出。没有任何正交请求邻区块，原 provider 已加载数/对象同一性与全量未 population 检查不变。
- 原生地表/生境/净空读取不变。bootstrap、LaunchWrapper 入口、碰撞只读访问器和支持的 FML `exitJava` 从原 JAR 按类保留；不在运行时修改类，不添加 FFD transformer 或额外 mod，不改生产、原 81 点入口、原 schema 或选框。不直接调生成器/刷怪器结果方法，不放宽世界文件审计。
- `ring_runner.py` 的 `check` 拒绝旧外环 JAR，逐类核对修复版和保留字节。运行仍复用原 `reserve_runtime`、`launch`、严格 world audit、退出确认和回收。回执 `rb-forge-open-world-loose-bee-ring-terrain-receipt/v1` 固定 `inputs_sha256.frame`；terrain 仍用 `rb-open-world-loose-bee-ring-terrain/v1`。`BEGIN` 绑定 probe SHA，`COMPLETE` 绑定原始 terrain SHA、候选数及去重区块数。不能用原 v1 `bind-forge` 消费外环结果，也不回写旧盘。

## 离线证据和制品

需要已有 JDK 8u202、Forge 2859 mapped/SRG 缓存、SpecialSource 1.8.3、主窗现有固定 `createMcpToSrg/output.tsrg`、上面的 base scout；不跑 Gradle，不下载。约 4 秒。仅用验证根 `tmp` 的专属 scratch，退回时清理。`build.py` 的 Java 检查不运行游戏：`javap` 对照旧/新 SRG 读取、控制流、角色传递和 provider/population 调用，并复核缓存 Forge 的原生 population 邻接门与生成/装饰阶段分隔；`NativeGeometryCases` 用实际打包的 `NativeSurface.chunk` + 惰性 provider 重放旧版首列拒绝、新版全部请求、区块去重以及错误角色、未列出的对齐坐标、非对齐同区块别名、超界及 population 拒绝。非法请求不能触碰 provider。三条选择夹具只是合约测试，不生成地形回执。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$ring = "$repo\src\openWorldLooseBeeSmoke\terrainForgeRing"
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
$g = "$env:USERPROFILE\.gradle"
$b = "$v\port-build\build"
$map = "$b\createMcpToSrg\output.tsrg"
$baseProbe = "$b\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar"
$probe = "$v\tools\rb-open-world-loose-bee-ring-forge-geometry-v2.jar"
$probeSha = '4c3adf10d43e3f2095c0848c2b119336d996086785c750d05f128902c5b40d23'
python -B -m unittest discover -s $ring -v
if ($LASTEXITCODE) { throw 'Ring adapter tests failed' }
python -B "$ring\build.py" --jdk $jdk --gradle-home $g --base-probe $baseProbe --mapping $map
if ($LASTEXITCODE) { throw 'Ring SRG geometry check failed' }
# geometry-v2 已导出；如制品不存在才重导，不覆盖旧包或已验的新包。
if (-not (Test-Path -LiteralPath $probe)) {
    python -B "$ring\build.py" --jdk $jdk --gradle-home $g --base-probe $baseProbe --mapping $map --jar-out $probe
    if ($LASTEXITCODE) { throw 'Ring export failed' }
}
if ((Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant() -ne $probeSha) {
    throw 'Unexpected geometry-v2 JAR hash'
}
```

## 主窗口单槽运行

以下 R54 全 SHA 已与当时共享 `libs` 制品及 R54 回执对照。共享产物若再重建，使用主窗保存的同 SHA R54 归档路径，不临时相信另一个 JAR 的现算哈希。`check` 可无槽；确认唯一槽可用并安排执行后，才由主窗 `run`。仅官方 FFD 1.7.1 Curse `9983436`。

```powershell
$r54 = "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" # 或同 SHA 的 R54 归档绝对路径
$r54Sha = '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$pins = @('--gradle-home', $g, '--port-jar', $r54, '--port-sha256', $r54Sha,
          '--ffd-jar', $ffd, '--probe-jar', $probe, '--probe-sha256', $probeSha)
python -B "$ring\ring_runner.py" check @pins
if ($LASTEXITCODE) { throw 'Ring inputs rejected' }
$name = 'open-world-forge-plains-loose-terrain-ring320-r54-01.json'
python -B "$ring\ring_runner.py" run @pins --java "$jdk\bin\java.exe" --receipt-name $name
if ($LASTEXITCODE) { throw 'Ring scout failed; retain FAIL evidence and check slot state' }
python -B "$ring\ring_runner.py" verify --receipt "$v\receipts\$name"
if ($LASTEXITCODE) { throw 'Ring receipt rejected' }
```

`check` 的通过状态是 `INPUTS_CHECKED_NOT_OBSERVED`。实跑仍用 900 秒上限和 30 秒退出确认，暂无有效外环耗时。`.json`、`.terrain.json`、`.forge.log` 和 `.protocol.json` 留在验证根 `receipts`。原 81 点归档 `open-world-forge-plains-loose-terrain-01.json` 仍通过原 `terrainForge/run.py verify`（第 80 处、`[-256,64,256]`、`42/52`）；R53 外环 FAIL 仍被新 `verify` 拒绝。两者不可互换。

## R54 主窗口实测

真实 Forge 2859 / FFD 1.7.1 使用 geometry-v2 sidecar 得到 `ANCHOR_READY`，JVM 退出 `0`，独立回放通过，唯一槽已回收。依固定顺序完成 25 个候选的整套 1,300 列；首个合格点为 `(-320,63,192)`，Plains `41/52`，未再扫描余下 15 点。R53 的旧几何失败保持原状，无安置点、无蜂计数；R54 亦只是未装饰地形许可，不是实地步行、正常刷怪窗口或两端配对结果。

`receipts/open-world-forge-plains-loose-terrain-ring320-r54-01.json` SHA-256 `08fa4ad65f66109fce64fe2c7a0e55d22f15c131095481ced115b00398be4738`；同证据 raw terrain `ab16369d87a671f0a0f5a9e130a017463b149364f9aa33475d38a9966a301ae0`。主窗另跑本目录 8 项 Python 合约。
