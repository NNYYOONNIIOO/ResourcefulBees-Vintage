# 固定 26.3 外环地形 sidecar

同一 seed `1313166164`、同一个冻结 [ring320 请求表](../windowNavigation/outer-ring.json)，SHA-256 `0db0327e3b5af1fdf43c44e53d292e2df0953a5f26ac26855f4cc94cef24c6c8`。40 个中心按 `(x²+z²,z,x)`；每处先实读原顺序全部 52 列，然后才判 `dry_clear`、脚部 Plains 和 `>=39/52`。完全耗尽才是 `UNAVAILABLE`（40 处、2,080 列）；不是零蜂，也不续写旧 81 点档。

## 制品边界与离线核查

- 从已实跑的现代 81 点 scout JAR（`1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8`）取固定入口。只将 pin 核对后的 `BlindTerrain` 选择器按冻结 frame 编译进独立 JAR（两项字节变化：`BlindTerrain.class`、`BlindTerrain$Survey.class`，另加原 frame 字节资源）。启动、`NativeTerrain`、碰撞和生境读取、固定 NeoForge 改版客户端、mod 元数据全保留；不含 Forge/End 变更，也不改现代 81 点制品。候选表在离线打包时由按 SHA 校验的 frame 生成，不在游戏内选择额外输入。
- 仍是真正 fresh Normal Overworld 的 `LevelEvent.Load`、原生噪声柱、脚部-头部空间、脚下支撑和原生 `BiomeManager` zoom。前后均查未初始化、tick=0、game time=0、零 holder。对照的是装饰前的地形资格，不是路况、巢、蜂、自然刷怪或真人窗口。
- 复用已冻结 runner 的私有函数全局：启动、PID+exit 0、来源、BEGIN/COMPLETE、归档及退出确认后的槽回收不变。外环 `verify` 另外强制固定探针 SHA、receipt 名空间、frame/schema、完整前缀和原 terrain SHA。`BEGIN` 绑定实际加载的包含 frame 的 probe SHA，`COMPLETE` 绑定带 frame pin 的原 terrain 字节、状态和候选数。旧 81 点和外环的回执不能互换。
- 已跑离线 Java 25 编译、ASM 固定引擎/原生读路径、Java 夹具（首匹配、完整耗尽、缺列/脚部边界），以及 7 项 Python 测试。编译约 6 秒，仅用现有验证根 `tmp` 的可回收 scratch，不跑 Gradle、无网络下载。夹具不生成真实回执。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$root = "$repo\src\openWorldLooseBeeSmoke"
$ring = "$root\terrainReferenceRing"
$jar = "$v\tools\rb26-open-world-loose-bee-ring-terrain.jar"
$sha = 'c3c66ebba16226335acbacf91c81efcac08ee4f8ba832e4fb9b2298b5508e753'
$pins = @('--java-home', 'D:\java25', '--client-jar', 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
python -B -m unittest discover -s $ring -v
if ($LASTEXITCODE) { throw 'Reference ring adapter tests failed' }
python -B "$ring\run_ring.py" build @pins  # 可选离线重建，不留 JAR
if ($LASTEXITCODE) { throw 'Reference ring build failed' }
# 已导出，不覆盖。如有需要从同一固定 base 重新导出：build @pins --jar-out $jar
python -B "$ring\run_ring.py" check @pins
if ($LASTEXITCODE) { throw 'Reference ring inputs rejected' }
```

## 只由主窗运行（已完成，命令留作溯源）

`check` 已在实际固定 Java 25、客户端、现存 `source-rebuild-26.3` 与导出的探针上返回 `INPUTS_CHECKED_NOT_OBSERVED`。主窗确认前一 JVM 已退出、唯一 `run\rb-active-instance` 空闲才 `run`；该勘察不需真人操作，用原私有桌面 launcher，**不是**真人驻点入口。原 81 点墙钟为约 23 秒，仅供参考；本次外环回执记录约 39.5 秒；480 秒是 runner 上限，不是预计耗时。以下 `run` 是当时的启动入口，不要用同一回执名重跑、覆盖或手动清槽；现用 `verify`。

```powershell
$name = 'rb26-loose-ring320-terrain-01'
$archive = "$v\receipts\$name"
python -B "$ring\run_ring.py" run @pins --probe-jar $jar --probe-sha256 $sha --receipt-name $name
if ($LASTEXITCODE) { throw 'Reference ring run failed; keep evidence and inspect slot state' }
python -B "$ring\run_ring.py" verify --receipt "$archive\receipt.json"
if ($LASTEXITCODE) { throw 'Reference ring receipt rejected' }
```

新档保存 `receipt.json`、`terrain.json`、`terrain-source.json`、`protocol.json`、`preflight.json`、`java.args`、`spec.json`、`client.log`、`desktop.txt`。验收退出 `0` 也可能是完整 `UNAVAILABLE`；按状态和分母解释。不要用原 81 点 `anchor` 或 `bind-forge` 消费这个 terrain。

## 已归档的双侧实测（只读回放）

主窗的固定 26.3 run `275b73c3-3d68-4946-ae74-2ed3496207fc` 正常退出（PID `22276`，exit `0`，约 39.5 秒）；已独立重放 `run_ring.py verify` 和双侧 `pair.py terrain`。两侧原回执、地形和已加载探针绑定到本页同一 frame、seed、父协议；不与旧 81 点混配。

| 侧 | 原回执（在验证根 `receipts` 下） | 读过的候选 / 固定上限 | 原始列数 | 结论 |
|---|---|---:|---:|---|
| Forge R54 + 官方 FFD 1.7.1 | `open-world-forge-plains-loose-terrain-ring320-r54-01.json` | 25 / 40（首合格即停） | 1,300 | `ANCHOR_READY`，第 25 处 `(-320,63,192)`，`41/52` |
| 固定 26.3 | `rb26-loose-ring320-terrain-01/receipt.json` | 40 / 40（耗尽） | 2,080 | `UNAVAILABLE`，无可绑定的锚点 |

- Forge receipt SHA-256 `08fa4ad65f66109fce64fe2c7a0e55d22f15c131095481ced115b00398be4738`；terrain `ab16369d87a671f0a0f5a9e130a017463b149364f9aa33475d38a9966a301ae0`；探针 `4c3adf10d43e3f2095c0848c2b119336d996086785c750d05f128902c5b40d23`。
- 现代 receipt SHA-256 `3d69f3fbbaacdb16fdb3e7f20007dc015fb2196e12f8a20e3b96a4d3e721ffa2`；terrain `35ed2dda27d2ab75d1f33207a2f1f46641adfa49c205a178659cc8fc71dc8745`；探针就是上文固定 `$sha`。`BEGIN` 绑定实际探针，`COMPLETE` 绑定该 terrain 和 `UNAVAILABLE 40`；地形来源记录采集前后均为未初始化、tick/game time=0、零 holder。
- 现代原行只读统计：40 个中心中 7 个脚部生境为 **exact** `minecraft:plains`，其中 6 个同时 `dry_clear`。但 **40 处中没有一处达到 `39/52`**，最大 `26/52`；2,080 条列记录中 425 条是 exact Plains（相邻窗口可重叠，不是 2,080 个独立抽样）。所以本次耗尽由冻结的覆盖门槛充分解释，并非超时、读取中断或缺少所有 Plains；不据此推断其它 seed/半径，也不把 `sunflower_plains` 并入。
- 配对结果 **`PAIR_TERRAIN_UNAVAILABLE`**，`unavailable_lanes=["reference"]`。Forge 是唯一有地形资格的一侧；可做单侧时必须另开真人窗口，不是配对样本，更不能把 Forge 坐标给现代。现代此 frame **不启动玩家窗口**，未观测蜂，不能计零。旧 `rb26-loose-terrain-plains-01` 仍是独立的 **81/81、4,212 列** `UNAVAILABLE`，没有被此次覆盖。

```powershell
$fr = "$v\receipts\open-world-forge-plains-loose-terrain-ring320-r54-01.json"
$rr = "$v\receipts\rb26-loose-ring320-terrain-01\receipt.json"
python -B "$ring\run_ring.py" verify --receipt $rr
if ($LASTEXITCODE) { throw 'Reference ring receipt rejected' }
python -B "$ring\pair.py" terrain --forge-receipt $fr --reference-receipt $rr
if ($LASTEXITCODE) { throw 'Ring pair receipts rejected' }
```

## v2 计划接口边界（本轮不适用）

`PAIR_TERRAIN_READY_NOT_OBSERVED` 只表示两侧同一 frame 各有地形资格；`PAIR_TERRAIN_UNAVAILABLE` 指出缺资格侧。只有前一状态可以选择做**离线草案** `check-plans`：Forge 继续用原 `rb-forge-open-world-loose-bee-plan/v1` 文件和原窗口 JAR；现代草案 `rb26-open-world-loose-bee-plan/v2` 采用原 v1 字段加 `frame_sha256`，`scout_sha256` 要等于那份现代 terrain **原字节** SHA。两个草案必须使用各自的锚点/覆盖，四个 scout/window run ID 互异，窗口使用不同的新档名。Forge 实查 terrain 对应的 Port JAR 和窗口 JAR；现代 `probe_sha256` 仅核对字段语法、绑定到 plan 原件，**没有核验现代窗口制品**，不填旧窗口 JAR 冒充外环。本轮地形不合格，停在 `terrain`，未创建 v2 观察器或真人计划。

```powershell
# 仅在两端先有可用 terrain、又有两份外部审核草案时检查；不写 plan 或启动。
python -B "$ring\pair.py" check-plans --forge-receipt $fr --reference-receipt $rr `
    --forge-plan $forgePlan --reference-plan $referenceRingPlanDraft `
    --port-jar $pinnedR54Port --forge-observer $forgeWindowProbe
```

通过也只会返回 `PAIR_PLAN_BINDINGS_VALID_NOT_RUNNABLE`。现有现代窗口 observer 与 witness replay 均只接收原 ±256 的 v1；**不启动它来试环**，也不把环的计划伪装成内圈。未来真正玩家窗口仍须各用 fresh Normal 世界、一个可见桌面真人走到并安全驻留各自锚点，禁止传送、世界复用、干预生成或第二玩家。沿用固定晴晨、水平 128、1,200 预热 + 6,000 连续逻辑 tick、10 视距（现代模拟 10）、墙钟预算和确认同窗原生蝙蝠才可计零的规则。计划未证明任何暴露或到达，缺真实窗口不填零。
