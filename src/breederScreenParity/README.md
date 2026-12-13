# 蜂场培育器机器屏：Shift 点击无位时留在原槽

**主窗离线复验并合入，待正式包实机。** 对比固定 `D:/GitHub/ResourcefulBees-26.3` 与归档 Forge R58 `50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7`。入口是实际方块右击打开的 `BreederScreen` / `GuiBreeder` 和配套机器菜单，**不是 JEI**。不重跑已签的机器罐双语、育种产出、计时或漏斗回执。

| 对照项 | 固定 26.3 与 R58 的结论 |
| --- | --- |
| 空槽悬停（光标未拿物） | 两端机器屏无自定义空槽文字。26.3 原生 `AbstractContainerScreen.extractTooltip` 要求 `Slot.hasItem()`；Forge 的 `GuiContainer.renderHoveredToolTip` 要求 `Slot.getHasStack()`。不新增空槽标签，不假定两版本的原版高亮样式逐像素一致。 |
| 屏与槽的布局 | `198×188`、标题与玩家背包标签基线 `(30,6)` / `(30,95)`、升级槽 `(6,18)`、两行各五输入 `(30+36c,18+20r)`、两行九输出 `(30+18c,58+18r)`、三行玩家背包从 `(30,106)` 开始，快捷栏 `y=164`。R58 JAR 背景 PNG 与固定源逐字节相同（SHA `68596d64…`）。Forge 离线例也从真实菜单核对 65 槽。 |
| 升级／产出槽基本语义 | 对两端的正常原版堆叠：第 0 槽只接受育种时间升级，常规上限 8；18 个产出位可取不可插。26.3 通过 `BREED_TIME` 组件识别，Forge 对应本项目物品；不扩展现代组件行为。 |
| **玩家 Shift 点击，机器无位** | 26.3 `BreederMenu.getContainerInputEnd()` 返回 `11`，继承 `AbstractModContainerMenu.quickMoveStack`，只试 `[0,11)`，失败返回空。R58 `ContainerBreeder.transferStackInSlot` 在同一失败后又在玩家背包 `[29,56)`／快捷栏 `[56,65)` 之间转移，改变了玩家栏位。若仅能放入部分，Forge 原生 `QUICK_MOVE` 会重试，R58 还会把余量改放到另一栏。 |

补丁 `quick-move-no-fit.patch`（SHA-256 `61762c51aa2dcbdc65de70a9e90fba925a4b49d0b9da04d8aeeac3fc02afc666`）只删掉育种机菜单的失败转移，保留向输入位正常放入、部分合并、向玩家取出、窗口及同步。补丁改的是菜单点击处理（服务端亦使用），不是渲染、配方、产出、Tile、自动化或存档。只将此逻辑改动合入正式生产文件。

## 离线复核

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$sidecar = "$repo/src/breederScreenParity"
$gh = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
python -B "$sidecar/check_offline.py" --validation-root $v --gradle-home $gh `
  --jdk-bin 'C:/Program Files/Java/jdk1.8.0_202/bin' --reference 'D:/GitHub/ResourcefulBees-26.3'
if ($LASTEXITCODE -ne 0) { throw 'Breeder quick-move offline check failed' }
git -C $repo apply --check --whitespace=error-all "$sidecar/quick-move-no-fit.patch"
if ($LASTEXITCODE -ne 0) { throw 'Production context drifted; review the patch before applying' }
```

依赖：Python ≥3.11、Git、JDK 8、已缓存 Forge 2859 mapped API 及 `$v/port-build/build/classes/java/main`（仅只读作支持类），固定 26.3 源、归档 R58。脚本 pin 固定源与 R58、查 R58 SRG 字节码中的双向 fallback。在 `$v/tmp` 分别编译签收提交 `3ea0cd52…` 的菜单及仅在副本中应用补丁后的菜单，用真实 Forge `Container.slotClick(..., QUICK_MOVE, ...)` 和真实 `ContainerBreeder` 比较整份 65 槽加光标。`baseline PASS` 意味**成功复现旧错误**，不是批准其行为。已实际通过两套各 5 项及布局；临时产物回收。夹具只是内存玩家和菜单：无 MC 客户端／服、渲染、网络、实际世界写档或已签回执。

## 后续主窗实机例（未运行）

在实际培育器方块上普通右击。保持左上升级槽和输出区空，将两行十个输入槽分别放满 64 块砖（物品 `minecraft:brick`），使钻石不能合并；准备一叠 7 钻石。

| 操作（各行独立重置） | 旧 R58 | 候选／26.3 源所示预期 |
| --- | --- | --- |
| 从背包首位 Shift+左击 7 钻石，快捷栏空 | 跑到快捷栏首位 | 原位保留 7 |
| 从快捷栏首位 Shift+左击 7 钻石，背包空 | 跑到背包首位 | 原位保留 7 |
| 留空第二行最后的输入槽，重做首行操作 | 7 都进该输入槽 | 相同 |
| 第二行最后的输入槽改放 62 钻石，重做首行操作 | 机器补到 64，余 5 跑到快捷栏 | 机器补到 64，余 5 留在背包源位 |

取出行为以离线正控复核：末个输出位的 3 铁锭 Shift 点击仍进玩家末个快捷栏位（测试先置入产出正控，不冒充自然产出）。合入后按常规发行重编；无新增 Gradle 任务、无需 JEI 或新增实例。现代结论由固定源及缓存 `javap` 对应代码支持，不是新实机回执；候选也未做实机签收。

[主窗独立重放](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-quick-move-r60-main-offline.log)验证原包的两个反向转移与部分合并的 5 个余量，候选不再误移，普通放入／取出正控不变。发布实机仍独立签收。
