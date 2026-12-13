# Forge 2859 / FFD 1.7.1 · Plains multiframe（离线冻结）

**只有 `build`、`check`、`verify`，没有 `run`。** 本切片不启动/暂存 Minecraft、不占或回收单槽，也不写真实 lane 回执。只新增本目录；旧 81 点、ring320、共享 frame/contract、参考端、生产和总录原样保留。

## Peirce／主窗交接

- 固定 frame 原字节 `2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89`，请求表 `4bf6441b760c12b4391afbed3217654d7c301486df69422d3b395775700364f0`，共同父协议 `f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6`。用共同 `contract.py schedule` 的原序：seed index 1–4、每 seed N/M/F，奇数 Forge 先，偶数 26.3 先。不得基于结果换种、调序或合并不同层的世界。
- Forge 导出 `tools/rb-open-world-loose-bee-multiframe-forge.jar`，SHA-256 **`bbc8cb25901a4a45423d62ed30a57724c4709e543eac5f9b1d01b660cb5e3449`**。这一值交给主窗填入共同外部 pinset 的 `probes_sha256.forge`；本适配器不生成 pinset。父协议和双平台 marker/回执由共享代码校验，平台附件分类独立。
- [离线验证回执](offline-verification.json) 记录可重跑的 JDK 8/SRG 检查、真实缓存预检和内存测试。其 schema 特意不是 lane receipt；没有真实子进程记录、地形结果或 promotion 输入。

## 精确离线命令

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$m = "$repo\src\openWorldLooseBeeSmoke\terrainMultiFrame"
$a = "$m\forge"
$g = "$env:USERPROFILE\.gradle"
$jdk = 'C:\Program Files\Java\jdk1.8.0_202'
$b = "$v\port-build\build"
$base = "$b\open-world-loose-bee-terrain-forge\srg\rb-open-world-loose-bee-terrain-forge.jar"
$map = "$b\createMcpToSrg\output.tsrg"
$probe = "$v\tools\rb-open-world-loose-bee-multiframe-forge.jar"
$r54 = "$v\inputs\resourcefulbees-1.12.2-r54-6d7e8c9e.jar"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"

python -B -m unittest discover -s $a -v
python -B -m unittest discover -s $m -p test_contract.py -v
python -B "$a\run.py" build --jdk $jdk --gradle-home $g --base-probe $base --mapping $map --ffd-jar $ffd
# 仅当目标不存在时追加 --jar-out $probe，不覆盖，不创建新产物目录。
Get-FileHash -Algorithm SHA256 -LiteralPath $probe
python -B "$m\contract.py" schedule
```

真实 `check` 由主窗传入独立固定的双端 `$pinset` 和 `$pinsetSha`。不会读取或预留运行槽。固定 R54 归档和官方 FFD 文件用 SHA 校验；不可替换为当前共享 `libs` 构建。只有真的有对应归档时才调用 `verify`：

```powershell
python -B "$a\run.py" check --seed-index 1 --band N --pinset $pinset --pinset-sha256 $pinsetSha `
  --probe-jar $probe --port-jar $r54 --ffd-jar $ffd --gradle-home $g
$receipt = "$v\receipts\rb-loose-bee-terrain-multiframe-01\s01-n-forge\receipt.json"
python -B "$a\run.py" verify --receipt $receipt --pinset $pinset --pinset-sha256 $pinsetSha
```

## 已离线核验的边界

- 从 SHA 固定的旧 Forge adapter 生成最小启动/读区块绑定：保留已审 FML server thread / lifecycle、真实 Normal `WorldServer` 和 `FMLCommonHandler.exitJava`。复用原 Tweaker、JAR 来源检测、柱碰撞视图的字节。启动时检查真实 staged probe、Forge、活动 RB / FFD JAR，以及固定 parent protocol；两次核对实际世界 seed（`WorldInfo` 和 `World`）、维度/Normal 型、空玩家与零时间。无旧种子回退。
- `FrameRequest` 在 provider 调用前按 lane 和角色核对精确 XZ（含负坐标）；不是把整个区块或方框作为白名单。每点按冻结的 ±128 圆窗读取全部 52 列，真实脚位、净空、全块支撑和原生表面/column biome，不用默认 Plains。只允许 requested prefix 的原生未填充区块，按对象身份复查；不采集实体、巢或刷怪表，不推进 tick 或调用 population。资格仍为干燥可站立、中心精确 Plains、至少 39/52。完整 12 点仍失败才是 `UNAVAILABLE`，采集中断不算耗尽。
- Java 8 离线 `javap` 检查实际 SRG 读路径、角色、provider/population 调用及缓存原生生成／填充门；实际打包 reader 接惰性测试 provider，遍历 12 条 lane 的总计 144 中心和 7,488 列，覆盖错误角色、同区块偏移别名、跨界、预载、外部加载、替换和标记 populated 拒绝。1／3／12 个候选的合成 raw/source/marker 被 Python 原字节回读。它们只验证约束，不是引擎读数。旧 R54 ring 的真实证据不算本 frame 的实机结果。

## 后续若批准，单槽只需接宿主适配

1. 主窗消费 `contract.py schedule`，逐格用既有 `runtime_slot` 建 fresh profile，并使用一个新 canonical UUID。把诊断 JAR 放在现有槽的 `profile/rb-open-world-loose-bee-multiframe-forge.jar`（classpath 第一项，不是 mods）；按旧 runner 文件名在 `profile/mods` 暂存 R54 和官方 FFD；把固定父协议原字节放 `profile/blind-terrain.protocol.json`。复用 `adapter.py` 的 `preflight`、`argv`、`staged_paths`，从实际暂存/缓存字节量出 SHA。只传 `rb.forgeTerrainMulti.{id,seedIndex,band,probeSha}`，没有坐标、任意 seed 或旧默认值。维持旧 900 秒运行边界、受控环境、单一合流 stdout/stderr，不批量在一个 JVM 内换世界。
2. JVM 成功路径只写一次 `profile/terrain.json` 与 `profile/terrain-source.json`，按共同格式先 `BEGIN` 后 `COMPLETE`，后者绑定两份原字节。真实 child PID 和 exit 0 确认后，依旧 runner 的 `audit_world`（在私有函数 globals 仅用 `rb-loose-multi-<uuid>` 替换 `WORLD`，不改旧实现）用 `world_regions(spec, prefix_count)` 白名单审计世界树。无 `level.dat`、普通服务端配置、越界 region 或实体/区块存档；只准新 `session.lock` 和合法的空 Anvil lookup headers。把 8 字节锁原样归档。不要根据回执倒填 world audit。
3. 同一 `$v/receipts/<campaign>/<lane_id>/` 按 [共同规范](../ADAPTERS.md) 归档原件。Forge `platform-receipt.json` 只含共同六身份、`schema: rb-open-world-loose-bee-multiframe-forge-platform/v1`、`pinset_sha256`、实际 `child_pid/child_exit_confirmed/jvm_exit`、`runtime: {path,policy:"discard_after_receipt"}`、旧形状 `world_files`（世界相对路径到 SHA）、`files`（`blind-terrain.protocol.json`、`launch.json`、`session.lock` 原字节 SHA）。`launch.json` 的 schema 为 `rb-open-world-loose-bee-multiframe-forge-launch/v1`，含实际 `cwd`、完整 `argv`、`gradle_home`、由已校验 Forge manifest 解折的 `forge_class_path`、`inputs`（`staged_paths` 各项实际 `{path,before_sha256,after_sha256}`）、原始合流日志 `jvm_log_sha256` 和实际 child 三项。`verify` 先跑共享 replay，再将这些原件、精确 lane/JAR classpath、两侧 pinset、日志原字节、退出与实际可写范围绑定；它不是宿主签名。`FAILED` 不是通过，也不是耗尽。只有确认退出且证据持久化后才能回收；本离线工具不提供这些运行操作。
