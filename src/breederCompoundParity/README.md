# 育种配方：平面 `neoforge:compound`

给一个育种槽同时接受数据包维护的标签和少数配方专用物品，不必展开标签成员或新建中间标签。这里是 OR（任选一个分支），不是已签的差集或交集。共用[数据包夹具](../test/resources/breeder/compound-packs/feed-union/)只使用已存在的 1.12.2 物品：

```json
{
  "neoforge:ingredient_type": "neoforge:compound",
  "children": [
    "#rbcompound:apiary_feed",
    ["minecraft:allium", "minecraft:oxeye_daisy"],
    "minecraft:dandelion"
  ]
}
```

## 可移植边界

- 固定 26.3 `BreederRecipe.MAP_CODEC → ParentInput.CODEC → Ingredient.CODEC`（`optional` 也走 `Ingredient.CODEC`）。缓存 NeoForge `26.3.0.46-beta` 的 `NeoForgeMod` 将 `neoforge:compound` 注册给 `CompoundIngredient.CODEC`。字节码及 Java 25 真 Codec 证实：任一子项匹配即可，列表至少一项；`children` 优先，缺失或外形非法时可读旧名 `ingredients`。
- Forge 只在 `BreederRecipeData` 添加该类型。`parent`、`feedItems` 和 `optional` 仍用同一入口。每个子项限旧解析已支持的普通物品 ID、非空 ID 数组或 item tag；标签与 metadata 继续走现有解析。允许双方都存在时有效的 `children` 优先，也允许缺失、非数组或空数组时回退到合法 `ingredients`。
- 若已给出非空 `children` 列表，但其中有无法在旧版表示的子项，则拒绝整条配方，不退回 `ingredients`。原生可解码的嵌套主表可能具有不同语义；不能用别名替代。嵌套谓词、捕获罐谓词、组件条件和未知旧版 ID / tag 不在本切片。此边界不声称复刻 26.3 对每种错误的回退。
- 不改默认包、物品/实体注册、共享加载器、配方优先级、结果解码、机器事务或展示/UI。此前因该平面谓词而被拒的包，现在可按既有优先级生效。

## 离线红绿验收

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederCompoundParity'
python -B "$s/check_offline.py" --raw
```

1. `REFERENCE_26_3 compound=or ...`：固定 26.3 源哈希、缓存 RB 构建和 NeoForge JAR 校验后，以 Java 25 在只初始化注册表和标签的 JVM 中读同一份 JSON。兰花、绒球葱、滨菊、蒲公英可用；虞美人和单朵兰花不可用；别名、优先顺序、外形回退与嵌套主表边界分别核对。
2. `BASELINE_R65 ... Unsupported breeder ingredient`：归档 `resourcefulbees-1.12.2-r65-ee10577e.jar`（SHA-256 `ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d`）经本地映射后，确认其 JAR 拥有实际解码器；同包失败，20 条既有配方和 active 引用不变。
3. `OK (18 tests)`：归档 R65 上仅覆盖候选 `BreederRecipeData.java`，通过 3 项新回归及 15 项常规育种回归。对四种可用食料分别调用真实 `TileBreeder.update()`：第 99 次仍没扣料，第 100 次核对库存 NBT，扣两份食料、一份燧石、一份海晶碎片，保留亲本，加入一颗金粒和两个玻璃瓶；滨菊虽命中两个分支，只提交一次。虞美人与单朵兰花全程零进度、库存不变；畸形子项拒绝且不发布快照。

主窗合批的定向过滤：`--tests com.teamresourceful.resourcefulbees.data.BreederCompoundTest`。可传 `--only reference`、`--only baseline` 或 `--only forge`（R65 红绿）。沿用缓存 Java 25、Java 8u202、Forge 2859 映射与官方 FFD 1.7.1 Curse `9983436`；无需 Gradle、联网、实例或系统 TEMP。专属编译目录在既有验证根 `tmp/breeder-compound-*`，退出清理。此证据不含现代世界、实机 `/reload`、自然机器 tick、GUI/JEI 或存档回放；没有重跑 R63/R64。

[原始离线 JVM 日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-compound-r65-a-b-offline.log)，SHA-256 `fd8293e4ad10f574ee626222b8f947606fab4e3629269c7d839e3527b00f85a2`。

## R66 单槽验收（实机及独立冷回放均通过）

`--compound` 复用 [R63/R64 runner](../breederDifferenceParity/run_stock.py)、私有桌面启动器和 `run/rb-active-instance`；只在冷编时给同一 Java 模板绑定三份夹具文件和六路库存。旧 Java 源、R63/R64 模式和回执不变。每次只加载发布包、官方 FFD 1.7.1（Curse `9983436`）和这个探针，使用一个 fresh 超平坦生存整合服，不复用存档。

- [R66 构建 pin](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r66-build-pin.json)：生产点 `7361796b`，[归档 SRG 发布包](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r66-7b4b7fba.jar) SHA-256 `7b4b7fbad65541d4f70d2e6670be874761211637878da868362134677b507760`，Forge `14.23.5.2859`、Java 8u202。
- [已归档 SRG 侧包](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-breeder-compound-r66-srg.jar) SHA-256 `1cadfed1bbe8c28322895c178dcc8ae687a516c479a2ebaef29d121f74b8b29a`。独立冷编字节一致，`preflight` 已过。现有 `test_stock.py` 13 项合成合约全过；R63/R64 真回执只读冷回放仍通过，显式 compound 模式拒收这两份旧回执。

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederDifferenceParity/run_stock.py'
python -B (Join-Path (Split-Path -Parent $r) 'test_stock.py') -v
# 可选：冷编不发布；如需重建归档侧包，去掉 --check-only。
python -B $r --compound build --check-only
python -B $r --compound preflight
```

签收只需冷读归档，不启动游戏：

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederDifferenceParity/run_stock.py'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts'
python -B $r --compound verify --receipt "$v/breeder-compound-r66-01.json"
```

**实测并签收：**主窗实跑一次 `breeder-compound-r66-01`，run ID `01781d19f094482caa055f18cb336edc`，JVM 确认退出 `0`、输入未变。独立冷回放得到 `PASS_REPLAY`，原始 TSV 与 JSON 的 run ID 和 TSV SHA-256 一致。tick `50` 的真实世界包 `/reload` 返回 `1`，配方数 `20→21`，仅新增 `rbcompound:feed_union`。tick `50/149/150` 共 18 行，每个阶段六台机器、每台 29 槽，逐槽核对数量及 NBT。

- 四正：足量兰花（标签）、绒球葱（列表）、滨菊（两支重叠）、蒲公英（单 ID）。tick `149` 进度 `99/100` 且未扣料；tick `150` 各提交一次，食料 `5→3`、燧石 `4→3`、海晶碎片 `3→2`，留双亲，产 1 金粒和 2 个无自定义 NBT 的玻璃瓶。滨菊没有重复扣料或产出。
- 两负：足量虞美人和单朵兰花。三次快照均为零进度、29 槽不变、无产出。
- [原始 JSON 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-compound-r66-01.json) SHA-256 `bc91ea162542e9827ad8d58f991d6eb4baf6d5197c939a25f1f898018fe77272`；[原始 tick TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-compound-r66-01-world-ticks.tsv) SHA-256 `06de613407bcd9349feaa9acd261ced2ea5eba0f141b333dd016931f16076058`。

此窗口只签该平面 canonical `children` 夹具的一次实机结果，不另签别名、嵌套谓词、GUI 或跨 JVM 持久化。冷回放不是第二次实机。若以后另行授权重跑，须另取 `run --receipt-name`，再用 `verify --receipt` 指向新 JSON，不覆盖旧证据；未确认退出则保留现有槽，不自行重跑。
