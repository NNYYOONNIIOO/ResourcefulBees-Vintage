# 固定 26.3 末地盲勘察

本对端与 [Forge End 盲勘察](../README.md) 使用同一份冻结 [协议](../protocol.json)。当前证据是固定工件预检、Java 25 编译、原生注入签名核对和离线合约。实际末地 Load、Mixin 生效和原生采样结果由主窗口验证。

## 冻结现场

- 使用已提交的 [26.3 参考客户端预检](../../colonyGuiSmoke/reference/preflight.py) 及私有桌面 launcher。基线 `source-rebuild-26.3`，Minecraft `26.3`、NeoForge `26.3.0.46-beta` 和 Resourceful Bees `2.0.1-alpha.1`。实际引擎走 SHA-256 `c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c` 的 patched 客户端。Resourceful Bees 运行自经逐文件比对固定 JAR 的 classes/resources。预检继续钉住官方 26.3 客户端身份、Olympus、JEI、Java 25、classpath、ModDev VM 参数和资产。此入口无 Nether runner 依赖。
- 客户端一次用 `WorldPresets.NORMAL` 建立 seed `1313166164` 的新存档，生存、普通、开启生物生成及原生结构、无奖励箱。探针在服务端 `LevelEvent.Load` 同步进入实际注册的 End。它核对 live stem、`ServerChunkCache#getGenerator()`、`#randomState()`、真实源的类型及 `NoiseBasedChunkGenerator#stable(NoiseGeneratorSettings.END)`。同一 `RandomState` 同时驱动柱和生境。噪声高度是 Y=0–127，固定材料为末地石和空气。
- 在 `TheEndBiomeSource` 上调用 `BiomeSource#createUncachedResolver`，取同一 X/Z 的 quart 生境，Y 固定取 64。`NoiseBasedChunkGenerator#getBaseColumn` 与 `NoiseColumn#getBlock` 取最高非空气 Y，空列是 `-1`。两个读数独立。每候选 16 列，中央 `736 × 16`，外环 `506 × 16`，合计 19,872 个格点。中央在同一格点命中 `minecraft:the_end` 和末地石才计一次，至少 12/16 进入框，框至少 64 个才为 `SCOUTED`。外环逐点保留五种可能的 26.3 End 生境 ID，并独立统计基础岛面。Forge `minecraft:sky` 不映射为现代外岛生境。
- `before`、`after` 要求服务器 tick、两世界 game time、服务器及 End 玩家数为零。End 从创建起累计的 `getChunk`、`getChunkFuture`、`getChunkFutureMainThread`、`getChunkNow`、`getChunkForLighting`，三个 `addTicket*` 入口，`ChunkMap#updateChunkScheduling`、原生已有区块数据解析和 `ChunkEvent.Load` 均须为零。另查当前可见区块、更新中 holder、待卸载、待生成和票据。Mixin 均为只读入口观察，要求实际 cache 和 chunk map 带注入接口，注入缺失无法以零计数通过。
- 26.3 的 Overworld 出生点初始化先于 End Load。区块零计数的范围是 End，世界时钟门槛覆盖两侧。`SCOUT_CLOSED` 封存表和计数后，客户端走普通进服和停止路径以退出 JVM。后续常规启动不属于勘察窗口。

输出统计的是共同候选中的原生基础地形及中央生境密度。上游 `data/resourcefulbees/neoforge/biome_modifier/end_nests.json` 和 `end.json` 用 `#minecraft:is_end`。`worldgen/placed_feature/end_nests.json` 仍由引擎执行 `count`、`rarity_filter`、`in_square`、`biome`。探针没有请求整块、触发装饰或介入这些 placement。末地巢/蜂的实际密度须另以各端冻结目标的原生首次生成实测，保留零产出目标。当前表也没有龙战、抵达平台或安全可达证词。

## 命令

以下编译和测试只读固定工件，使用 `$v\tmp` 中本次独占的短期编译目录，编译退出后回收。可以与主窗口的 Forge 构建并行。

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$s = "$repo\src\openWorldEndSmoke\reference"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$java25 = 'D:\java25'

python -B -m unittest discover -s $s -p 'test_*.py' -v
python -B "$s\run-reference.py" --java-home $java25 --client-jar $client --compile-only
```

编译输出 `COMPILED_OFFLINE_NOT_LAUNCHED`。历史 pilot 探针 SHA-256 为 `4c25c4792d829a67e3e012579344976d416acb8e5f3253798eb37728fc1779a1`。`javap` 核对 `ServerChunkCache` 8 个和 `ChunkMap` 2 个目标签名。8 项对端合约及 11 项共同协议合约已通过。另用真实编译的探针与合成列数据跑通离线回执正例和 SHA 篡改反例。实机状态由下面这一段采集。

只有主窗口确认唯一物理槽可用后运行。`--receipt-name` 必须是未使用的 basename。编译在领取槽前完成，实机阶段用固定 `$v\run\rb-active-instance`。

```powershell
$r = 'rb26-end-scout-pilot-01'
python -B "$s\run-reference.py" --java-home $java25 --client-jar $client --receipt-name $r
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\$r\receipt.json"
```

- `SCOUTED` 与 `UNAVAILABLE(short_central_frame)` 都必须有完整原始表、真实启动日志、两次零计数及 JVM 确认退出 0。后者代表实际中央框过短。`FAIL` 返回 1，预检 CLI 错误可能返回 2。诊断见 `receipt.json`、`desktop.txt`、`client.log` 及可用的完整 crash log。
- 回执目录保留 `protocol.json`、`end-raw.json`、`end-witness.json`、输入 `preflight.json`、sidecar JAR、启动参数和日志的 SHA-256。复放重算几何与摘要，核对 raw SHA、witness 日志标记、固定来源及 PID 退出。证据原样保存。只在归档完成且 JVM 退出确认后清理本次槽。未确认退出时保留现场，不应另起一个实例。


## 显式多种子复验

不传新参数仍用原 pilot 协议及回放。显式模式同时需要 `--protocol` 和 `--expected-protocol-sha256`；只接受原 pilot 字节中 seed 数值的替换。Python 在预检及任何槽操作前核验该文件，JVM 再用同一份字节和外部 SHA 建世界；raw 和 witness 绑定同一 SHA 及实际种子。回放也需要同一对参数，不能把待验回执中的 SHA 当作信任根。

沿用上节中的 `$repo`、`$v`、`$s`，两端共享以下冻结协议。一次只选一个，依次 `ms01`、`ms02`：

```powershell
$cases = @(
    @{ Tag = 'ms01'; File = 'protocol-seed-0.json'; Sha = '022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148' },
    @{ Tag = 'ms02'; File = 'protocol-seed--7046029254386353131.json'; Sha = '4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59' }
)
$case = $cases[0]  # 第二轮改为 $cases[1]
$protocolArgs = @('--protocol', "$repo\src\openWorldEndSmoke\$($case.File)", '--expected-protocol-sha256', $case.Sha)
python -B "$s\run-reference.py" @protocolArgs --compile-only

# 仅主窗在唯一槽空闲时执行下两条。
$r = "rb26-end-scout-$($case.Tag)"
$scoutReceipt = "$v\receipts\$r\receipt.json"
python -B "$s\run-reference.py" @protocolArgs --receipt-name $r
if ($LASTEXITCODE -ne 0) { throw 'End scout failed; inspect its receipt and slot before continuing' }
python -B "$s\run-reference.py" @protocolArgs --verify-receipt $scoutReceipt
if ($LASTEXITCODE -ne 0) { throw 'End scout replay failed' }
```

两份新协议均通过固定 Java 25 的 `--compile-only` 与 10 个原生选择器检查；新 scout JAR SHA-256 `b15b9151a6b1a44df86904dd2fb4c3594dd55933b4704fa5b0013ad445c4c9cd`。13 项 Python 合约通过，且旧 pilot 回放仍为 `SCOUTED`。新 seed 只有取得并复放 `SCOUTED` 才可送入 [普查](../censusReference/README.md)；`UNAVAILABLE` 是有效短框且必须停止，不得从外环补足。

## 双端地形勘察

`rb26-end-scout-pilot-01` 用固定 `2.0.1-alpha.1`、26.3 和 NeoForge `26.3.0.46-beta` 复放 `SCOUTED`。子 JVM 退出 `0`。中央框 113 个，外环 12/16 基础岛面覆盖 210 个；外环原生生境读数为荒地 944、高地 1,312、中地 2,112、小型岛屿 3,728。[回执](../../../../../work/forge-validation/receipts/rb26-end-scout-pilot-01/receipt.json) SHA-256 `9eecf865affab18521d25614528fc9ce4075e289c1b13c379b298fddc6030fbf`。

与 Forge `end-scout-ffd171-pilot-04` 原始表逐项比对，19,872 个候选柱基础高度及空列逐项相同，两个中央框的全部 113 个坐标与顺序也相同。中央采用各端本地群系 ID，外环保留现代四种生境及 Forge 的 `minecraft:sky`。这两份回执只在第一次生成区块前观察地形，不给出巢或蜂的数量。

两份新 seed 已由主窗运行并复放，见[末地多种子实测](../../../docs/NATURAL_NEST_MULTISEED_RECHECK.md#2026-12-08-实测两组新-seed)。
