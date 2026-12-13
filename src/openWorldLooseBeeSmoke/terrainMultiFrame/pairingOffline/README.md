# Plains multiframe：预注册离线配对交接

**仅冷检与现有归档的只读回放；没有批准任何启动、真实观察或顺序变更。** 本分片的写集只有本目录 `audit.py`、`test_audit.py`、`README.md`。Avicenna 的 Forge 写集仍仅为相邻 `forge/`，26.3 adapter 为相邻 `reference/`；本分片使用两端现有 `verify` CLI，只读冻结 shared frame/合约，不改适配器、旧 81 点 / ring320、生产、共享构建或总录。若任一 adapter 的回放协议改变，与该侧 owner 先核对，不通过修改 frame 来迁就。

| 核对对象 | SHA-256 |
|---|---|
| `frame.json` 原字节与两端内嵌 frame | `2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89` |
| 冻结 canonical 144 行请求 | `4bf6441b760c12b4391afbed3217654d7c301486df69422d3b395775700364f0` |
| `audit.py plan` 的派生预注册清单 | `7523d3c9c9f0d1e1e0ed8647f3c0279312ec3ab5fe4fdfdc0a8f75e216c5e819` |
| Forge SRG sidecar（现存制品） | `bbc8cb25901a4a45423d62ed30a57724c4709e543eac5f9b1d01b660cb5e3449` |
| 26.3 sidecar（现存制品） | `4593c56ed1ac21d87d33bded3d2ecb3ed34be3b51c5a94cc06f787860f436680` |

派生清单的 hash 是 `offline_plan_sha256` **以外**整个 plan 对象经冻结 shared `canonical()` 编码的 SHA；不是 `frame.json`、新抽样表或对 stdout 包装的文件哈希。制品 SHA 是对验证根现存文件的独立读回，不自行创建/批准联合 pinset。Forge 继续使用 frame 固定 R54 `6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149` 与官方 FFD `1.7.1` Curse `9983436`，不把较新的共享 build JAR 当作同一输入。26.3 继续用固定源重建的已审 classpath。

## 定向离线命令

```powershell
$m = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke\terrainMultiFrame'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$f = "$v\tools\rb-open-world-loose-bee-multiframe-forge.jar"
$r = "$v\tools\rb26-open-world-loose-bee-multiframe-terrain.jar"
$j = 'D:\java25'
$c = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
$g = "$env:USERPROFILE\.gradle"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$port = "$v\inputs\resourcefulbees-1.12.2-r54-6d7e8c9e.jar"

python -B "$m\pairingOffline\audit.py" plan
python -B -m unittest discover -s "$m\pairingOffline" -p test_audit.py -v
python -B -m unittest discover -s $m -p test_contract.py -v
python -B -m unittest discover -s "$m\forge" -p test_adapter.py -v
python -B -m unittest discover -s "$m\reference" -p test_reference.py -v
Get-FileHash -Algorithm SHA256 -LiteralPath "$m\frame.json", $f, $r
```

可选缓存重编（不导出、不覆盖、不跑 Gradle；Forge 的 `--base-probe` 是原 81 点 SRG 制品，不是 geometry-v2）：

```powershell
$base = "$v\port-build\build\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar"
$map = "$v\port-build\build\createMcpToSrg\output.tsrg"
python -B "$m\forge\run.py" build --jdk 'C:\Program Files\Java\jdk1.8.0_202' `
  --gradle-home $g --base-probe $base --mapping $map --ffd-jar $ffd
python -B "$m\reference\run.py" build --java-home $j --client-jar $c
```

主窗另外给出官方 `$pinset` 路径与独立固定的 `$pinsetSha` 后，仅做此格的实际缓存/制品预检（下面不是启动命令）：

```powershell
python -B "$m\forge\run.py" check --seed-index 1 --band N --gradle-home $g `
  --port-jar $port --ffd-jar $ffd --probe-jar $f --pinset $pinset --pinset-sha256 $pinsetSha
python -B "$m\reference\run.py" check --seed-index 1 --band N --java-home $j --client-jar $c `
  --probe-jar $r --pinset $pinset --pinset-sha256 $pinsetSha
```

## 归档后的配对门禁

`plan` 不读回执。它列出原有 24 格、12 个唯一 `(seed_index, signed seed, band)` cohort；按 seed、`N→M→F`，奇数层内 Forge→26.3、偶数反向。不会修改/生成任何启动顺序或玩家清单。只有另行批准过的真实 terrain lane 已由主窗归档时，才给 `replay` 传既有主窗目录和相同的外部 pinset。2026-12-08 的结果见[主窗记录](../README.md#主窗实测24-格与双侧冷回放)：

```powershell
$archive = "$v\receipts\rb-loose-bee-terrain-multiframe-01"
python -B "$m\pairingOffline\audit.py" replay --receipts-root $archive --pinset $pinset `
  --pinset-sha256 $pinsetSha --reference-probe-jar $r --java-home $j --client-jar $c
```

先对每格做共同回放，再对同一原件执行该侧 `verify`。需两层同时同意 lane/run ID、探针、receipt / terrain / source / platform SHA 与读数才接受该格；共同 envelope 通过不是平台审核。不存在预定格目录为 `NOT_RUN`；有归档但缺件、哈希不符或平台审核失败为 `REJECTED`；规范失败打包保持 `FAILED`，均不贡献已测候选/列分母，也不产生观察样本值。原生 12×52 列实读耗尽才是 `UNAVAILABLE`，仍只是地形。`replay` 不扫描其他目录补位，也不因另格/旧档合格而换 seed、跨层成对或递补。

**24 格必须全签收**才可按冻结算法报告每层最低 seed index 的已成地形配对，最多 3 对。重复 run ID 拒绝；没有完成时晋级清单为空。退出 `3` 表示仅缺格的不完整矩阵，`2` 为失败/拒绝/坏输入，`0` 为纯 plan 或合规完整**地形**矩阵（包括完整无配）。`observation_status=OUT_OF_SCOPE`，没有野蜂/蝙蝠计数字段，不给缺证 cohort 补零，也不生成后续窗口。将来真正观察零仍须完整真人窗口、原生到达核验及同窗蝙蝠正控，此处不实现、不放宽。

本分片 **12 项**内存测试用合成 bytes 驱动真实 shared envelope，用替身回传两端 CLI 结果来测试配对门禁、不同证据或假成功的拒绝；不写任何回执、pinset、游戏文件或窗口。另分别复跑共同 **18**、Forge **11**、26.3 **17** 项原合约，独立测试各层。合成 `ANCHOR_READY` / `UNAVAILABLE` / 正常 PID 字样只用于证明校验分支，**不是地形、真实进程或 observed zero**。冷回放只核验原件之间的关系，不是宿主签名，也不能从文件推断当时确实按时序启动、只尝试一次或实际有人抵达；这些仍需主窗受管记录。无游戏、Gradle、实例、槽或系统 TEMP 操作；Git 由主窗接手。
