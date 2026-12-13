# 蜡剑 × FFD 竹子：客户端预测耐久与真实 Forge 否决（v2）

只用 Forge `14.23.5.2859`、官方 FFD `1.7.1 / 9983436` 和归档正式包。生产修复与 R60 实机红例见[专项说明](../../docs/WAXED_SWORD_MINING_WEAR_PARITY.md)。v2 只修见证侧车，不改生产、不复跑已签蜡铲、蜡锄等板块。

## 保留 R62 首场 v1 失败，为什么不是生产回归

[首场失败回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-sword-r62-fixed-ffd171.json) 原样保留：JSON SHA-256 `11f2a310cb1cfb92af0aea0f3da1d41b5df6d5ae574314599b478f322949cc99`，嵌入 TSV SHA-256 `ac19b687a0c353ca7ea585cc799510d32e7c55842ae84770051881151d4ef95a`。实际 JVM 退出 `0`，但回执是 `passed:false`，没有到 `forge-veto`。在 `accepted`，点击当帧已损耗 `0`，之后目标为空、服务端已损耗 `2`，存活查询中有一个 FFD bamboo `EntityItem`。v1 的失败断言还同时要求生成监听捕获到该实体，不能将末端查到实体误读为判定没有掉落。

- Forge 2859 `Block.spawnAsEntity` 在三轴分别取 `0.25 + 0.5 * nextFloat()`，相对于被采方块原点均在 `[0.25, 0.75)`。`Entity#getPosition()` 实际对 `posY + 0.5` 向下取整；v1 把它作生成归属过滤，必定漏掉 `yOffset >= 0.5` 的原生生成。首场没记录生成瞬间坐标，不能从实体落地后 Y=65 反推出具体生成偏移。
- 归档 FFD 的 `BlockBamboo` 继承 `Block`，只覆写取掉落物（`FFDItems.effectiveItem(FFDItems.BAMBOO)`），未覆写数量或采收。Forge 的默认 `quantityDropped` 返回 **1**。FFD 有通用采收 loot-table 监听，但该归档没有 `farmers_future_delight:blocks/bamboo` 表；矿物/树叶的额外掉落监听不匹配该竹子，新存档也没有外部表。夹具只有一株单方块且无附魔，不存在竹竿上段连锁掉落。此场景不允许计数 2，也不以「列表里有一只实体」代替检查该栈数量。
- v2 用实体实时 `posX/Y/Z` 减方块坐标捕获生成，末端仍要求同一 UUID、活实体、同一 ID、栈数量恰为 **1**；否决仍要求零生成、零存活。旧 v1 JAR 与 `e833f31d` 保留，只读入口支持用 v1 pin 冷放已签 R60 对照，不会把 v1 首场失败转成通过。

## R62 `-02` 实机与独立冷读通过

主窗在同一个 R62 正式包上只换 v2 侧车完成两次真实生存点击。[`-02` 正式回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-sword-r62-fixed-ffd171-02.json) 的两行 TSV 已按原包与侧车 pin 冷读通过；真实整合存档通过检查，私有 JVM 确认退出 `0`。

| 实测动作 | 客户端当帧已损耗 | 服务端第 40 tick / 客户端收敛后已损耗 | 实体与方块 |
| --- | ---: | ---: | --- |
| `accepted` | 0 | 2 / 2 | 方块为空；一份 FFD 竹子，生成与末端同一 UUID `8565da18-c57b-411e-97c2-77384ae9e55f`，栈数量 1 |
| `forge-veto` | 2 | 2 / 2 | Forge 否决，竹子原状态恢复，无生成、观察盒内无活掉落 |

真实生成偏移为 `(0.3331868648529053, 0.616797536611557, 0.5044204890727997)`。Y 偏移在 `[0.5, 0.75)`，正是 v1 会漏记的合法上半部；第 40 tick 同一实体仍在观察盒内，偏移为 `(0.30742586736914745, 0.0, -0.1742967399053441)`。这次直接验证了 v1 的盲区，不反推首场未记录的生成坐标。否决行 `veto_client_matches_server_after_window:true`；首场失败回执没有覆盖或改签。

| `-02` 证据 | SHA-256 |
| --- | --- |
| 回执 JSON | `3a03d7be535f8def10b1019d81d814164164e0614a61f154014ef1d7f2529b56` |
| 内嵌原始 TSV | `c77a0aee5bc03ae764540bb9e39d1d439269ffb148f2ad862698789d335ec56b` |

## 主窗原始命令（`-02` 已归档）

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$fixture = "$repo/src/waxedSwordHarvestSmoke/fixture.py"
$probeSha = '8a5f7f14daba06d6b79d01274912a5f4310daaf19ea9b9793423e0affc5cb7ba'
$portSha = 'a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01'
$pins = @('--mode', 'fixed', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r62-a7a1f8a8.jar", '--port-sha256', $portSha,
    '--probe-jar', "$v/inputs/rb-waxed-sword-harvest-v2-srg.jar", '--probe-sha256', $probeSha)
python -B $fixture run @pins --preflight-only
if ($LASTEXITCODE -ne 0) { throw 'R62 sword v2 pins rejected' }
# 这是已归档的 -02 启动命令；如需复跑，仅主窗在唯一槽空闲时用新回执名。
# 不重启即可单独执行后面的 replay 冷读 -02。
python -B $fixture run @pins --receipt-name waxed-sword-r62-fixed-ffd171-02.json
if ($LASTEXITCODE -ne 0) { throw 'Inspect -02; preserve the first receipt and do not clear an unconfirmed slot' }
python -B $fixture replay "$v/receipts/waxed-sword-r62-fixed-ffd171-02.json" --mode fixed --port-sha256 $portSha --probe-sha256 $probeSha
if ($LASTEXITCODE -ne 0) { throw 'R62 sword v2 cold replay failed' }
```

FFD 原包 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。预检、冷读不占槽；仅真实运行复用既有 `run/rb-active-instance`。只有确认 JVM 退出、归档回执后才回收启动过的槽，异常不强占。重跑必须换新回执名。

## v2 时间窗、空间窗和耐久断言

在新生存整合世界只给一把命名、未附魔的 128 耐久蜡剑，从真实玩家射线走 `PlayerControllerMP.clickBlock`。两个目标都是泥土支持的真实 FFD 单株竹子；第二次只在服务端对指定位置和同玩家取消真实 `BreakEvent`。第二次不重发槽位、不手工造掉落，不跳过原生采收事件。

| v2 判据 | `accepted` | `forge-veto` |
| --- | --- | --- |
| 固定包客户端当帧 | 空方块预测；已损耗 0 | 空方块预测；已损耗 2 |
| 服务端观察 | `BreakEvent` 后第 **40** 世界 tick（下界=上界=40）；方块为空、已损耗 2 | 同样第 **40** tick；竹子原状态、已损耗 2 |
| 实体 | 恰好一份 `farmers_future_delight:bamboo`；相同 UUID、相同实物栈数量 1 | 无生成，观察盒内无活物品实体 |
| 客户端末端 | 同样为空、已损耗 2 | 竹子恢复、已损耗 2 |

`rb-waxed-sword-harvest-v2` 的两行 TSV 额外记录生成、末端两组 XYZ 相对值。首组各轴 `[0.25,0.75)`；末端允许受速度影响离开原方块，固定观察盒原点相对 X/Z `[-1.5,2.5)`、Y `[-1,2)`（原 `grow(1.5,1,1.5)`，不扩大盒子）；否决行两组必须为 `-`。客户端在该服务端样本可见且方块已收敛之后读值，仍受每动作 35 秒截止限制。没有靠延长世界 tick 等待、强制重同步或放宽耐久或掉落数量来通过。该项不验攻击动画、采收后拾取或独立专服。

## 离线复编和兼容冷放

```powershell
python -B $fixture build --out-dir "$v/tmp/rb-waxed-sword-harvest-v2-srg-rebuild"
python -B "$repo/src/waxedSwordHarvestSmoke/test_fixture.py" -v
python -B $fixture replay "$v/receipts/waxed-sword-r60-control-ffd171.json" --mode control --probe-sha256 10dba13e035024a8746966f07fa05400b7f11c638ce0a484ab27e3b08fcdbf50
```

JDK 8u202 + SpecialSource `--live` 成功；SRG `javap` 核对 `dropOffset` 读取 `field_70165_t`、`field_70163_u`、`field_70161_v`。原 R62 包与 v2 预检通过；提供精确哈希的 v1 侧车与 v2 未重映射 MCP 侧车均被 v2 预检拒绝。13 项离线契约通过，覆盖上半部生成、两类位置边界、严格采样 tick 和数量=1；R60 v1 正式冷读仍通过，R62 v1 失败回执仍拒绝。侧车编译、预检和冷读不调用 Gradle 或启动游戏。
