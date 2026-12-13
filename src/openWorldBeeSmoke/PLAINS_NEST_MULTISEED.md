# Plains 自然蜂巢：两固定种子验收交接

仅自然巢，不包含 loose bee terrain、野蜂 tick 或别的维度。沿用 Nether 已预注册的两个**种子**，但协议是本目录独立的 Plains `protocol.json`。从原始字节仅替换 `world_seed` 的十进制数，不修改原文件，不根据巢计数换种或重抽。

| 案 | Seed | Plains 协议 SHA-256 |
| --- | ---: | --- |
| 默认 pilot | `1313166164` | `597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01` |
| ms01 | `0` | `339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f` |
| ms02 | `-7046029254386353131` | `73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba` |

每端在自己的 fresh Normal 主世界独立执行原生勘察。现代端用噪声表面高度与原生三维生境，Forge 用原生二维生境索引；彼此不读对方选框或回执来生成计划，也不要求坐标相等。沿用 `[-48,47]²`、每框至少 12/16 个 Plains 样点、128 个固定排名目标、halo、零 tick、原生生成/归属与原来的预算。候选不足不可扩窗；`unavailable` 无分子或分母。真零必须有 128 个完整、显式空行。

## 现代 26.3：已完成，不重跑

固定 source-rebuild 的两案均由主窗实跑为 `observed`，源和 sidecar pin 已通过（提交 `ef5caa0f`）。只读核对现有回执：

| 案 | 验证根 `receipts` 下的回执 | 回执 SHA-256 |
| --- | --- | --- |
| ms01 | `rb26-open-world-plains-ms01/receipt.json` | `af193451363aa1881c00d769b70bb325bd06bbb2e081e13215f26ba503dac25c` |
| ms02 | `rb26-open-world-plains-ms02/receipt.json` | `75597fb7e6bc1687bfaa8b387b57e5ad88a700fcd3b93199398e87343a06aad6` |

## Forge 2859 + 官方 FFD 1.7.1：只接受当前 R56 配对

| 工件 / 条目 | SHA-256 |
| --- | --- |
| `inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar` | `673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b` |
| `worldgen/NaturalBeeNests.class` | `31dd64f7669b54f64ab608324146fee766f44b649035969bd5a4af488a29d93f` |
| `worldgen/NaturalBeeNests$WorldTerrain.class` | `1c142db7b3991e6aa03570487f69642db353a0bed4c216f68da02795f168773c` |
| `assets/resourcefulbees/structures/village/beekeeper_house_1.nbt` | `4cedd620b038c755a8a61563c8f8ee34ee7ee95bbdcb3009555168b0a549d34c` |
| 官方 FFD `1.7.1`，仅 Curse 文件 `9983436` | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |

`run` 和 `verify` 都要显式给出 `--expected-port-sha256` 的 R56 pin，再用同一预注册协议绑定 seed。R55 恰有相同的 3 个 ABI 条目，但整包不同，拒绝；旧 `v1` / R34 pilot 继续按原 ABI 和旧日志合同复验，不用于新配对。R56 使用 `v2` 回执/见证，不允许回退 `v1`。旧 pilot-only sidecar、MCP 开发包或没有 R56 归属诊断的探针在申请单槽前拒绝。

### 哪些原始数据证明归属

- R56 的 SRG 字节码中，`WorldTerrain.set` 直接调用 `World.func_180501_a(pos, state, 2)` 并原样返回布尔值；`generate` 的 `IFNE` 成功分支才可到达本来就有的 `seedOccupants(world, pos, random)`。观察器只在 `generate` 入口和真实 seeding 返回后读数据，不向写入适配器插代码、不重复调用、不改 RNG、状态或返回值。探针在 scout 前核对两个实际已定义的类同属 FML loader 且来自同一 staged R56 JAR；在生成器上检查只由成功 weave 产生并绑定转换输入哈希的 synthetic 标记，在适配器上校验实际转换后字节码的原生写入形态。
- **类归属原始字段**：`.witness.json` 的 `write_provenance` 保存 `rb_jar_entry_sha256`、`terrain_jar_entry_sha256` 和 `terrain_trace_input_sha256`，另有顶层 `trace_input_sha256`。两个 `*_jar_entry_sha256` 对照回执 `input_abi_sha256` 的发行 ZIP 原条目；两个 transform 输入 SHA 是 LaunchWrapper 之后 JVM 实际检查的字节，**不要求等于**发行条目。`.forge.log` 只有在上述运行时检查成功后才写同一 run ID 的 `RB_TRACE` 与四个 SHA，且必须在 `PLAN_FROZEN` / `PROVIDER_BEGIN` 前；采集和复验都检查原日志及见证。
- **每一笔真实自然写入**看 `.witness.json` 的 `chunks[].native_placement`：`pos`、原始 `block`、`seq` 和 `retained`。原生 `pre_seq < post_seq < rb_generate_seq < native_placement.seq` 加上成功分支观察建立因果；仅当最终扫描证实同一位置、状态、tile 实例和 NBT，才有对应 `tier_one_blocks[]` 的 `attribution: traced_natural` 和鲜存居民。写入未留下的单列 `not_retained`，不是实存巢；村庄相容空巢不是成功写入证据。同一注册 ID、`RB_TRACE`、`rb_generate_seq` 或归一化 `manifest` 本身都不证明发生写入。若没有写入，必须有 128 个完整目标、逐行 `native_placement: null` 和完整序号；短框 `UNAVAILABLE` 无分母，不是零巢。

### 主窗离线复验与复跑命令

34 项 Python 合约绿；缓存 Java 8 编译、SpecialSource SRG 重映射及 `World.func_72905_C:()J` 两处 ABI 通过。真实 R56 JAR 的 ASM 控制流验证证明去掉成功边即到不了原 seeding；移除八条观察指令与 marker 后，原方法、栈/帧、代码与 RNG 操作不变。五个错误 weave（含反转成功条件、把失败跳向成功）及两个错误适配器（含忽略写入返回、伪造 `true`）被拒。seed/SHA 3 正例 / 7 反例，staged CodeSource 3 正例 / 4 反例。R56 接受、两实际兄弟类错放各自拒绝、同 ABI 的真实 R55 整包拒绝。R34 原回执只读复验 `OBSERVED`，SHA-256 未变：`fb4ff5ecae07e46825c692a8ac68be7bd873dd263df187c104c4c4df4cc39960`。离线临时产物已回收；真实主窗结果见下。复跑时将示例的 `--receipt-name` 改为未使用的新文件名。

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$plains = "$repo\src\openWorldBeeSmoke"
$forge = "$plains\run.py"
$b = "$v\port-build\build"
$java8 = 'C:\Program Files\Java\jdk1.8.0_202'
$gradleHome = "$env:USERPROFILE\.gradle"
$port = "$v\inputs\resourcefulbees-1.12.2-r56-673a1d6c.jar"
$portSha = '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b'
$sha01 = '339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f'
$sha02 = '73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$b\open-world-bee-probe\srg\rb-open-world-bee-probe.jar"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v\tmp"

# 可选离线复验；不占槽
python -B "$plains\offline\check_java.py" --jdk $java8 --gradle-home $gradleHome --build $b --port-jar $port `
  --expected-port-sha256 $portSha --reject-same-abi-port-jar "$v\inputs\resourcefulbees-1.12.2-r55-eebd8ae0.jar"
python -B -m unittest discover -s $plains -p 'test_contract.py' -v
python -B $forge verify --receipt "$v\receipts\open-world-forge-plains-r34.json"
```

主窗只构建 SRG sidecar，使用现有 classes，不重打或覆盖 R56 生产包：

```powershell
Set-Location -LiteralPath $repo
$env:JAVA_HOME = $java8
$env:GRADLE_USER_HOME = $gradleHome
$env:GRADLE_OPTS = '-Xmx3G'
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$env:TEMP -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
$flags = @('--offline', '--no-daemon', '--console=plain', '--max-workers=3', '-Dorg.gradle.jvmargs=',
    '-Dnet.minecraftforge.gradle.test_certs=false', '--project-cache-dir', "$v\project-cache",
    "-Drb.pinnedMaven=$v\inputs\maven", "-PportWorkDir=$v\port-build",
    '-I', "$v\use-verified-ffd.init.gradle", '-I', "$plains\run.init.gradle")
.\gradlew.bat @flags openWorldBeeSrgProbeJar -x compileJava
if ($LASTEXITCODE -ne 0) { throw 'Plains SRG sidecar build failed' }
$probeSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $probe).Hash.ToLowerInvariant()
$probeSha
```

同一 R56 和同一 sidecar 串行两案，先 ms01、退出及复验、确认槽已回收，再 ms02。只用既有 `$v\run\rb-active-instance`，不设 EULA、不启动常规监听专服；每次重试换未使用的回执名，不换 seed 或门槛。

```powershell
$forgeInputs = @('--java', "$java8\bin\java.exe", '--gradle-home', $gradleHome,
    '--port-jar', $port, '--probe-jar', $probe, '--ffd-jar', $ffd, '--scratch', "$v\run")
function Invoke-FrozenPlainsR56([string]$case, [long]$seed, [string]$pin) {
    if (Test-Path -LiteralPath "$v\run\rb-active-instance") { throw 'Shared slot is occupied' }
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $probe).Hash.ToLowerInvariant() -ne $probeSha) { throw 'Sidecar changed' }
    $name = "open-world-forge-plains-$case-r56.json"
    python -B $forge run @forgeInputs --world-seed $seed --expected-protocol-sha256 $pin `
        --expected-port-sha256 $portSha --receipt-name $name
    if ($LASTEXITCODE -ne 0) { throw "$name failed; inspect its diagnostics" }
    python -B $forge verify --receipt "$v\receipts\$name" --expected-protocol-sha256 $pin --expected-port-sha256 $portSha
    if ($LASTEXITCODE -ne 0) { throw "$name replay failed" }
    $audit = Get-Content -Raw -LiteralPath "$v\receipts\$name" | ConvertFrom-Json
    if ($audit.inputs_sha256.probe -ne $probeSha) { throw 'Receipt recorded a different sidecar' }
    if (Test-Path -LiteralPath "$v\run\rb-active-instance") { throw 'Slot not reclaimed' }
}
Invoke-FrozenPlainsR56 -case 'ms01' -seed 0 -pin $sha01
# 只有上一步复验成功且槽已回收后才执行下一句。
Invoke-FrozenPlainsR56 -case 'ms02' -seed (-7046029254386353131) -pin $sha02
```

只对两侧均独立复验 `OBSERVED` 的同种子 / 同协议样本做描述性汇总，不跨种子凑分母，不将频率差当作 bug 或等价证明：

```powershell
foreach ($case in @('ms01', 'ms02')) {
    $fg = "$v\receipts\open-world-forge-plains-$case-r56"
    $audit = Get-Content -Raw -LiteralPath "$fg.json" | ConvertFrom-Json
    if ($audit.status -ne 'OBSERVED') { continue }
    python -B "$repo\tools\world_distribution.py" --forge "$fg.manifest.json" `
        --reference "$v\receipts\rb26-open-world-plains-$case\manifest.json"
}
```


## 主窗已实测：两场 R56 Forge 自然巢

同一 Java 8u202、Forge 2859、官版 FFD 1.7.1 和上述 R56，侧车 SHA-256 `bbb008a146d29eaf321f83844c125bd538c78a7bb761b907caac88387bd18765`（[SRG 构建日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/open-world-forge-plains-r56-probe-build.log) SHA-256 `ea897ac082a311b45acb8786054338a6435445aa7f6e1966b9543dc26b9f8a53`）。`ms01 → ms02` 复用同一单槽，两个 JVM 均退出 `0`；各自冷读原文件得到 `OBSERVED`，槽均确认回收。

| 案 | Forge 合资格／完成目标 | 实际原生写入／实存巢／初始居民 | Forge 回执（SHA-256） | 归一化 manifest SHA-256 |
| --- | ---: | ---: | --- | --- |
| `ms01` | 521／128 | 2／2／4 | [582e6cb9c19c2a228e95d2de94a389bca43504e17a7b7f10301cdcfb71a81e29](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/open-world-forge-plains-ms01-r56.json) | `1aafd8c48f6ca73ea96c9d25415f793d4035a8bf5b83ab23c2bfb2b381c29592` |
| `ms02` | 802／128 | 1／1／1 | [53cee96d1efb6989ab668c3d6ea75ed817a2daf2d594012b59df79fe58b62b38](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/open-world-forge-plains-ms02-r56.json) | `3e38c870c3cf2fc7f7bc72f2d66078f53104d6aff46f199b7db410cbf1a85b35` |

两案均无未保留的原生写入和未经追踪的村庄相容巢。`world_distribution.py` 分别以同 seed、同协议的真实现代回执通过 `descriptive_pair`；详见[双端结果](../../docs/OPEN_WORLD_BEE_DISTRIBUTION.md#plains-两个冻结-seed双端已实测)。只确认自然巢及其最初的巢内居民，不确认世界长期生成率、逐块对应、野蜂或玩家观察。没有按两种地形上的计数调概率。
