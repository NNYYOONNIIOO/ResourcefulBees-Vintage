# R89 / R90：普通工作台标签单槽验收

**离线交接，未运行 Forge。** 目标是下一次唯一的 stock Forge `14.23.5.2859` / Java 8u202 x64 / 官方 FFD `1.7.1`（`9983436`）本地整合服槽。本目录提供 Java 验收侧车和可由主窗调用的单槽 runner，直接复用既有 stock 宿主。没有第二份安装、Gradle 任务、生产模组或预造存档。不针对 FFD 做行为测试或变更。

## 上游与生产配方

以下 ID 来自只读上游 `D:/GitHub/ResourcefulBees-26.3`（Minecraft 26.3，`2.0.1-alpha.1`）的 `src/generated/resources/data/resourcefulbees/recipe/`：

| 文件（同名 `resourcefulbees:` 配方 ID） | 上游算法与配料 | 真取件 |
| --- | --- | --- |
| `bee_box.json` | `minecraft:crafting_shaped`，`PPP / WIW / PPP`；`P = #minecraft:planks`，`I = minecraft:iron_ingot`，`W = #c:wax` | 1 蜂盒 |
| `waxed_planks.json` | `minecraft:crafting_shaped`，`WPW / PWP / WPW`；`P = #minecraft:planks`，`W = #c:wax` | 4 蜡木板 |
| `waxed_button.json` | `minecraft:crafting_shapeless`，1 `resourcefulbees:waxed_planks` | 1 蜡木按钮；下游对照，**不读** `#c:wax` |
| `waxed_hanging_sign.json` | `minecraft:crafting_shaped`，`C C / WWW / WWW`；`C = #c:chains`，`W = resourcefulbees:waxed_planks` | 6 挂蜡木告示牌；默认 R90 链条对照 |

在该上游的 `src/{generated,main}/resources/data` 下，配方正文中直接使用 `#c:wax` 的七条均为有序：除上述两条外，还有 `honey_dipper`、`solidification_chamber`、`t3_nest_upgrade`、`crafting/bee_locator` 和 `crafting/flow_hive`。没有可冒充为上游直接 `c:wax` 无序配方的用例；`waxed_button` 的 `has_wax` 是解锁条件，不是配料。基线应读生产包的内置标签，源自 `src/generated/resources/data/c/tags/item/wax.json`，只有 `resourcefulbees:wax`。

主窗先核对已冻结的生产 SRG JAR：`assets/resourcefulbees/recipes/{bee_box,waxed_planks,waxed_button}.json` 来自生产资产，前两条的 `W` 必须是 `{"type":"resourcefulbees:item_tag","tag":"c:wax"}`，不能是固定物品、OreDict 或展开好的数组。核对图案、产物及数量；按钮只收蜡木板。R90 把前两条的 `P` 也转换为可重载的 `minecraft:planks`；该用例固定使用橡木 `planks@0`，不检验木板标签替换。侧车与世界包都不注册或覆盖这些配方。

## 一个世界，三次原生 `/reload`

按文件名逐层**追加**到该验证世界的 `datapacks`。基线在开世界前放好，之后每条命令仅添加一份新 ZIP，低层包原字节保留。`data/c/tags/item/wax.json` 用现代 ID；实际工作台用旧版 `ItemStack` 测 subtype。

| 观测窗口 | 新放入的包 | 应发布的 `c:wax`（1.12.2） | 两条有序配方可取件的唯一输入 |
| --- | --- | --- | --- |
| `baseline` | `00-r89-baseline.zip`，只有 `pack.mcmeta` | `[resourcefulbees:wax@0]` | 每个 `W` 放真蜡 |
| `replace` | `10-r89-replace.zip`，`replace:true`，只含 `minecraft:red_dye` | `[minecraft:dye@1]` | 每个 `W` 放红染料；真蜡及同注册 ID 的 `minecraft:dye@0` 都失败 |
| `empty` | `20-r89-empty.zip`，`replace:true, values:[]` | **存在且为空**，不是缺失或回落 | 均不能取件，包括本来能用的 `dye@1` 和内置蜡 |
| `retained` | `30-r89-invalid.zip`；`c:wax` 候选本来会改收 `minecraft:bone_meal`（`minecraft:dye@15`），同包 `#rb_r89:zzz_invalid` 引用不存在的必需 `#rb_r89:missing_required` | 保留上一步空标签及原快照，**没有**新发布 | 均不能取件；尤其 `dye@15` 不能泄漏成候选产物 |

**默认 R90 对照（同一个工作台、同三条命令）。** 基线的 `#c:chains` 来自生产内置 `minecraft:iron_chain`，投影为真实 `farmers_future_delight:iron_chain@0`。`10` 同时将 `c:chains` 替换为 `minecraft:iron_bars@0`；`20` 只清空蜡，不改链标签；`30` 的链候选是 `minecraft:iron_ingot@0`，须和骨粉候选一起被拒绝。每段按真实配方把六块夹具蜡木板放在后两行，分别放两条铁链、两片铁栅栏、一片加一条、两枚候选铁锭，真实取 6 块产物或证明失败。按钮仍用**基线亲手取出的蜡木板**；链条对照用独立夹具材料，不依赖蜡清空后继续生产蜡木板。客户端同时验证两个 `C` 的实际代表栈。`--wax-only` 不加载这两份额外 tag 内容，也不签链条证据；它仍执行完整 R89 四段和真客户端检查，不会因链条失败自动降级。

每次在服务端游戏线程用有权发送者，经 `server.getCommandManager().executeCommand(sender, "/reload")`；不要直接调 RB 的 prepare/apply。沿用 R80 对原版 `LootTableList.CHESTS_SIMPLE_DUNGEON` 缓存的同一引用前后对照：两次成功都应刷新，无 RB 拒绝诊断；第三次须留原引用、留旧服务端快照及已同步客户端视图。拒绝回复应以 `Resourceful Bees kept the previous server resources:` 开头，并报告 `Unresolved or cyclic reference #rb_r89:missing_required in #rb_r89:zzz_invalid`，来源为 `30-r89-invalid.zip`。Forge 2859 取消 `CommandEvent` 也可能返回 `1`，不能只据返回码判断发布。四段均应保有相同的原生 `IRecipe` 对象，不是注销、替换或另行装载配方。

### 真实工作台和真实客户端

- **服务端取件。** 给已连接的生存 `EntityPlayerMP` 在可达的原版 `Blocks.CRAFTING_TABLE` 打开 `ContainerWorkbench`（见 [R73 的取件参考](../r73DataSmoke/java/local/rb112/r73/R73CraftingLane.java)）。每例用干净 3×3 格和空光标，原生 slot `1..9` 放材料，`P` 用 `minecraft:planks@0`、`I` 用 `minecraft:iron_ingot@0`。每条有序配方每段都测 `wax`、`red` (`dye@1`)、`wrong_meta` (`dye@0`)、`mixed_meta`（红色，最后一个 `W` 改 `dye@0`）、`candidate_only` (`dye@15`)。所有格输入数量为 1。核对 slot `0`，有结果才读 `craftResult.getRecipeUsed()` 并与注册表对象比较；结果空时原版可留旧 recipe 引用，不算匹配。通过 `slotClick(0, 0, ClickType.PICKUP, player)` 取件，以实际光标、`ItemCraftedEvent` 和余格为证：成功取完整产物、一个事件、九格全空；阴性无任何产物或事件，输入完全未改。每段另从基线实际取出的 4 块蜡木板中各拿 1 块，放 slot `9` 做按钮对照。不要手写结果槽、把直接调用 `matches` 当取件，或复用上段结果/缓存。
- **保持同一个打开的工作台不动格。** `baseline` 末尾留真蜡预览，`replace` 末尾留红染料预览，原本均有 4 块蜡木板；进入 `replace`、`empty` 时必须在不写九格的情况下清掉 slot `0`。`empty` 末尾留骨粉输入和空预览，拒绝后仍为空。每次原生命令返回后立即读原服务端工作台，再等原客户端 `GuiCrafting` 的同一 `ContainerWorkbench`（相同窗口 ID、相同九格、空结果），两侧都观测后才点原生结果槽确认拿不走、无事件、九格未变，然后才重新填格。侧车从不补调矩阵回调或发送 slot 更新。
- **客户端真实收包与安装。** 用同一 `isLocalChannel()` 的 PLAY 连接；在首个登录快照前装只读入站观测器，等真正 login `ResourceView`，不补发用于验证的包。参考 [RecipeBookProbe 的被动 tap](../recipeBookSmoke/java/com/teamresourceful/resourcefulbees/smoke/recipebook/RecipeBookProbe.java) 和 [本地 Forge 自定义包的只读观察方式](../smoke/fixtures/wax-hanging-signs/java/com/teamresourceful/resourcefulbees/smoke/WaxHangingSignProbe.java)。只计生产 `resourcefulbees` 通道 `PortNetwork.ResourceView`（现有 discriminator `5`）；在 `NetworkManager` 内、Forge `fml:packet_handler` 正常分派前只读入站 payload（不消费原缓冲、不拦截），对 discriminator 后的 `WorldResourceView` 字节哈希，并从该真实包确认 `crafting_item_tags` 中有 `c:wax` 键，即使值为空；链条模式也检查 `c:chains`。摘要应等于当前服务端实际已发布 `ServerSnapshot.packet`，不要把该服务端字节当作客户端收包证据。
- **确认实际用到。** 每次成功都要等 `ResourceViewHandler` → `ClientProxy.receiveWorldResources` 在客户端主线程为当前连接安装新 `WorldResourceView` 后再继续。读取 `BeeTraitRuntime` 实际安装的客户端视图中的 `craftingTags`，要求 `contains(c:wax)`，记录 `displayStacks(c:wax)`；在同一客户端线程读两条原生配方所有 `W`（默认还读告示牌的两个 `C`）的 `Ingredient.getMatchingStacks()`，同配方所有标签格必须一致。不要调用 `applyClient`、自行解码成临时对象冒充已安装视图、读取整合服静态服务端 fallback，或以服务端推给客户端的 slot `0` 代替标签证据。拒绝后在同一连接继续观察至少 **40 客户端 tick**，仍应是原来的空视图和空标签，世界资源快照的入站计数不增长。没有登录或重连补快照。失败需保留现场，不能因为超时而省略证据。


## 构建、预检、运行与回放

### 1. 离线构建与预检（不会访问运行槽）

在仓根用原 Java 8u202 x64。`build-probe.py` 只读固定 Forge 2859 mapped JAR、既有 TSRG 和锁定缓存库，直接用 `javac` 和 SpecialSource；不运行 Gradle、安装器或游戏，也不编译/链接 Port 或 FFD。所有中间文件、Java home 与临时目录都在 `work/forge-validation/tmp/r89-crafting-runner/<label>/`，不使用系统 TEMP。已有本轮校验好的 `stock-01`，可直接用下面的预检命令；若要重建则选未用过的 `--label`：

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
python -I -S -B src/r89CraftingTagSmoke/build-probe.py `
  --java-home 'C:/Program Files/Java/jdk1.8.0_202' --gradle-home "$env:USERPROFILE/.gradle" `
  --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --label rebuild-01
```

只用 `OFFLINE_SRG_BUILT` 报出的 `rb-r89-crafting-tag-srg.jar` 及其 SHA，不用 `probe-mcp.jar` 或 `probe-srg-raw.jar`。侧车 JAR 含私有 Java 8 类、manifest、四个 `packs/` ZIP、两个 `chain-packs/` 替代 ZIP（仅 `10`、`30`）。不提交二进制。已用实际 Forge 2859 字节码核对 `CommandHandler` 的权限门与可取消 `CommandEvent`、`CommandReload` 的原版资源路径、`Container` 的结果更新及 `SlotCrafting` 的取件事件，以及客户端 `NetworkDispatcher` 和 `fml:packet_handler` 的位置。

下面是主窗冻结的 R90 JAR 示例（如换封包，由主窗同时更新路径和固定 SHA）。`$probe` 与 `$probeSha` 指向本轮离线产物（两次重映射字节一致）；如重建请替换为新构建记录，不接受旧 v2 侧车。`preflight` 校验官方 Forge 安装器和 FFD 精确哈希、只读 stock 客户端及本地库/原生库/资产索引，核对 Port 的 SRG 钩子与样本配方、侧车内容与嵌入 ZIP；它不启动 JVM、不访问当前槽，也不解包或复制安装。

```powershell
$runner = 'src/r89CraftingTagSmoke/run.py'
$port = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r90.jar'
$portSha = '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
$probe = "$v/tmp/r89-crafting-runner/stock-01/rb-r89-crafting-tag-srg.jar"
$probeSha = 'd0f2ed12029a65b1d6df697f48188a5ffd074a1a1f8de206514f12ef4f1c90ad'
$pinArgs = @('--port-sha256', $portSha, '--probe-sha256', $probeSha)
$jarArgs = @('--port-jar', $port, '--probe-jar', $probe, '--gradle-home', "$env:USERPROFILE/.gradle")
python -I -S -B $runner preflight @pinArgs @jarArgs
```

成功标记 `PINNED_INPUTS_OK_NOT_LAUNCHED` **不是实机回执**。官方 FFD 输入固定为 `inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar`，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`；不传 FFD 路径、不测试降级版本。需要只验原 R89 链路时，在下列所有命令（含回放）加 `--wax-only`，可以仍用冻结 R90，或换用带工作台刷新钩子的冻结 R89 加其对应 SHA。

### 2. 主窗独占槽后才执行 `run`（本轮未执行）

- 主窗按[单槽前检](../../docs/R87_SINGLE_SLOT_PREFLIGHT.md)处理旧实例和证据。这里只调用既有 `runtime_slot.reserve_runtime`；已有 `rb-active-instance` 即拒绝，从不接管/删除旧槽、不创建备用槽。成功或失败都留槽给主窗封存和释放。不要从子窗、自动化或预检后未经确认连续运行两个模式。
- `run.py` 延用 [R81 `run.py`](../r81DataSmoke/run.py) 的 `configure` / `switches`、[R80 `run_release.py`](../r80MachineReloadSmoke/run_release.py) 的退出＋输入／回执见证，直接调用 [R67 `launch`](../r67DataClient/run-release.py) 和私有桌面，不改这些 runner。宿主从现有 cache 取 stock 安装，布置 `resourcefulbees-port.jar`、`farmers-future-delight-9983436.jar` 与侧车。隔离 JVM home、临时文件、窗口及日志。不能用 [R88 `lane.py`](../r88RecipeBiomeSmoke/lane.py) 只换 ZIP 签发：原 R80 Java 固定三段／两次命令。
- `configure` 写本轮 nonce 的 `.rb-r89-crafting-tag` 与基线 ZIP；`switches` 注入启用参数、同一 nonce、规范 `.../run/rb-active-instance/client` 与链条开关。侧车进入一个新 `rb112-r89-crafting-tag`（flat，seed `89011202`），不搬旧世界、无 LAN/TCP 第二实例。进入标题画面后的内部测量上限为 200 秒，退出等待上限 35 秒，启动/退出外层仍由原私有桌面 transport 限时。

```powershell
$name = 'r89-crafting-tag-r90-first.json'  # 使用新的回执名
python -I -S -B $runner run @pinArgs @jarArgs --receipt-name $name
python -I -S -B $runner verify @pinArgs --receipt-name $name
```

### 3. 实机判定与证据（回放本身不启动、不访问槽）

- `run` 只在本轮独立 JVM 的真实退出码为 `0`、私有桌面捕获唯一 PID 与退出行、侧车 trace 为 `COMPLETE`、实际原版保存和断开、出现非空 `level.dat` 与至少一个写过的 overworld Anvil 区块文件，且三个 JAR 与四份世界包校验通过时，签 `PASS`。拒绝重载用旧快照和原版战利品缓存引用判定，不依赖 Forge 的命令计数。对客户端不补发包、不模拟安装、不操作 UI 来补证。
- 将新回执、原始紧凑 `-trace.json`、`-desktop.txt`、`-client.log` 归档至既有 `work/forge-validation/receipts`，不覆盖同名证据；摘要绑定本轮 nonce、固定 JAR、四包及保存文件。异常／超时保留槽内所有现场；已确认退出时尽量归档已有原始日志／trace。没有确证真实退出不得清槽。`verify` 复核回执、三份原始归档、真实退出见证和 v3 验收合同；它不重读已封存世界，也不证明 TCP 专服、JEI 重索引或玩家视觉验收。
- `fixture.py::check_trace(raw, nonce, chains=...)` 验证 v3（UTF-8 紧凑 JSON，以 LF 结尾、64 KiB 上限）。锁定 `run`、模式 `chains`、`world`、`seed`、真实玩家 UUID、`status` 和 `close = [原版保存次数, 已退出且关闭 PLAY 连接]`。四段均须是同一原生配方对象集合；服务端与客户端视图 token 和真实入站计数逐段为 `1,2,3,3`；入站 SHA 对应已发布 payload，拒绝后同连接至少观察 40 客户 tick。
- `bench` 记录九格 `before`、实际原版配方 ID、`result`、取件光标 `taken`、余格 `after`、`craft_events`；`open` 记录重载前后两端同一窗口、原九格、结果和随后取件拒绝。`server_wax` / `client.wax` 及链条模式的 `server_chains` / `client.chains` 必须逐段符合上述正负矩阵；`client.wire_has_wax` / `wire_has_chains` 来自真实入站 JSON 键，`matching_stacks` 来自客户端线程的配料公开 API。裸栈 `[注册 ID, metadata, count]`，空槽 `null`，存在的空标签为 `[]`，不能把空和缺省混为一谈。

离线测试仅使用内存数据，不能当作任何实机或保存证据：

```powershell
python -I -S -B -m unittest discover -s src/r89CraftingTagSmoke -v
python -I -S -B -c "import runpy; f=runpy.run_path('src/r89CraftingTagSmoke/fixture.py'); f['verify_upstream']('D:/GitHub/ResourcefulBees-26.3'); print(f['pack_sha256'](chains=True))"
```
