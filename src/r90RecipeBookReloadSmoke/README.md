# R90 原生配方书：标签热重载验收切片

**离线构建通过；工作台和生存物品栏均未实机运行。** 本侧车只签配方书，不签原生取件、未动格的结果槽、ResourceView 包字节、TCP、JEI 或画面像素。取件与网络证据走现有 [R89/R90 工作台 lane](../r89CraftingTagSmoke/README.md)。本目录没有 runner，也不改生产代码。目标来自 [R89 客户端缓存边界](../../docs/R89_WORKBENCH_CLIENT_CACHES.md) 的「未来原生验收」。

## 实机合同（两个模式共用）

Forge 在启动时注册侧车自己的非动态配方 `rbr90recipebookreloadsmoke:tag_square`：`TT / TT`，产出一个 `minecraft:clock`。四格都用 R90 **生产** `resourcefulbees:item_tag` 工厂和 `c:chains` 根，不复制 Ingredient、不替换既有配方。A 是燧石 `minecraft:flint`，B 是羽毛 `minecraft:feather`；两者都不是客户端启动时的内置链条。一次 fresh 单人世界登录后，先等该本地 PLAY 连接真正安装含 A 的世界视图，确认真实两端先锁定；以 `EntityPlayerMP.unlockRecipes` 原生授权目标，等客户端实际解锁再开书。这不是拾取触发成就回归，不向客户端书写解锁位。

`workbench` 由服务端打开实际工作台（原生 `GuiCrafting` / `ContainerWorkbench`，3×3）；`inventory` 打开 `GuiInventory` / `ContainerPlayer`，生存 2×2。开始时走原版配方按钮及「仅显示可制作」按钮，之后不重新开关书、不重新初始化 GUI、不调用 `recipesUpdated`、`slotClicked` 或缓存重建。网格和光标始终空；换材料只在标出的准备阶段改服务端背包，由原生槽同步。用正常 `PlayerControllerMP` 配方摆放入口请求不可制作的目标，让真实服务器回 ghost；不造 ghost 或安装快照，不采包。

| Draw.Post 采样点 | 已发布 `c:chains` | 背包唯一材料（4 个） | 目标 craftable 位 / 过滤页列表 | native ghost |
| --- | --- | --- | --- | --- |
| `a_ready` | A | A | 真 / 有 | 无 |
| `a_ghost` | A | B | 假 / 无 | 固定产物 + 四格 A |
| `b_applied` | B | **同一 B** | 真 / 有 | 必须清空 |
| `b_a_only_ghost` | B | A | 假 / 无 | 固定产物 + 四格 B |
| `b_held_ghost` | B | B（把 B 换回背包，不重做 ghost） | 真 / 有 | **同一个** B ghost |
| `b_retained` | B（拒绝坏包） | **同一 B** | 真 / 有 | **仍是同一个** B ghost |
| `empty_applied` | **存在且为空** | **同一 B** | 假 / 无 | 必须清空；下一次画该屏幕不能崩溃 |

`00-r90-book-a.zip` 由宿主在开世界前布置。探针只在私有世界追加 `10-r90-book-b.zip` 并在服务器游戏线程运行原生 `/reload`。用本 lane 的 `15-r90-book-invalid.zip` 请求空标签并同时引用不存在的必需标签，观察至少 40 客户端 tick：不换视图，B 仍可制作，旧 ghost 不清。随后只移除**本轮创建的**坏包，追加 `20-r90-book-empty.zip` 重载到明确的空标签。沿用原版 loot 表引用是否换新的判据，不以 `executeCommand` 返回码判断 Forge 是否取消。拒绝日志应指向 `#rbr90recipebookreloadsmoke:missing_required`。

成功重载以**同一连接实际安装的新视图**为界，两个变化点都读安装后该屏幕首个实际 `DrawScreenEvent.Post`。采样检查同一已打开的原版 GUI、容器、窗口、书与注册配方引用、空网格以及不变的背包修改序号；读取 `RecipeList.isCraftable`、`RecipeBookPage` 的过滤后列表（不要求目标刚好出现在第一页）、`GhostRecipe` 的配方及实际栈。鬼影变空除零若造成 native draw 无法完成，便没有该帧和完成证据。探针不重算被测位，也不能用空结果槽代替空 ghost。样本用 B→空覆盖仍挂着动态 Ingredient 的除零路径；不声称另跑了 A 直达空。

## 已完成：仅离线编译与 SRG 核对

用缓存的 Forge **14.23.5.2859**（`snapshot_20171003-1.12`）、**Java 8u202 x64**、固定 TSRG 和 SpecialSource 1.8.3。`javap` 核对原版授权、配方书、过滤位、摆放请求与 `/reload` 的目标 SRG 调用。离线核验 R90 成品和唯一官方 FFD **1.7.1 / 9983436** 原包 SHA-256；Java 不链接 Port 或 FFD，不使用替代版本或映射版。没有启动 Gradle、Forge、游戏或私有宿主，没有检查或占用运行槽。

- SRG 侧车：`D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r90-recipe-book-reload-jdk8u202-01/final/rb-r90-recipe-book-reload-srg.jar`
- SHA-256：`3208d7ff2cc46eb2ad4beb7bd7077678f8745213a73383e8f4604e049377220b`
- 重建（`--out-dir` 必须是现有验证 `tmp` 下未用过的目录；编译 JVM 的 home/tmp 都在里面）：

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
python -I -S -B "$r/src/r90RecipeBookReloadSmoke/build-probe.py" `
  --java-home 'C:/Program Files/Java/jdk1.8.0_202' --gradle-home "$env:USERPROFILE/.gradle" `
  --out-dir "$v/tmp/r90-recipe-book-reload-rebuild-01"
```

## 主窗交接（未启动、未联调）

1. 复用 [R67 `launch`](../r67DataClient/run-release.py) 的 stock 私有桌面和 R89/R90 工作台 lane 的**现有**租约、退出、输入 pin 与归档接口。不要把本 JAR 当 R89 `run.py --probe-jar` 直接传入：该命令只认取件/网络侧车的载荷和回执。合批在唯一槽内**串行**；每个 mode 一次 fresh profile/world/nonce，不和另一侧车同时启用。先保留工作台与物品栏两份独立结论，跑一份不代表两份通过。
2. 沿用既有 stock 安装器、缓存原生库、资产及 `1024×768` / `guiScale:2`（缩放后 GUI 宽至少 379，窄布局不画 ghost），Java 8u202 x64、原生 1.12.2 Forge 2859、本地整合生存。只装 R90、原 FFD、本 SRG 侧车。`fixture.py` 提供 `PORT` / `PORT_SHA`（冻结 **`8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b`**）、`FFD` / `FFD_SHA`（仅 **`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`**）、`STAGED` 和 `verify_probe(ZipFile)`。主窗按这些 SHA、现有安装器 pin 及上面的侧车 pin 核对输入，勿拿开发版或较早批次替代。
3. 宿主接线：`f = runpy.run_path(<本目录 fixture.py 的绝对路径>)`。向既有 `launch(root, cache, pins, paths, receipt, ...)` 传 `staged=f['STAGED']`、`configure=f['configure']`、`switches=functools.partial(f['switches'], mode=mode)`。`mode` 为 `workbench` 或 `inventory`；`receipt['run']` 为本轮 32 位小写 hex nonce。`configure` 只安装 marker 和基线 ZIP；Java 在通过授权 profile 和 marker 检查后从标题界面开专用超平坦世界，不需要主窗发鼠标或键盘。预计每模式一轮加载加三条原生命令；沿用宿主超时，探针从标题启动到采样上限 200 秒，关服上限另 35 秒，不启动第二个并发实例。
4. 读取本轮 `client/r90-recipe-book-reload-trace.json`，调用 `f['check_trace'](raw, receipt['run'], mode=mode)`。需要两份绑定到各自 nonce、mode、实际私有 JVM **退出 0**、输入 SHA 前后一致、正常脱离 PLAY、原生 `level.dat` 与 Anvil 已落盘的回执；保留原始 JSON、日志、pack 哈希（`f['pack_sha256']()` 包括用于拒绝的 ZIP）和实际安装包的字节摘要。没有完成轨迹、子进程异常、哈希不符或 schema/阶段不符均不签收；由主窗保留现场。`check_trace` 只核对轨迹内容，不证明其来源；离线构建与合成校验样例均不是实机回执。
