# 育种配方：平面 `neoforge:intersection`

数据包可以让“可用食料”同时受食料分类、养蜂场库存标签和配方白名单约束，而不复制并手动同步三个来源的交集。此切片只加育种解码。没有新默认配方、物品、注册、组件、存档字段，也未改共享数据包加载器、配方排序或机器事务。

[共用夹具](../test/resources/breeder/intersection-packs/apiary-feed/) 全部用 1.12.2 已有的物品：

```json
{
  "neoforge:ingredient_type": "neoforge:intersection",
  "children": [
    "#rbintersection:breeder_flowers",
    "#rbintersection:apiary_stock",
    ["minecraft:poppy", "minecraft:blue_orchid", "minecraft:dandelion"]
  ]
}
```

三项共同只接受兰花。虞美人不在库存、滨菊不在白名单、蒲公英不在食料标签；它们各过两项而不是全部，必须分别拒绝。兰花和虞美人在 Forge 共用 `minecraft:red_flower`，所以仍须区分旧 metadata。配方另有两朵食料的既有门槛。

## 证据与边界

- 固定 26.3 `BreederRecipe.MAP_CODEC → ParentInput.CODEC → Ingredient.CODEC`。从缓存 `NeoForge 26.3.0.46-beta`（universal JAR SHA-256 `eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b`）核对 `NeoForgeMod` 注册的真实 `IntersectionIngredient.CODEC`：`children` 至少一项，`test` 对各子项做短路 AND。Java 25 用真正 Codec 和原生加载的同一份世界标签复核全部三项、候选物品集合、数量门槛、合法单子项、合法但无共同成员的交集，以及零子项拒绝。只建立离线注册表和 loader 上下文，没启动现代世界或机器。
- 归档 R63（SHA-256 `537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed`）真实解码同一包时抛 `Cannot decode breeder recipe rbintersection:approved_feed: Unsupported breeder ingredient`，保留原 20 条规则和 active 引用。红测显式验证生产解码器来自归档反映射 JAR。
- Forge 候选在独立反映射 R63 之上只编译、覆盖 `BreederRecipeData.java`。共 21 项 JUnit，通过 3 项新交集回归、3 项差集回归、15 项既有育种配方回归。实际 `TileBreeder.update()` 在内存世界手动调用；第 99 次前不扣料，第 100 次足量兰花消耗两朵兰花、一份燧石、一份海晶碎片，保留双亲，产出一颗绿宝石和两个玻璃瓶；四个负例序列化库存不变。Forge 既有展示投影只展示两个兰花，互斥子项交集无代表且不展示。
- 一个 `children` 子项只支持现有普通物品 ID、非空 ID 数组或 item tag。仍拒绝内嵌其它交集／差集、捕获罐、组件谓词等自定义对象；空/畸形 `children` 不发布新快照。合法的不相交集合可载入但不匹配。既有差集和捕获罐在交集外不变。先前被拒的合规包现在会按现有优先级参与匹配，这是预期的唯一生效面；无包时默认行为不改。

## 冷验入口

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederIntersectionParity'
python -B "$s/check_offline.py" --raw
```

预期退出 `0`，看到 `REFERENCE_26_3 intersection=all-three ...`、`BASELINE_R63 ... Unsupported breeder ingredient`、`BASELINE_R63 active=unchanged recipes=20` 和 `CANDIDATE_FORGE OK (21 tests)`。可用 `--only reference`、`--only baseline`、`--only forge`。只读固定 26.3 原仓及缓存构建，JDK 25 / 8u202、Forge 2859 映射、官方 FFD 1.7.1 Curse 9983436；需要映射时以 `--mapping` 指同 SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3` 文件。临时输出仅在验证根 `tmp/breeder-intersection-*`，退出后回收。不用 Gradle、系统 TEMP 或实例。

[归档 JVM 红绿原始日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-intersection-r63-a-b-offline.log)，SHA-256 `a1ea4c9d046e17dce43a15e6c01f2e66c791de86b96b620e7380538a607d0f70`。主窗定向测试：`--tests com.teamresourceful.resourcefulbees.data.BreederIntersectionTest`。R64 原生 `/reload` 和机器 tick 的实机签收见下；已签 R63 差集回执独立保留，不为交集背书。

## R64 发版单槽合同

复用 R63 的 Python runner、私有桌面启动器及同一份五台机器 Java 源；离线只替换场景/夹具字面量再编译，未改旧 Java 源、夹具、R63 JAR 或回执。无需共享 Gradle，不创建第二个槽或持久实例。默认模式仍是 R63，以下用显式 `--intersection`：

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/breederDifferenceParity/run_stock.py'
python -B $r --intersection preflight
# 已签收，不需复跑。若另行授权，仅在前检成功并取得唯一运行槽后运行：
python -B $r --intersection run
# 实机退出 0 后：
python -B $r --intersection verify
```

固定输入：归档 `resourcefulbees-1.12.2-r64-c878423b.jar` SHA-256 `c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622`；`rb-breeder-intersection-r64-srg.jar` SHA-256 `68a34ac0597ea274ccb7a5735394adaf28df7679211293ff8b39edd44d897e3c`；Forge 2859、Java 8u202、官方 FFD 1.7.1 Curse `9983436`。侧包已在验证根 `inputs`；需要重建时用 `python -B $r --intersection build`（或加 `--check-only` 不发布）。两次独立冷编字节一致；`preflight` 已过。共享 `test_stock.py` 共 10 项离线合约测试通过，并确认默认 R63 重建 SHA 未变、原始 R63 回执仍 `PASS_REPLAY`。

验收：fresh 超平坦整合服的世界包真 `/reload`，育种快照 `20→21`、引入 `rbintersection:approved_feed`。5 台各 29 槽，在自然机器 tick `0/99/100` 取样。仅足量兰花组在 `+100` 扣 2 兰花、1 燧石、1 海晶碎片，保留双亲，产 **1 颗绿宝石**和 2 个无自定义 NBT 的瓶；三个只命中两项的花组和单朵兰花组保持零进度、全部槽不变。`COMPLETE` 不能单独签收；需 JVM 正常退出和原始 TSV 冷回放。

如需另一次，换新 `--receipt-name`，并用 `verify --receipt` 读同名 JSON。未确认退出时留原槽，不自动重试。

## R64 实机签收：`breeder-intersection-r64-01`

主窗在固定 R64 / Forge 2859 / 官方 FFD 1.7.1（Curse `9983436`）的 fresh 超平坦整合服完成单次运行 `PASS`，并独立冷回放 `PASS_REPLAY`。归档 JSON 与 TSV 的 run ID 同为 `973b9db06e914e44b4e866729c8fb3b5`；JVM 正常退出 `0`，回执确认子进程退出、输入哈希未变。这里只读归档，未复跑。

| 归档 | SHA-256 |
| --- | --- |
| [JSON 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-intersection-r64-01.json) | `1091acc9f6707074a8061da6e7541664de3b5c4861b5715b2aed3a1ea489c298` |
| [原始世界 tick TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-intersection-r64-01-world-ticks.tsv) | `3195afca89b557152ab80eec9be4e8d44afaba98ca42a3c7c5a8292ffc829a17` |

- **Tick 52**：世界包真 `/reload` 返回 `1`，生效配方 `20→21`，加入 `rbintersection:approved_feed`。
- **Tick 151→152（+99→+100）**：5 台原生机器各核对 29 槽的实时库存与序列化 NBT。足量兰花组在 151 未扣料，在 152 唯一提交：兰花 `5→3`、燧石 `4→3`、海晶碎片 `3→2`，煤炭和黏土球两个亲本输入保留，产出 1 颗绿宝石和 2 个无自定义 NBT 的玻璃瓶。
- **四组对照**：虞美人、滨菊、蒲公英各只满足三个子项中的两项；单朵兰花满足谓词但不够两朵。四组全程零进度，29 槽各自不变、无产物。

签收仅覆盖该平面交集包、这一次真实 `/reload` 和机器事务；不覆盖 GUI／JEI、跨 JVM 持久化、专服或嵌套谓词，不重复签收 R63 差集或其它育种场景。
