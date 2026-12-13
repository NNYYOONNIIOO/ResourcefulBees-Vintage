# R67 育种机：混合嵌套实机探针切片

供主协调器 `local.rb112.r67client.R67DataClientProbe` 合批，不是独立启动器。将本目录的 `java/` 编入侧车并转为 SRG；`resources/` 原样并入侧车 JAR 根。成品仍用 R67 `0a6d83be`、Forge `14.23.5.2859`、官方 FFD `1.7.1`（Curse `9983436`），不以生产源码覆盖成品，不复验 R66 平面案。

## 如何接入

- `BreederLane.start(WorldServer world, EntityPlayerMP player, Path gameDir) throws Exception`：在已连接玩家的逻辑主世界 **END** tick 调用一次；以调用时玩家的方块坐标为 Q0。预查落点后，仅在 `<gameDir>/saves/<该世界>/datapacks/rbr67breeder-nested/` 建目录包，从侧车的 `/rbr67breeder/pack/` 复制三个文件。不会覆盖同名旧包或沿重定向的 `datapacks` 写入。以服务端为发送者执行正常 `/reload`，要求恰好一个未取消的 Forge 命令事件、育种快照换代、私有配方 `rbr67breeder:nested_breeding` 从不存在变为恰好一条。不能仅凭命令返回 `1` 认定重载成功。
- 优先在 Q0 所在区块找同一层的 11 个落点，备选为相邻八个区块。每个候选区块格内 `x=4,6,8,10`、`z=9,11,13`，按行取前 11 处；高度依次试 `Q0.y+6,+10,…,+30`。基座及上一格须在已载区块中、合法且为原版空气，不强制加载区块、不移动玩家。用世界放置真实育种机，调用生产放置回调生成屋顶，再向真实 `TileBreeder` 第一排注入夹具。数据包路径、Q0、每个基座与屋顶的绝对坐标都写入结果。
- `BreederLane.tick(WorldServer world, EntityPlayerMP player) throws Exception`：之后每个世界 **END** tick 调用；等待返回 `null`，第 `+101` 刻完成并返回证据。同刻重复调用不推进，漏刻／换世界／换快照／断言不符直接抛异常。期间不要并跑其他切片或重载；完成后由主协调器接下一片。探针不手调 `TileBreeder.update()`，不推进时钟、不写出货槽、不启动游戏或关闭客户端。临时世界里的包与方块保留给主流程保存和查证，正例的余料已不足以继续育种。

## 用例和断言

双亲都用原版普通物品，避免把显示用捕蜂罐当真实捕获栈。首亲 `intersection(compound(煤炭, 铁锭), [煤炭, 纸])`；食料是 `difference(compound(#私有花标签, [兰花, 绒球葱, 蒲公英]), intersection(#同一标签, [虞美人, 滨菊, 蒲公英]))`。兰花可从两条分支进入但显示只能有一份；蒲公英在排除数组却不在标签，因此保留。次亲为黏土球、食料为燧石。`optional` 为 `compound(difference([海晶碎片, 石英], 石英), 金粒)`。

| 用例 | 实机预期 |
| --- | --- |
| `orchid`、`allium_gold`、`dandelion_reversed` | 兰花、绒球葱（改用金粒）、蒲公英（双亲连同食料反置）可运行并出货。 |
| `poppy_subtracted`、`daisy_subtracted`、`paper_outside_base`、`orchid_short` | 排除交集的两种花、并集外的纸、只有两朵的兰花均拒绝。兰花／绒球葱／虞美人／滨菊共享旧端 `minecraft:red_flower`，靠元数据区分。 |
| `iron_ingot_parent`、`paper_parent`、`quartz_subtracted`、`stick_optional` | 首亲只满足交集一侧，或额外材料被排除／不在并集，均拒绝。 |

从 `BreederRecipes.active().displays()` 读取私有配方唯一代表行，核对实际物品、元数据、份数、去重和产物；该行的 3 种首亲食料 × 2 种额外料共 6 种实际代表项组合，交给同一生产 `Recipe.matches` 验证正反顺序。对 11 例再逐例比对带数量的显示代表项与实际谓词。这里只核对生产显示表，**不**声称测过 JEI 注册、客户端同步或 UI。

从 `+0` 到 `+101` 逐刻对照同一实机方块、Tile、两排计时和全部 29 槽。正例 `+99` 刻库存仍未动；`+100` 刻首亲食料 `5→2`、次亲食料 `3→1`、额外材料 `3→2`，双亲原样，槽 `11/12` 分别出 1 绿宝石／返 3 玻璃瓶。反置只交换两组亲本与食料的槽位，不交换配方耗量。`+101` 刻计时归零，余料不再匹配，无第二次出货。八个负例全程两排计时为零，逐槽不变。

## 输出契约

主协调器把返回对象放在 `world.breeder.observed`；仅所有断言通过才有 `schema: "rb-r67-breeder-nested/v1"`、`status: "PASS"`。本切片不另写回执。

- `recipe`、`save_dir`、`pack_dir`、`q0`；`reload` 记录真实回值、事件数、取消状态、是否换代、前后配方总数与夹具出现次数。
- `display` 是观察到的生产行：双亲的 `parent`／`feed`，`optional` 的 `amount` 与 `stacks`，双亲各自的 `returns`、`child`、权重／概率和 `combinations_matching_in_both_orders: 6`。
- `start_world_tick`、`end_world_tick`、`checked_world_ticks: 101`（不含起点）、`cycle_ticks: 100`、`slots_per_tile: 29`。`cases[]` 含 `id`、`expected_match`／`recipe_matches`／`display_matches`／`recipe_matches_after`、`reversed`、`breeder_pos`、`roof_pos`、实测 `changed_slots` 及 `observations`。采样偏移固定 `0,1,99,100,101`，每个样本含 `world_tick`、两排 `elapsed`／`end` 以及 `slots`（0 起算的槽号键；省略的槽已断言为空）。物品记 `id`、`meta`、`count`，存在标签时另记 `snbt`。

## 验证边界

本切片交付时未启动游戏、未使用主窗运行槽、未跑共享 Gradle。Java 8u202 对反映射的固定 R67 成品和 Forge 2859／FFD 9983436 编译通过；侧车回转 SRG 后核对了放置、命令、区块、Tile、时钟调用及三份夹具字节。离线单 JVM 只初始化注册表，把侧车夹具复制到验证根 `tmp` 的独有子目录，用生产扫描器、原版花叶子绑定、生产解码和代表表检查 3 正、8 负、6 组双向组合，并确认同名包不被覆盖。不走完整 FFD 生命周期或 R67 的全局 FFD 标签绑定；实际 `/reload` 事件、世界放置和真实扣料/输出仍由主窗合批运行取证，离线结果不代替它们。
