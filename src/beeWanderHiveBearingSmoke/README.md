# R62：默认空闲漫游的脚位方块见证

同目录的 [P3 在途闲逛交接侧车](HANDOFF.md) 是独立案例，复用入口但不复用本页的 R62 回执。

**R62 正式包默认客户端 6/6 通过，主窗已冷验。** 本专项只验证 `a3cb14e7` 的默认漫游目标按蜂脚所在方块判定 22 格巢距阈值；不验证自由生成、开放世界频率、路径跟随或 AI 调度。没有复用或补采 Plains 任何格。源码对照见[阈值修复说明](../../docs/BEE_WANDER_HIVE_BEARING.md)。

## 六次定向选点

沿用 `manualModeSmoke --wander-selection --phase default` 的私有桌面、单槽、默认配置和新建超平坦集成世界。侧车只替换**探针副本**的两个 `WanderSelectionWitness` 字节码条目；原探针和 R62 生产包均为只读固定输入，无改动也不重跑旧九案。同一个 33×33 石质支撑面、其上空气、两个由真实官方 FFD 1.7.1（`9983436`）方块创建的有效蜂巢。每次从真实注册构造煤蜂（不加入实体 tick 或生成池），调用它已经安装的默认漫游目标，用固定**实体 RNG**初值 0。探针只在导航入口记录生产请求的方块后返回空路径；没有自己实现或指定目标选点。

坐标相对于公共基准 `(chunk 中心 X, 66, chunk 中心 Z)`。蜂的相对 X/Z 均为 0.5。在同一支撑面比较 `Y+0.25` 与 `Y+0.75` 时，脚位完全相同；第三案 `Y+1.25` 真正进入上一格，只把地板也上移一格以保持相对采样几何，**巢不动**。下表的距离均为到巢的方块坐标差平方；22 格的实际边界是 484，严格 `< 484` 才按视线。

| 相对蜂 Y | `(21,-6,0)` 脚 / 旧距离² → R62 请求 | `(18,12,4)` 脚 / 旧距离² → R62 请求 |
| ---: | --- | --- |
| 0.25 | 477 / 477 → `(2,0,4)` | 484 / 484 → `(4,0,-2)` |
| 0.75 | 477 / 490 → `(2,0,4)` | 484 / 461 → `(4,0,-2)` |
| 1.25 | 490 / 490 → `(4,1,-3)` | 461 / 461 → `(2,1,4)` |

**离线实证：** `build` 从 SHA 固定的 R61/R62 SRG 包只抽取 `BeeWanderTargets.class`、反向映射后在相同的 Java 8 / 映射 Forge / FFD 内存夹具复放。R61 只在 `Y+0.75` 错两案，分别请求 `(4,0,-3)` 和 `(2,0,4)`；R62 六案均如表。各案只有一次请求，下一 RNG 值都为 `2106563691`。这隔离的是发行包的目标选择类，不是把整份 R61/R62 作为 stock 游戏运行。[离线实测 JSON](offline/observed-r61-r62-mapped.json) SHA-256 `bae4cdaa965a5ea19f8223405e7690ac9b142e258a999c9a5cff5f37f703d72e` 明标 `not_stock_run`，冷验不接纳为运行回执。

## R62 实机边界

验证根 `receipts/wander-feet-ffd171-r62-default.json`，SHA-256 `430a4421b78fd3fac96bab25e68c70c28c1a2dcae6448f149f62c19265715aab`。正式 R62 SRG 包配官方 FFD 1.7.1（`9983436`），默认配置、新建超平坦夹具（维度 0，基准 `(968,66,24)`）。启动器确认私有子进程 PID `30152` 退出为 `0`；回执记录 `discard_after_receipt` 回收策略。

六案各观察到一次生产导航请求，下一 RNG 值均为 `2106563691`。`Y+0.25` 和 `Y+0.75` 的脚位相同，巢距平方 `477`（阈内）和 `484`（恰在阈值，不走阈内分支）的两案分别保持 `(2,0,4)` 和 `(4,0,-2)`，未被旧取整算出的 `490` 和 `461` 翻转。`Y+1.25` 确实换脚位方块时，抬高支撑面但保持巢不动，巢距平方变为 `490` 和 `461`，实机分别请求 `(4,1,-3)` 和 `(2,1,4)`。证据止于默认漫游目标提交的方块，不表示蜂已飞抵或自然出现。

## 离线制备、主窗运行和冷验

本地只需已有 Java 8 JDK、Python 3.10+、验证根映射缓存及 R62 构建输出，不下依赖、不跑 Gradle。可直接用已冻结侧车；若要重新制备，用新 `--attempt`（输出只在验证根专用 `tmp`）。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\beeWanderHiveBearingSmoke'
python -B "$s\probe.py" --validation $v build --attempt cold-main
python -B -m unittest discover -s $s -p test_contract.py -v
```

**如需复放，仅主窗在原槽空闲时运行。** 下面固定 R62 归档包 SHA `a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01`、官方 FFD 与已冻结侧车。若用重新制备的同源侧车，指定其路径和单独核验过的 SHA。只复用 `run/rb-active-instance`，不新开验证根或使用任意既有存档；原启动器在确认子进程退出并写入回执后按原策略回收临时集成世界。回执名用新的前缀，不覆盖。

```powershell
$probe = "$v\tmp\bee-wander-hive-bearing-release\frozen-r62\rb-wander-feet-r62-srg.jar"
$probeSha = '1edae34e55f02cc2e17d797a8b8aef3d99d4b3c4ab18066853951364de8e7d5f'
python -B "$s\probe.py" --validation $v run --probe $probe --probe-sha256 $probeSha `
  --receipt wander-feet-ffd171-r62-rerun01
if ($LASTEXITCODE -ne 0) { throw 'R62 feet-block witness did not pass' }
```

上面复放示例会写入 `receipts/wander-feet-ffd171-r62-rerun01-default.json`，下方冷验的是已归档的 R62 实测回执。旧 launcher 的 `passed: true` **仅**表明 stock 客户端及通用合同结束；要看到新包装器报 `PASS R62 stock feet-block bearing, 6/6` 才通过本专项。新合同绑定包/探针/FFD SHA、默认配置、启动/退出与私有 PID、完整有序的六行原观测及精确的目标和 RNG 值；没有 stock 回执不得报实机通过。用成功运行打印并另行登记的回执 SHA 冷验（不从待核验文件重取充当 pin）：

```powershell
$recordedReceiptSha = '430a4421b78fd3fac96bab25e68c70c28c1a2dcae6448f149f62c19265715aab'
python -B "$s\probe.py" --validation $v check --probe $probe --probe-sha256 $probeSha `
  --receipt "$v\receipts\wander-feet-ffd171-r62-default.json" --receipt-sha256 $recordedReceiptSha
```

八项 Python 合同测试的伪回执只用于反例，覆盖旧半格输出、错目标/几何、缺失和重复/乱序、错误包/FFD/退出，以及旧 lane 或映射结果冒充 stock。本合同不判定自然世界的任何出生数、概率或频率。
