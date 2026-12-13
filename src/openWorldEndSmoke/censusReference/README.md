# 固定 26.3 中央 End 自然巢普查

本入口只用 [已回放的 26.3 End scout](../reference/README.md) 的 `central_end.frame`。`rb26-end-scout-pilot-01/receipt.json` 的 SHA-256 为 `9eecf865affab18521d25614528fc9ce4075e289c1b13c379b298fddc6030fbf`，`end-raw.json` 的 SHA-256 为 `31bfa6e3168441209eff05ba45da5a85fd0c2154fb12eb64bc8dff76d34fb23f`。对端原样使用全部 113 块及其 Z 后 X 次序。主窗口核对两侧原始表中该框的坐标与次序相同。

- Runner 在启动前复放 scout、生成 `end-plan.json` 并归档。计划列出 113 个 `FULL` 目标与相邻一圈的另外 58 个 `FEATURES` 请求。原生服务线程按 Z 后 X 顺序提交 171 个区块请求，一次完成。请求的邻块和引擎自行生成的依赖块只供正常装饰与生境读取。
- 新建同 seed `1313166164` 的实际 Normal End，在服务端 `LevelEvent.Load` 核对同一世界的原生生成器、生境源、已加载配置及 `minecraft:the_end` 的 `resourcefulbees:end_nests` 绑定。复用 scout 的被动观测器，提交生成请求前要求 End 请求、加载及票据为零。要求每个目标都有实际 `ChunkEvent.Load(isNewChunk=true)`，且事件的 `LevelChunk` 与原生请求返回的是同一对象。完成请求后才读块，读前后时钟均为零、无玩家、无旧区块数据读取，读期间无新增区块活动。
- 编译时直接复用已提交 Plains 普查器的 `NativeNestTrace` / `WorldGenRegionObserver`。`BeeNestFeature` 原生成功写入须与最终状态和同一个方块实体吻合。结构来源另列，无法证实来源会使普查失败。探针调用原生 `ServerChunkCache#getChunk`，让游戏执行已有的地形、结构、装饰、巢放置和入住逻辑。逐目标输出 `{chunk,count,nests}`，包括 `count: 0, nests: []`，并保留巢位置、生境、原始方块 ID、初始蜂种和生成来源 chunk。

两端对照以各自 scout 核验过的 113 个目标为分母，逐块比较首次生成后的自然巢数及零行。外环、邻块、依赖、结构巢、龙战、抵达平台、玩家安全可达和活动后的野蜂生成均在本次普查范围之外。单一 seed 的计数不能外推为全 End 的发生率。

## 主窗口命令

```powershell
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldEndSmoke\censusReference'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
python -B -m unittest discover -s $s -p 'test_*.py' -v
python -B "$s\run-census.py" --compile-only

# 仅限主窗口在唯一 rb-active-instance 空闲时执行。回执名须未使用。
$r = 'rb26-end-census-pilot-01'
python -B "$s\run-census.py" --receipt-name $r
python -B "$s\run-census.py" --verify-receipt "$v\receipts\$r\receipt.json"
```

离线阶段使用固定 Java 25 和现有 `source-rebuild-26.3` 工件，一并复放真实 scout、编译 7 个 Java 源、核对两个 End 观察器的 10 个目标方法。5 项离线合约已通过。另用编译产物和合成零行跑过离线回执复放，并确认篡改拒绝。`COMPILED_OFFLINE_NOT_LAUNCHED` 的历史 pilot 探针 SHA-256 为 `354a2f34e01f340d723cecb2fc5eebbe4f64652dbff0f53b3a564b104eb0ddbd`。编译产物只在验证根 `tmp` 下短暂生成。

实机成功须为 `OBSERVED`、113 行及已确认 JVM 退出 0，验收中没有预设命中数。回执旁保存 `end-plan.json`、`end-nests.json`、探针、预检和启动日志及其 SHA。`--verify-receipt` 还需读取固定 scout 的现有档案。运行失败时查看同目录 `receipt.json`、`desktop.txt` 和 `client.log`。汇总失败也会保留证据，JVM 未确认退出则保留运行槽。


## 显式多种子复验

不传新参数仍用冻结 pilot 的 scout 和 `113/171`，旧档照常回放。显式模式使用 [scout README](../reference/README.md#显式多种子复验) 中同一组 `$case`、`$protocolArgs`、`$scoutReceipt`。三项缺一拒绝。必须先完整复放匹配协议的本 seed scout，按其中央框 Z 后 X 次序纳入 **全部** 合格块（至少 64、最多 736），保留每个零行；不取双端交集，不纳入外环。短框 `UNAVAILABLE` 不启动普查。

计划与回执绑定原始协议字节、实际 scout 回执及其 raw SHA。Python 和 Java 各自从有界的目标重算精确的、去重且按 Z 后 X 排序的 `FULL` 与一圈 `FEATURES` 邻块请求。新世界仍核验 live seed、原生选项和既有生成/读前后门槛。

```powershell
# 从 scout README 执行所选 seed 后，在同一 PowerShell 中继续。先确认上次 JVM 已退出且槽已回收。
$c = "$repo\src\openWorldEndSmoke\censusReference"
if ((Get-Content -Raw -LiteralPath $scoutReceipt | ConvertFrom-Json).status -ne 'SCOUTED') {
    throw 'No complete SCOUTED central frame for census'
}
$rc = "rb26-end-census-$($case.Tag)"
python -B "$c\run-census.py" @protocolArgs --scout-receipt $scoutReceipt --receipt-name $rc
if ($LASTEXITCODE -ne 0) { throw 'End census failed; inspect its receipt and slot before continuing' }
python -B "$c\run-census.py" @protocolArgs --scout-receipt $scoutReceipt --verify-receipt "$v\receipts\$rc\receipt.json"
```

如只做预检和编译，将 `--receipt-name $rc` 改为 `--compile-only`，不占槽；显式编译仍需对应 scout 档。9 项 Python 合约通过，并已用内存合成 65 目标 / 121 请求确认变长计划的完整回放和显式编译，未发布合成回执。固定 Java 25 新 census JAR SHA-256 `cbaee9ea01bd4c89ac3567ccd9e5bfba59d563e3177bd2ec3f6af700dc7f0aa3`。历史客户端档 `--verify-receipt` 仍复放 113 行、104 个零行、9 巢；这不是新 seed 的实机结果；新 seed 实机见下节文末的多种子记录。

## 主窗双端实测

[26.3 回执](../../../../../work/forge-validation/receipts/rb26-end-census-pilot-01/receipt.json) SHA-256 `dea24a71efb805c8aee4264ac606198a4b6b33ea968216a50314e938f4df6af7`，启动和复放均 `OBSERVED`。Forge R53 与现代中央框的 113 行坐标和顺序相同。两边的巢均为 `resourcefulbees:nest/chorus/1`，初始居民均为 `resourcefulbees:ender_bee`。

| 平台 | 完成区块 | 零巢区块 | 自然巢 | 初始居民 |
| --- | ---: | ---: | ---: | ---: |
| Forge 2859 + FFD 1.7.1，R53 | 113 | 106 | 7 | 11 |
| 固定 26.3 `2.0.1-alpha.1` | 113 | 104 | 9 | 9 |

没有同一目标在两侧均有巢。本次基础地形与中央框匹配，首次生成巢位置和计数不匹配；单种子不能区分原生填充种子/RNG 与模组规则造成的差异，不据此修改概率或签收频率等价。

两份新 seed 已由主窗运行并复放，见[末地多种子实测](../../../docs/NATURAL_NEST_MULTISEED_RECHECK.md#2026-12-08-实测两组新-seed)。
