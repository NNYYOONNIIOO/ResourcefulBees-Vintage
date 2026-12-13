# 26.3 Plains multi-frame · 单槽主窗宿主

本目录只负责固定 `source-rebuild-26.3` 地形 scout 的暂存、监护与归档。`../reference` 探针/回放、共同 frame/pinset、旧 ring、Forge 端和生产均不改。不含玩家窗口、蜂巢/蜂读取或人口调查。`inspect`、`check`、`verify` 和单元测试均不启动游戏，不创建 campaign、不查占用状态也不预留槽；只有主窗另外批准的 `run` 写运行树或回执。没有 Gradle、依赖下载、第二实例或系统 TEMP。`run` 的 JVM HOME/TEMP 沿用审计好的同槽 `home`/`tmp`。

## 离线先验（当前已通过）

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$m = "$repo\src\openWorldLooseBeeSmoke\terrainMultiFrame"
$h = "$m\referenceHost"
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$pinset = "$m\pinset.offline.json"
$pinsetSha = '3d640fb084ac3111b5169143e73863be16dc024c66f09c3fa4dc6adb86b193f0'
$lane = 's01-n-reference'
$pinned = @('--pinset', $pinset, '--pinset-sha256', $pinsetSha)

python -B -m unittest discover -s $h -v
python -B "$h\run.py" inspect --lane-id $lane
python -B "$h\run.py" check --lane-id $lane @pinned
```

`inspect` 只读冻结协议和 lane 顺序。`check` 验官方 `D:\curseforge\minecraft\Install\versions\26.3\26.3.jar`、`D:\java25`、已有 `source-rebuild-26.3` 的已审依赖/资源、RB exploded classes/resources 与固定 JAR、缓存探针 `$v\tools\rb26-open-world-loose-bee-multiframe-terrain.jar`（SHA-256 `4593c56ed1ac21d87d33bded3d2ecb3ed34be3b51c5a94cc06f787860f436680`）和私有桌面启动计划。精确 path 默认值如上，不必导出或重建 JAR。只给 `check` 传 `--receipts-root` 才只读检查该 campaign 的前序，不需要先有 Forge 回执便能做缓存检查。两种输出均 `run_authorized: false`。

离线通过 19 项宿主内存测试（含伪进程接口、marker/raw、归档顺序、退出、预算、保留策略），原参考 adapter 17 项、共同 18 项。只读历史 `rb26-loose-ring320-terrain-01` 的真实私有桌面 transcript（PID `22276`、exit `0`）及 212,618 字节旧日志，仅验证格式/读文件接口，旧日志不构成任何 multiframe 数据。没有本宿主生成的实机回执。

## 主窗获准后：一条命令只运行一格

`$campaignRoot` 必须是位于 `$v\receipts` 下的**既有双方同一 campaign 目录**，不是槽、不是新实例。首次选定 campaign 目录由主窗创建一次，双方使用同一路径。首个现代格 `s01-n-reference` 是总序 #2；同目录须先有真实、已结算的 `s01-n-forge/receipt.json`。该次成功/失败后都不要改名重跑。以后由共同 `schedule` 决定 `$lane`；不跳序、不合并、不自填世界 PIDs/种子。前序检查只验证共同回执和退出已结算，不替代另一侧的 platform replay。

```powershell
$campaignRoot = "$v\receipts\rb-loose-bee-terrain-multiframe-01"  # 或实际已统一指定的 campaign
python -B "$h\run.py" check --lane-id $lane --receipts-root $campaignRoot @pinned
# 仅在主窗确认空闲唯一槽并批准存档收尾之后：
python -B "$h\run.py" run --execute --allow-transient-native-save `
  --lane-id $lane --receipts-root $campaignRoot @pinned
$receipt = "$campaignRoot\$lane\receipt.json"
python -B "$h\run.py" verify --receipt $receipt @pinned
```

宿主排他取得 `$v\run\rb-active-instance` 后重查完整前序、目标格/以后格均无领取目录、UUID 不重复。只在新槽写该 adapter 派生的启动文件（不放 Controller 夹具）及唯一固定探针，绝不预填 `saves`。私有 launcher 账本记同一个 stdout 句柄的原始 banner/child PID/exit；须与实际 wrapper 退出相符、非 `STILL_ACTIVE` (259)。观察时间上限为 JVM 420 秒（旧 launcher 超时终止后最多再等 30 秒），整个 wrapper 480 秒；超时/强退没有 terrain verdict。

### 两种证据不混用

1. **采样证据。** 冻结 sidecar 在 native `LevelEvent.Load` 原生初始化之前采样；两个边界均 `tick=game_time=chunk_holders=0`、`initialized=false`，与三份原始 JSON 和 `BEGIN → RB26_MULTI_TERRAIN_RUNTIME → COMPLETE` 绑定。宿主在 wrapper 仍 pending 时，读取紧接已刷出的换行 `COMPLETE` 截止的 `pre-init.log` 和三个原始文件字节；实际退出后重新读取、要求原始文件完全相同且 `jvm.log` 保留此前缀，再做冻结 adapter 的完整回放。`host-receipt.json` 另记此前缀长度及四份 SHA。宿主轮询发生在 marker 已写出之后，不是另一个引擎边界，不能证明轮询时仍零 holder；错过实时捕获则拒绝，不拿退出后读到的文件补成实时证据。
2. **原生临时存档。** 在确认同一 JVM 退出后，只盘点 `game/saves/rb-loose-multi-<uuid>`，拒绝别的存档名、多存档、链接/重解析点（包括 NTFS 硬链接文件）和不合预算的树。上限 2,048 项、深 12、相对路径 UTF-8 ≤240 B、单文件逻辑大小 ≤64 MiB、合计 ≤256 MiB。`save-inventory.json` 只记录目录/文件名与逻辑大小，不开读、不复制或归档任何存档内容。预算是**签收上限**，不是实时 OS 磁盘配额；此盘点不是逐文件创建时序。正常游戏可能在 `COMPLETE` 之后继续准备 spawn、写入和关闭；也不能断言 marker 前没有 lock/metadata，或者整个 JVM 零区块、零 tick、零写盘。退出后的 `options.txt` 不是证据，归档的是已提交的启动配置原字节。

同一格目录另有原契约 `receipt.json` / `platform-receipt.json` 与原附件；新 host ledger 不扩展旧 schema。退出 `0` 只对应合格 `ANCHOR_READY` 或真耗尽 `UNAVAILABLE`，不代表到达/零到达。启动/证据异常是退出 `2`；可确认退出的失败记录 `FAILED` 和有界原日志（超限/仍在写时只保诊断尾部），`FAILED` 不算耗尽。如果尝试启动但实际退出未能确认，只写 `host-receipt.json`（`UNCONFIRMED_CHILD`，不发布共同 `receipt.json`），保留槽；此时同一 `verify --receipt ...` 参数可回放 host failure，但不会给平台 pass。先内存回放；证据排他写入并刷盘后链接最终回执，再从磁盘重放后回收自己槽；启动暂存异常、存档安全检查拒绝、发布失败或退出未知均不自动清槽，不改名规避。由主窗独立核实实际进程及诊断后处置，绝不复用留下的存档。
