# R60 育种机：输出阻塞、容量恢复和零修理成本

**主窗已通过离线红／绿并合入生产；未作 stock 游戏见证。** 已证实的差异不是提前扣料或保存未完成作业，而是物品模板把默认零值投射为多余的 NBT，导致本该放得下的回物被错误挡住。

## 差异与边界

- 固定 26.3 原生 `ItemStackTemplate.CODEC → create → PatchedDataComponentMap.fromPatch` 会折叠与物品原型相同的值。普通玻璃瓶和显式 `minecraft:repair_cost: 0` 的瓶子，有效值均为 `0`、没有该字段的堆栈覆盖，NeoForge `ItemResource` 判相等。R60 的 `BreederItemComponents.apply` 调 `ItemStack.setRepairCost(0)`，得到根 `RepairCost:0`；`TileBreeder.insert` 调用的 `ItemHandlerHelper.canItemStacksStack` 保留 NBT 相等要求，故与无标签普通瓶不合并。
- `repair-cost-zero-projection.patch` 只改模板投影中解码后的零值：没有根 `RepairCost` 就不创建；已有则只清这个根键，只有删后整个 compound 无键才清空标签。`repair_cost:5` 仍写正值、不和普通瓶相等。未写字段不是显式改写既有栈；补丁没有存档迁移、巡检或宽松合并，旧带 `RepairCost:0` 的存量仍不会与无标签瓶合并。
- `"!minecraft:repair_cost": {}` 是**显式移除组件**。26.3 的该堆栈取值为 `null`、记录 removal、与默认零不相等；Forge 仍以原错误拒绝，不以删 NBT 假装支持 removal。`"minecraft:unbreakable": {}` 则是**存在值为 Unit 的组件**，不是删除、零或缺省；实测这两种物品的默认修理成本为 `0`，铁镐默认没有 `unbreakable`。显式 `{}` 仍保留为 `Unbreakable:1b`，与 wear 和独立 `minecraft:custom_data` 一起保留。 对照：26.3 鞘翅原型已有 `minecraft:glider = Unit`，显式 `glider: {}` 和 `repair_cost: 0` 都会折叠；滑翔组件仍从原型生效。这是现代原生对照，补丁不新增 Forge `glider` 支持。离线控制也验证了组件次序，以及既有显示名、嵌套 `custom_data.RepairCost:17` 与根键互不影响。蜂罐的专用数据先建栈、通用投影只触及根 `RepairCost`；本夹具未加载蜂罐实体，不把这一点称作蜂罐实测。
- 这是共享的 `LegacyStackTemplate` 投影入口：育种机子代／回物之外，喂蜂回物和固化输出也调用它。若主窗以后采纳补丁，应保留这些调用方的回归测试；本台架不签其他机器玩法，不推广到其他组件默认值或不支持的移除。

## 实测矩阵（离线）

`recipe.json` 是合成的、确定性的单配方：一排活动，100 次调用一个周期，唯一子代 `chance=1.0`。初始左／右饲料／附加料 `5/6/3`，产出需求为子代 `1`、左回物 `2`、右回物 `2`。下表四输出值依次是槽 `11/12/13/28`；另 14 个输出槽均塞满圆石。计数以实际运行断言为准。

| 场景 | 固定 26.3 原生资源与事务 | Forge R60 归档 | R60 + 候选单类覆盖 |
| --- | --- | --- | --- |
| 普通玻璃瓶 `62/64`，右回物显式零成本 | 提交：`3/4/2 → 64/64/64/64` | **误阻塞**，无扣料：`5/6/3 → 63/62/62/64` | 提交：`3/4/2 → 64/64/64/64` |
| 普通瓶 `63/64`，所有其他槽无空间；再抽空槽 28 | 第一次实际只暂入一个右回物；29 槽全回滚。抽空后下一次事务提交 `3/4/2 → 64/64/64/1` | 29 槽回滚；NBT 重建后由实际菜单槽取走圆石；未提前重试，第 100 次 `update` 才以同样库存提交 | 与 R60 相同 |
| `62/64`，右回物正成本 `5` | 右回物不能假合并，29 槽不变 | 不合并、不扣料 | 不合并、不扣料 |

## 事务、保存与同步各证明到哪里

- 26.3 源码：`BreederBlockEntity.serverTick` 在周期边界**先**重置计时再调用 `processBreed → tryProcessBreed`；事务依次暂存子代，扣附加／两份饲料，暂存两份回物，全部成功才 `commit()`。输出槽变化不触发即时重试。`saveAdditional/loadAdditional` 序列化库存、`times/end_times`，不保存一个待承诺的产物队列。`BreederMenu` 用 `addDataSlots` 接两项进度数据。离线 26.3 只按这条调用顺序验证原生模板、`IOResourceHandler`、NeoForge `ItemResource`、事务及回滚，没有执行现代方块实体 tick、联网或开存档。官方原版 jar 不含 NeoForge 的 `Item.defaultResource` 缓存补丁；夹具仅绕过该缓存，仍用真实 `ItemResource` 容量/相等与事务代码。
- R60：实际 `TileBreeder.update` 原样跑；`process` 在副本上试插/扣减，成功才发布。真实 `ContainerBreeder.detectAndSendChanges` 的槽和 `updateProgressBar` 接收结果逐槽/逐计时核对。周期边界通过内存压缩 NBT 和 `TileEntity.create` 重建 `Items/Times/EndTimes`，检查失败未留下部分提交、成功也不会在重建后的首 tick 重付。用的是内存 `World` 测试替身，断言不含区块保存时机、客户端收包、实际关机或磁盘 Anvil。已签 R54 `BREEDER_AUTOMATION_RUNTIME.md` 的双进程真实冷读是另一条证据（停驻计时、变更配方后首 tick），不是本次输出阻塞复跑。
- 区块保存与挖掉/掉落不是同一序列化路径：固定 26.3 的 `loot_table/blocks/breeder.json` 只复制 `minecraft:container`，R60 `BlockBreeder.drop` 只把库存放到 `BlockEntityTag.Items`；计时和暂存都不是携带物的一部分。这是静态对照，未新增掉落实测。

## 冷复跑

用现有 `D:/java25`、`C:/Program Files/Java/jdk1.8.0_202`、固定源 `D:/GitHub/ResourcefulBees-26.3`、`D:/curseforge/minecraft/Install` 的 26.3 版本缓存和 Gradle 依赖缓存（默认 `$env:GRADLE_USER_HOME`，若未设则当前用户 `.gradle`）。Runner 钉住归档 R60 `48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c`、映射 Forge `14.23.5.2859`、NeoForge `26.3.0.46-beta` 和对应源。官方 FFD `1.7.1 / Curse 9983436` 仅核 SHA，不加载；夹具物品都是原版。映射默认从 `D:/codex/2026-12-01/qi-wa/work/forge-validation/port-build/build/createMcpToSrg/output.tsrg` **只读**，可用 `--mapping` 指向同 SHA 的缓存副本。没有联网、Gradle、游戏或槽操作。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$sidecar = "$repo/src/breederOutputCycleParity"
Set-Location -LiteralPath $repo
git apply --unidiff-zero --reverse --check --whitespace=error-all -- "$sidecar/repair-cost-zero-projection.patch"
if ($LASTEXITCODE -ne 0) { throw 'Patch check failed' }
python -B "$sidecar/check_offline.py"
if ($LASTEXITCODE -ne 0) { throw 'Breeder output parity replay failed' }
```

`--only reference` 与 `--only forge` 可分别复跑。Java 25 用 `MultiPackResourceManager(PackType.SERVER_DATA, …)` 从固定原版包加载标签与注册表；旧 `asResourceManager()` 是 `CLIENT_RESOURCES`，不能提供 `minecraft:is_fire`。未伪造标签，未覆盖旧失败记录。Forge 用 Java 8 在 `D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp` 下独立反向映射 R60 的 SRG 字节码，原包和覆盖版各一 JVM；补丁只应用到临时的单文件源副本。运行结束回收专属临时目录，生产源码与制品不变。预期两次退出 `0`、12 行标记完全相同，实际记录见 `offline-replay.txt`；它是本地离线记录，不是签名实机回执。

## 主窗独立复跑

已用固定 26.3 与 R60 各自原生模板和事务独立复跑，保留旧包误阻塞、候选提交、正费用不合并和真正容量不足回滚的原始输出。候选已合入生产，仅归一化显式零修理费；其它分量保留，显式 `!minecraft:repair_cost` 不作为零值接入。 [主窗回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-repair-cost-main-offline-02.log) SHA-256 `b84ab4a05a0dd4d4ac89553efb5ccbb1d98f5f8f6915f47d4423e5073cb83fc0`。这是定向台架，不是 R61 正式客户端或保存重开实机。
