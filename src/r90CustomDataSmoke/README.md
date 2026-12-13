# R90 QA 侧车：同一个整合世界的 R89 自定义交易与死亡掉落

本目录只供验收。**本次已完成离线构建和静态核对，未启动游戏，未观察到真实交易或死亡。** 封包、唯一运行槽、世界目录和最后的实跑证据由主窗管理。侧车不会启动客户端、执行命令、派发事件、生成报价、改 RNG、扣库存或杀实体；只读取服务端真实事件、原生账本和世界中的物品实体，写普通 Forge 日志。

## 固定输入与离线复验

- 已封的 `ResourcefulBees-Vintage-Forge-1.12.2-r90.jar`，封包提交 `1a7b7c41597d7ad49a9937b4ace3aeecf36d8ca2`，SHA-256 `8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b`。不用工作树重打的 RB 包。
- Forge **14.23.5.2859**（编译映射 `snapshot_20171003-1.12`）；只使用官方 FFD **1.7.1 / 9983436**，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。不加入旧版、重打包版或替身 FFD。
- 本地 Java **8u202 x64**，Python 3.9+。下式从仓根调用，换一个从未使用的 `r90-custom-data-*` label；`--java-home` 和 `--gradle-home` 仅用于定位现成 JDK 和只读缓存。

```powershell
python -I -B .\src\r90CustomDataSmoke\build-offline.py --label r90-custom-data-recheck
```

脚本校验输入 SHA 和 FFD 的 `mcmod.info`；检查两个 ZIP 的精确文件集、JSON 和封包内默认一级报价（也检查未附带煤蜂表）；`javac -proc:none -source 8 -target 8` 编译后用缓存 SpecialSource 和固定 TSRG 重映射。最终 JAR 只有侧车自己的 Java 8（major 52）类与普通 manifest。`javap` 查了观察器的 SRG 读取点，以及封包、官方 FFD、mapped Forge 内的生产接线：

- 正常世界启动与 `/reload` 都走 RB 的 `BeeTraitRuntime.prepare/apply`；候选快照同时准备独立的养蜂报价与死亡表。
- 原生 `displayVillagerTradeGui` 发 `PlayerContainerEvent.Open`，其后仍会查原生报价；`populateBuyingList` 调 Forge career 的报价回调，RB `LegacyTradeOffers.select` 生成官方 `FFDModernMerchantRecipe` 并由 FFD 保存 `priceMultiplier`。读 `EntityVillager.writeEntityToNBT` 的 `Offers.Recipes` 不触发生成。真正取结果走 `SlotMerchantResult.onTake → IMerchant.useRecipe`。
- Forge 原生死亡派发 `LivingDeathEvent` 和 `LivingDropsEvent`，未取消才把捕获项交给 `World.spawnEntity`。没有显式 `DeathLootTable` 或原生默认表时，`EntityLiving.dropLoot → EntityLivingBase.dropLoot → EntityResourcefulBee.func_70628_a`（`dropFewItems`）进入 `serverBeeDeathLoot().dropPollen`；该方法先抽次数，再按 FFD 蜜蜂真实的 `HasNectar` 处理花粉。

本地成功目录：`D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r90-custom-data-final/`；用第二个独占目录复验后，三个产物的 SHA-256 完全一致。`inputs.sha256`、`java-version.txt`、`javac.log`、`remap.log`、`*.javap.txt`、`artifacts.sha256` 都在该独占目录。`OFFLINE_ONLY_OK` 只表示这些检查成功；不会输出活体验收回执。每次编译的 cwd、JVM 临时目录、home 和产物都在独占的 `work/forge-validation/tmp/<label>/`，不使用系统 TEMP、不执行 Gradle、不启动游戏或读运行槽。

| 供主窗使用的文件 | SHA-256 |
|---|---|
| `r90-custom-data-observer-srg.jar` | `cd5f0d35153791ac899a04bcde3fe6921707e4b7d77abfd28b76b49976dcfc21` |
| `r90-custom-data-baseline.zip` | `92f9825155c6eb56a09447144dfbf9e1d8fcbb91c26acee229bb616dd825260f` |
| `r90-custom-data-opt-in.zip` | `ccede5382183bc899811acd95e1c7155b2ee364d5fe938d2952506f0c91321fc` |

## 主窗手动步骤（未执行）

1. **准备并锁定同一个世界。** 主窗核对上面的哈希；mods 只放实际 SRG 侧车（不是 `observer-mcp.jar` 或 `observer-raw-srg.jar`）及固定的生产模组集。使用允许命令的私有单人整合世界，只有房主、始终在主世界、不开放 LAN、不退出或重开。FFD 的 `gameplay.modernVillagerSystem` 在启动前为 `true`。世界没有其他会命中此交易/掉落的包；RB config 没有已有的养蜂人导出覆盖或 `config/resourcefulbees/resources` 蜂死亡表，也不要执行生成命令。冷载入前在这一个世界的 `datapacks/` 放 `r90-custom-data-baseline.zip`；它只有 `pack.mcmeta`，没有用空报价或空掉落表伪造阴性。**不要预放 opt-in ZIP**。给正常启动的 JVM 加：

   ```text
   -Drb.r90.customData.run=<32位小写十六进制nonce> -Drb.r90.customData.world=<实际存档目录名>
   ```

   目录名不是显示标题，须为 1–64 个 ASCII 字母、数字、`_` 或 `-`。同一次实跑用同一个 nonce，以下所有 `<run>` 替换成该值。等待服务端日志 `[R90_CUSTOM_DATA] ... ARM`。在平坦、无其他村民/工作站、无旧掉落的受控场地，房主用生存模式，设 `/gamerule doMobLoot true`；两只养蜂人均为新村民，无预填 `Offers`/career/FFD 状态，不给房主影响价格的效果，不交易其他村民。

2. **默认阴性。** 以下为房主在游戏聊天中手动输入的建种命令；在不同的小隔间召唤，等相应 `SUBJECT`。空主手、不潜行地右键 `base_keeper` 一次；等 `OFFER` 后关闭窗口，不购买。应是等级 1 的两条默认报价：金玫瑰丛换蜂蜡、金玫瑰丛换蜜蜂罐，原生 NBT 中的 FFD 倍率均为 `0.05F`，没有曲奇。用无附魔的剑实际近战杀 `base_wet`，不要 `/kill`、发模拟伤害事件或塞花粉。必须有同一煤蜂的未取消死亡与掉落两事件，`nectar=true`，`captured=0 inWorld=0`；单纯没看见掉落不算。

   ```mcfunction
   /summon minecraft:villager ~2 ~ ~ {CustomName:"r90_<run>_base_keeper",ProfessionName:"resourcefulbees:beekeeper",Age:0,NoAI:1b}
   /summon resourcefulbees:coal_bee ~2 ~ ~ {CustomName:"r90_<run>_base_wet",Age:0,NoAI:1b,NoGravity:1b,HasNectar:1b,Health:1.0f}
   ```

3. **同一世界 opt-in。** 两条基线记录齐、窗口关闭后，由主窗将 `r90-custom-data-opt-in.zip` 完整放进同一世界的 `datapacks/`（保留 metadata-only 基线包），由房主在游戏里输入不带参数的 `/reload`。等 `RELOAD finalCanceled=false`（日志也会列 `command=reload`）、原版成功反馈及 RB 未拒绝。本侧车在 tick 末检查 `CommandEvent` 的最终状态，不把前置事件当作重载成功；下一阶段至少须有两个域的实际结果。不要复用旧村民；已经生成的账本不会因此重抽。

   ```mcfunction
   /summon minecraft:villager ~2 ~ ~ {CustomName:"r90_<run>_opt_keeper",ProfessionName:"resourcefulbees:beekeeper",Age:0,NoAI:1b}
   /summon resourcefulbees:coal_bee ~2 ~ ~ {CustomName:"r90_<run>_opt_wet",Age:0,NoAI:1b,NoGravity:1b,HasNectar:1b,Health:1.0f}
   /summon resourcefulbees:coal_bee ~2 ~ ~ {CustomName:"r90_<run>_opt_dry",Age:0,NoAI:1b,NoGravity:1b,HasNectar:0b,Health:1.0f}
   ```

   - **真实报价和成交：** 开窗前备好恰好 3 绿宝石和 1 小麦、确认库存有空格且不会捡入改变计数的东西。右键 `opt_keeper` 一次，等 `OFFER`：这里只有 `3 绿宝石 + 1 小麦 → 8 曲奇`，初始 `uses=0, maxUses=6, experience=4, demand=0`。保存的倍率只需是 `0.25F`、`[0.5F, 1.5F]` 或 `4.0F` 中的一个；权重 `2,0,3,1`，一次运行不要求命中所有分支。然后手动放入两笔成本，从实际结果槽取一次曲奇，并保持窗口打开等 `TAKE`。同一村民 UUID、同一原生 window ID 的 `uses` 必须增加到 1，倍率不变；侧车把背包、游标和两个输入格一起计数，须见 `emeraldDelta=-3 wheatDelta=-1 cookieDelta=8`，仅看见 GUI 结果槽不算成交。
   - **真实死亡：** 分开近战杀死 `opt_wet` 和 `opt_dry`，避免实体挤压、掉落合并进旧花粉或捡取；每次等 `DEATH`。opt-in `Binomial(n=Uniform(2,3), p=weighted_list([0:0, 1:Uniform(1,1)]))` 走新增概率 provider，未指定种子。湿蜂捕获与世界中的 `resourcefulbees:pollen` **堆栈数量之和**都应为 2 或 3；干蜂必须确实死亡而两项都为 0。不对湿蜂另指定某一随机花粉配方。

4. **取证。** 保存同一 nonce 下的完整原始 Forge 日志（由主窗选位置）：`ARM`、5 个不同 UUID 的 `SUBJECT`、两条 `OFFER`、3 条 `DEATH`、一次实际 `/reload` 和 `TAKE`。侧车只在同一服务端世界对象的五个角色均观察到预期时写 `COMPLETE`；有 `INVALID` 或缺记录都不能视为通过。这是单次默认/opt-in 对照，不主张所有权重分支均在 Forge 活体验过，也不主张已验证重启后持久化、需求调价幅度、显式原生死亡表覆盖或非法候选回滚。保留当次产物哈希和人工动作记录，最终由主窗验收。

语义基线：[蜜蜂死亡 float provider](../../docs/R89_BEE_DEATH_LOOT_FLOAT.md)、[养蜂人加权折扣](../../docs/R89_BEEKEEPER_WEIGHTED_DISCOUNT.md)。
