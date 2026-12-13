# 固定 26.3 Nether Wastes scout 与自然巢普查

## 冻结的种子与协议

| 案 | `world_seed` | 协议 SHA-256 |
| --- | ---: | --- |
| pilot（默认） | `1313166164` | `7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922` |
| ms01 | `0` | `919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc` |
| ms02 | `-7046029254386353131` | `7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d` |

额外两案沿用 Forge 预注册的身份，且**只**从 `src/openWorldNetherSmoke/protocol.json` 的原始字节替换 `world_seed` 的十进制值。不会读取 Forge 回执、选框或落点。26.3 自己在每个 fresh Normal 世界以同一 Nether 原生 `RandomState`/多噪声 biome source 对 9,216 个候选框做 XYZ 查询；仍须至少有 128 个合格框（每框 36/48 个样点为 Wastes），按原排名选取 128 个目标。零 tick、fresh FULL、halo FEATURES 和原生落点归属门槛不变。真零必须有 128 个显式空行，`unavailable` 无分母，不当作零。

Python 同时校验预注册 SHA-256 与归档协议、JVM 参数、回执、plan/source 及 manifest 的身份。Java 在创建世界前独立检查 seed/SHA 组合、暂存协议 SHA-256，并仅把该 seed 换回 pilot 检验能否恢复原始 SHA-256；在原生 Nether 事件还会核对 `ServerLevel` 与 `WorldOptions` 的实际种子。不传新参数时仍默认 pilot；没有新增回执字段或 JVM 参数的历史 pilot 继续可回放。

## 离线预检

入口复用已审计的 `source-rebuild-26.3` 客户端缓存、官方 26.3 安装 JAR 和 Java 25。`--compile-only` 只在 `work/forge-validation/tmp` 下建独占目录，退出时清理，并打印 sidecar SHA-256；主窗运行时会用同一源码编译，无需拷贝 JAR。

| 固定输入或输出 | SHA-256 |
| --- | --- |
| source-rebuild ready 回执 | `92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c` |
| patched 26.3 客户端 | `c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c` |
| 多种子 sidecar（两案相同） | `ec1d385562792837359344b21d3f8bc8f7ac192672095d63f45d33ab9d642d87` |

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
$s = "$repo\src\openWorldNetherCensus\reference"
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$java = 'D:\java25'
$ms01Sha = '919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc'
$ms02Sha = '7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d'

python -B "$s\run-reference.py" --compile-only --client-jar $client --java-home $java --world-seed 0 --expected-protocol-sha256 $ms01Sha
python -B "$s\run-reference.py" --compile-only --client-jar $client --java-home $java --world-seed -7046029254386353131 --expected-protocol-sha256 $ms02Sha
python -B -m unittest discover -s $s -p 'test_contract.py' -v
```

两案缓存编译通过（仍核验 11 个 Mixin 注入目标及固定宿主字节码时序）。独立 Java 25 进程仅调用实际 `NetherEntry.bindProtocol`，3 组有效输入通过、7 组反例被拒。21 项 Python 离线测试通过：包括 seed/SHA 错配、重新哈希的改规则或串案证据、非零时钟、选框不足、欠缺或乱序的空行。ms01/ms02 的 128 空行是合成样本，并非实测巢数。旧 `scout-02`、`census-01`、`census-02` 均按原状态回放；以 ms01 SHA 回放旧 pilot 被拒绝。上述是实机前离线验收；两案主窗实跑见下。

## 主窗串行运行

仅使用现有 `$v\run\rb-active-instance`。先跑 ms01，确认客户端退出、回执复验及单槽回收后再跑 ms02；复跑必须用未使用的回执名。启动两案都必须显式给出 seed/SHA；`--verify-receipt` 不需要游戏输入，只给该案 SHA。任一案得不到有效分母时保留 `unavailable`，不要换种子或调整规则求得观测。

```powershell
# ms01
python -B "$s\run-reference.py" --mode census --client-jar $client --java-home $java --world-seed 0 --expected-protocol-sha256 $ms01Sha --receipt-name rb26-nether-wastes-census-ms01
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\rb26-nether-wastes-census-ms01\receipt.json" --expected-protocol-sha256 $ms01Sha

# ms02（确认槽已回收后）
python -B "$s\run-reference.py" --mode census --client-jar $client --java-home $java --world-seed -7046029254386353131 --expected-protocol-sha256 $ms02Sha --receipt-name rb26-nether-wastes-census-ms02
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\rb26-nether-wastes-census-ms02\receipt.json" --expected-protocol-sha256 $ms02Sha

# 只读回放历史 pilot；无额外参数仍绑定固定 pilot SHA-256
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\rb26-nether-wastes-scout-02\receipt.json"
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\rb26-nether-wastes-census-01\receipt.json"
python -B "$s\run-reference.py" --verify-receipt "$v\receipts\rb26-nether-wastes-census-02\receipt.json"
```

Java 私有桌面进程上限 420 秒，外层等待上限 480 秒。`census-01` 回执记录 48.175 秒。Runner 打印带回执路径的 `START` 和 `END`。确认进程退出后归档 `client.log`、`desktop.txt`、可用的 `latest.log` 和 crash 日志、启动审计、协议及已发布的 `nether-plan.json` 和 `nether-source.json`。无法确认退出时保留槽，主窗先检查进程和日志再排下一轮。

| 回执 `status` | 取证要求与输出 |
| --- | --- |
| `scouted` | 实际 Normal Nether 的 `LevelEvent.Load`，在 prepare levels 前。主世界已初始化，检查零 holder 的维度是 Nether。Nether 与主世界时钟、服务端 tick、玩家均为零。三次快照均无可见、更新中或待卸载 holder、生成队列、活动 ticket、已观察的 provider 入口、FULL 或非空磁盘读取。原生 XYZ 记录全部 9,216 候选框和 442,368 次查询。抽样数及直接请求数均为零。 |
| `observed` | Census 同世界过零 holder 门槛后先落盘完整排名和有序 halo。`RB26NETHER PLAN_FROZEN <run-id> <plan-sha> eligible=<n> targets=128 requests=<n>` 及 `RB26NETHER NATIVE_REQUESTS_BEGIN <run-id> <plan-sha>` 绑定首次请求。128 个目标均取得与原生 fresh FULL 事件相同的 `LevelChunk`，halo 至少 FEATURES。直接读取已完成区块并关联原生写入，记录全部落点行，保留空目标行及非 Wastes 落点。 |
| `unavailable` | 如实归档测到的预加载、零 tick 窗口中断、候选不足、native 完成不足、读取期活动或归属不明等原因。也可能退出 0。只有 `observed` 发布分母与巢计数。 |
| `failed` | 查归档日志或保留槽。常见入口包括身份校验、Mixin 绑定、进程退出和归档验证失败。`--verify-receipt` 会拒绝失败回执。 |

零 tick 证据截止 `RB26NETHER CLOSED <run-id> <mode> <status>`。现代入口随后让原生客户端正常收尾。候选数由各端的实际原生帧决定。

## 首轮 scout 归档回放

`rb26-nether-wastes-scout-01` 的 runner 回执为 `failed`，SHA-256 `b322eef6b2b42f10ab2ce2c9eede2f4dd63cf7993807ad0cce03efa90d71ccf1`。当次 JVM 退出 0，桌面日志采用 CRLF，旧归档解析漏掉带 `\r` 的哨兵。现行回收和回放共用字节解析，要求一条合法 PID 后跟一条与外层进程返回码一致的退出记录。归档保留原字节和哈希。

用修复后的回放核对原现场全部 10 个归档成员，得到 `scouted`、2,905 个合格框、442,368 次 XYZ 查询、零目标与零请求。计划 SHA-256 为 `62642eae1c06459c4f07873110c77a9af2b831695ed35914b9f6d3017fd5493b`，三次零 holder 和零时钟检查通过。历史回执保持失败状态。其后 `scout-02` 实跑并通过 `--verify-receipt`，同为 2,905 个合格框、442,368 次 XYZ 查询和零请求。

## 首轮 census 失败定位

`rb26-nether-wastes-census-01` 实机退出 0，原回执保留 `unavailable: unwitnessed_native_population`，SHA-256 为 `2cd23d312683605cd380e6a37c29ac073d9ac9fe708af0bbbaf85dba282d9ec7`。同世界冻结计划有 2,905 个合格框和 442,368 次 XYZ 查询。`nether-source.json` 有 980 条已返回的原生请求、128 个同实例 fresh FULL 事件、2,940 个 provider 入口，观察窗口内的 tick、玩家和非空磁盘读取均为零。

首次拒绝来自 `!book.holderPositions.containsAll(halo)`。归档的 `holder_entries` 为 0，`native_dependencies` 为空，而 native 的 `updating` 与 `visible` map 各有 11,288 个 holder。固定 `ChunkMap.updateChunkScheduling` 字节码先把 holder 回写到参数槽 4，再向 `updatingChunkMap` 插入，最后从同一槽返回。旧 `RETURN` 回调用这个槽检验 `old == null`，漏掉了实际插入。候选在唯一 `updatingChunkMap.put(long, Object)` 调用之后记录位置。离线预检查验该调用点，实机仍须满足原有 fresh FULL、halo FEATURES、零 tick、无磁盘来源和落点来源要求。

旧归档没有记录成功的 region write。新 `nether-source.json` 在读取巢前记录 `population_witness.covered_halo_holders`、`missing_halo_holders` 和 `region_write_observed`。另从同一 native generator 的实际生境生成设置记录 `native_nest_feature.placed_registered`、`configured_id` 和各 Nether 生境的 `biome_bindings`。该绑定只说明 `resourcefulbees:nether_nests` 是否出现在生境生成设置中。`region_write_observed` 仅说明至少一次成功的原生 `WorldGenRegion.setBlock`，而 `native_write_trace.feature_writes` 统计落入目标区块的 RB feature 写入。`feature_writes=0` 时仍无法区分未派发与派发后未落点。落点与初始居民由原生写入及最终区块证据判定。

若再次收到 `unwitnessed_native_population`，回执 `observation.population_failures` 给出 `provider_entries`、`halo_holders`、`region_write` 中实际缺失的项。若 Wastes 的 feature 未绑定，文档化其同世界运行时设置即可，不能由注册资源推断派发。若写入已观察但现存巢归属不明，查看 `unattributed` 和 `native_write_trace`。只有 `observed` 发布 `manifest.json`。旧回执的离线复验继续使用其原证据和 sidecar SHA。

## Forge 端字段交接

共享协议的判定单元是 128 个已完成的落点目标区块，包含显式空行。原始巢记录保留 `pos`、各端原始块 ID 和初始居民种类。只有各端各自通过完整回放后，才进入同一种子和协议的描述性比较。两端独立排序各自生境帧，世界 ID、计划 SHA、请求数和原生依赖各自解释。

| 含义 | Forge 2859 + FFD 1.7.1 `9983436` | 固定 26.3 |
| --- | --- | --- |
| 完成条件 | fresh load、FFD `Pre`/`Post`、原生 RB 返回及可复核的最终巢 | 目标 fresh FULL，halo 至少 FEATURES，现存巢有原生 feature 写入归属 |
| Wastes 分子 | 着陆 XYZ 的 `ffd_biome == 'nether_wastes'`，`biome` 保留 `minecraft:hell` 投影 | 着陆 XYZ 的 `biome == 'minecraft:nether_wastes'`，使用已完成 chunk 的原生 zoom |
| 全部着陆和初始居民 | `nests` 保留现存巢。由 `block` 与 `occupants[].species` 映射成 `material` 和种类字符串数组。`transient_placements`、初始计时留原证据 | `nests` 已含 `material` 和种类字符串数组。原生巢可观察到零居民，固定实现的 `setNestBees` 会跳过空的加权选择 |
| 共同汇总 | `denominator`、`nests_all_landings`、`nests_nether_wastes` 依次对应 `units`、`count`、`focal_count` | 同一汇总语义。完成门槛与 API 计数采用各端自己的原始证据 |

Forge 导出给 `tools/world_distribution.py` 的文件应采用 `rb-world-distribution/v1`，`platform=forge-2859-ffd171`、`generator=ffd_modern_nether`，并绑定本次核验过的回执和计划 SHA。`samples[].data` 需有 `source=native_population_census`、实际 Forge `frame`、`draw_seed`、`draw_count` 及全 128 个 `chunks`。每个 Forge 巢在归一化行中保留 `pos`、`biome`、`ffd_biome`、`material`、`occupants`。现代对应 `platform=rb-26.3`、`generator=normal`，从原生行直接取 `pos`、`biome`、`material`、`occupants`。两个平台的原生 ID 分桶分别保留。

现代产物路径为 `$v\receipts\rb26-nether-wastes-census-02\manifest.json`。拿到 Forge `OBSERVED` 的同协议归一化文件后，将它的绝对路径赋给 `$forgeObservedManifest`，再运行同一汇总器。

```powershell
python -B "$repo\tools\world_distribution.py" --forge $forgeObservedManifest --reference "$v\receipts\rb26-nether-wastes-census-02\manifest.json"
```

汇总分别报告所有现存落点及 Wastes 落点，每 100 个已完成目标区块为计率单位。这是单种子、首轮原生生成的描述性普查。


## 现代第二轮实测

`rb26-nether-wastes-census-02` 完成并用同一入口复放 `observed`。2,905 个合格框、442,368 次 XYZ 查询，完成 128 个目标区块。现存 25 个自然巢都落在 `minecraft:nether_wastes`，其中下界岩 11 个、凋零 14 个。37 只初始居民分为金蜜蜂 12、下界石英蜜蜂 14、僵尸猪灵蜜蜂 11。[回执](../../../../../work/forge-validation/receipts/rb26-nether-wastes-census-02/receipt.json) SHA-256 `a9539f413a14908c9bfdc763798f767637f0a68c4c8b41a2a4d52d168abc078d`。计划 SHA-256 `44e098fd421416e3d2bd7f3cd98309cedcb17e1210a878243fe0a8d1265d5312`，当时的 sidecar SHA-256 `695dc0b49192913566a8cab8b7b351d968b0ca4a7e429841cd1689e8428a066b`。

Forge 第一轮在合法选框后达到探针自身调用预算，回放状态为 `UNAVAILABLE/native_budget`。当次 Forge 没有发布巢计数或双端汇总。

## 主窗口：两组 seed 的 26.3 与 Forge 双端对照

2026-12-08，固定 26.3／NeoForge `26.3.0.46-beta`／RB `2.0.1-alpha.1` 的两个正式 JVM 均退出 `0`，回放 `observed`。现代 sidecar 均为 `ec1d385562792837359344b21d3f8bc8f7ac192672095d63f45d33ab9d642d87`。两端各自以原生三维生境盲选，实际选中的 128 区块和顺序在两案中均相同；不是事后取交集。各案两端各有 442,368 次采样，原生合格框在 `ms01` 为 3,447 对 3,447，在 `ms02` 为 3,958 对 3,959。

| 预选 seed | 目标数／端 | Forge 实际荒地落点：零行／巢／初始蜂 | 固定 26.3 实际荒地落点：零行／巢／初始蜂 | 两端均有荒地巢的目标 |
| --- | ---: | ---: | ---: | ---: |
| `0` (`ms01`) | 128 | 97 / 37 / 50 | 98 / 31 / 48 | 6 |
| `-7046029254386353131` (`ms02`) | 128 | 100 / 29 / 41 | 96 / 35 / 47 | 6 |

Forge `ms01` 另有一座巢与两只初始蜂实际落在灵魂沙峡谷，不算在上表荒地落点中，也不丢弃；含该巢时 Forge 的整框是 96 空区块／38 巢／52 蜂。其余三边无非荒地天然落点。所有档均保留入选空行。两个 seed 的差异方向相反，不从这一合计宣称概率相等、坐标匹配或野蜂频率合格。

- `ms01`：[现代](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/rb26-nether-wastes-census-ms01/receipt.json) SHA-256 `51fb28e75055bcff59923c82f00cbbe4f3d33c58e78e45a61877b5de32fb3e9e`，[Forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-census-ffd171-ms01.json) SHA-256 `4501e356ae9fbcbc5e81ae865d82d6948a4d3ad07042c1520a93ed9d0610e649`。
- `ms02`：[现代](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/rb26-nether-wastes-census-ms02/receipt.json) SHA-256 `846b544b94fafcc432ad768ef8def0a224b182dc2624206c397f6413fb5b3a77`，[Forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/nether-census-ffd171-ms02.json) SHA-256 `769190caa2255a340a97911a533751523f081430f520d53e73878e47fc693c41`。

已用 `tools/world_distribution.py` 复算两份 `descriptive_pair`；复跑前先复验两侧回执的原始字节。仓库根命令（`$v` 沿用上节）：

```powershell
foreach ($case in 'ms01', 'ms02') {
    python -B tools/world_distribution.py `
      --forge "$v\receipts\nether-census-ffd171-$case.manifest.json" `
      --reference "$v\receipts\rb26-nether-wastes-census-$case\manifest.json"
    if ($LASTEXITCODE -ne 0) { throw "Nether comparison rejected $case" }
}
```
