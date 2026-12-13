# 蜂蜜液体：玩家眼位与空气值（R64 已签）

## 已证实的差异

彩虹蜂蜜是随模组打包的自定义蜂蜜，固定 26.3 的 `Rainbow.json` 未改写 `canDrownIn`，`CustomHoneyFluidAttributesData` 的默认值为 `true`，`CustomHoneyFluidType` 将该值交给 NeoForge。以无顶盖的单格源为例，生存玩家的眼位在源格 `Y + 0.95` 时，26.3 不扣气，旧 Forge 会扣气；眼位在 `Y + 0.80` 时两边都扣气。身体仍可接触蜂蜜。这不是 R53 的掉落物入液/出液或水平流速问题。

| 固定实现 | 真实调用链 |
|---|---|
| 26.3，`EntityFluidInteraction#update` 60–94、`FluidState#getHeightForCamera` 55–64、`FlowingFluid#getHeight` 445–456 | 直接用 `getEyeY()`，与 `fluidBottom + getHeightForCamera(...)` 作 `<=` 比较；暴露源高 `8F/9F`，同种液体叠在上方则 `1F`。只有**源格**在上方方块的 `DOWN` 面牢固时，头部高度也取 `1F`；有顶的非源液仍用自身液面。 |
| 26.3，`LivingEntity#baseTick` 441–459、NeoForge `CommonHooks#onLivingBreathe` 1422–1438 | 先更新原生流体接触，再由服务器使用 `eyesInside` 和 `canDrownInFluidType` 判定消耗或补充空气。 |
| Forge 2859，`Entity#isInsideOfMaterial` 1283–1296、`EntityLivingBase#onEntityUpdate` 259–269 | 传入 `posY + getEyeHeight()`、当前眼格及 `testingHead=true`；真的走原版恢复到 `300` 或扣气。R63 `BlockHoneyLiquid` 用 Forge `getFilledPercentage`，暴露源多出 `1/9` 格。 |

固定供体源根为 `D:/GitHub/ResourcefulBees-26.3`。现代 Minecraft 的源码档为 `D:/codex/2026-12-01/qi-wa/work/forge-validation/colony-controller-ui/source-rebuild-26.3/build/moddev/artifacts/minecraft-patched-26.3.0.46-beta-sources.jar`（SHA-256 `cc0d8c6d0fe091ae62b9be96ac0a4b9bb826f65c4b879590c6c1859af42ef004`）；NeoForge 源码档为版本 `26.3.0.46-beta` 的本地 `-sources.jar`（SHA-256 `a4658033ce12f49c90d77a708753c2c99be71b8adf1749af94f96399b700556b`）。Forge 基线是同一映射下已缓存的 `1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12-sources.jar`，旧生产对照用归档的 R63。

## 改动范围与离线红绿

仅修改 [`BlockHoneyLiquid#isEntityInsideMaterial`](../main/java/com/teamresourceful/resourcefulbees/honey/BlockHoneyLiquid.java) 的 `Material.WATER && testingHead` 分支：复用已有的 `surfaceHeight`，保留 `canDrownIn`，用 Forge `IBlockState#isSideSolid(..., DOWN)` 转译源格顶盖条件，以 `double` 相加后做闭区间上沿比较。普通 RB 蜂蜜和 RB 自定义蜂蜜共用这一块实现；没有改任何全局钩子、流体注册、身体分支、掉落物、原版水、FFD 或 courier。保持 1.12 的单眼格取样和既有呼吸逻辑，**不是**重写 26.3 全套相机/视效、跨整数格取样或空气恢复速率（包括 `canDrownIn=false` 时 26.3 的不扣也不补语义）。

[`HoneyHeadContactTest`](../test/java/com/teamresourceful/resourcefulbees/honey/HoneyHeadContactTest.java) 用实际的 Forge `Entity#isInsideOfMaterial` 调度，非启动世界。六项包括暴露源、精确等于/刚高于表面、叠液/牢固顶盖、异种蜂蜜/不牢固顶盖、顶盖下非源流、禁止溺水与原版水/LAVA 对照。用同一测试分别编译归档前的生产源码 blob `de48997a0690dcbbd4e4c863a557a3a8a3d5dc1c` 和当前源码：旧 JVM `1`，精准红四项（`+0.95`、紧高于液面、异种叠放、顶盖下四级流的 `+0.50`），修复 JVM `0`，6/6 绿。Python 合同五项绿（拒绝错角色、非原生格、篡改气量/连续 tick、错包、无退出等）。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/honeyHeadContactSmoke'
& "$s/check-mapped.ps1" -Scratch "$v/tmp/r64-honey-head-mapped-recheck"  # 每次选一个新名称
python -B -m unittest discover -s $s -p test_fixture.py -v
```

## 主窗单槽实测：R63 对照与 R64 修复均通过

不模拟 HUD、不调用扣气函数。侧车用 stock SRG 私有 Forge 客户端创建真实生存单人存档，选择本地集成服务器的真人 `EntityPlayerMP`。在原生 `PlayerTickEvent.START` 设姿态并记录眼位、源/顶格的 ID、元数据和起始空气，在对应 `END` 只读原生空气。第三步继承第二步结束的 `299`，没有重置。因此观察的是同一玩家真正的服务器 `onUpdateEntity → EntityPlayer.onUpdate → EntityLivingBase.onEntityUpdate`，但不声称已取氧气条截图或测试网络 HUD。两场各五个连续 tick，实测空气值如下：

| 场景 | 眼位／上方 | R63 空气 | R64 空气 |
|---|---|---|---|
| `exposed` | `+0.95` / 空气 | 300 → 299 | 300 → 300 |
| `submerged` | `+0.80` / 空气 | 300 → 299 | 300 → 299 |
| `rise` | 回到 `+0.95` / 空气 | 299 → 298 | 299 → 300 |
| `stacked` | `+0.95` / 同种彩虹蜂蜜源 | 300 → 299 | 300 → 299 |
| `water` | `+0.95` / 空气，原版水源则作为独立对照 | 300 → 299 | 300 → 299 |

两场都使用 stock Forge `14.23.5.2859`、官方未映射 FFD **1.7.1 / 9983436**（SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）和同一份 Java 8 SRG 侧车（SHA-256 `76b6c5fc5988570db82a65e7826c958a04758c9a3a02e226cb2b79a4f4d511e9`）。归档修复包 `resourcefulbees-1.12.2-r64-c878423b.jar` 的 SHA-256 为 `c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622`。

| 实测回执 | 世界 tick | 回执 JSON SHA-256 | 原始 TSV SHA-256 |
|---|---|---|---|
| [R63 对照](../../../../work/forge-validation/receipts/honey-head-r63-control-ffd171.json) | 55–59 | `35c9d23385271313608e30dbbb4b9bf6d3aba247550c4463bc185a8883afa293` | `0e668d38fe9e2768af216d4c61d221472ef329c1ce82652f1e3b9f94f68ba0ac` |
| [R64 修复](../../../../work/forge-validation/receipts/honey-head-r64-fixed-ffd171.json) | 51–55 | `640026c0561e8c9b6cd00229a8921835eeec775e98baf9ef023963bb192c3f8c` | `dee449560891f3840f8c6bb7839819fd7c832d0fb961bb66f7cb884e6d905767` |

两场均验证了真实生存存档、私有 JVM 退出 `0` 和五行原始采样，且冷回放均通过。只有 `exposed` 和 `rise` 的眼部判定从湿变干，深处、同种叠液、原版水三项均仍扣一点空气。验收范围仅限此处的玩家原生呼吸；不把 HUD 截图、顶盖或禁止溺水的离线用例记成实机覆盖。

## 不占槽的冷回放

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$f = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/honeyHeadContactSmoke/fixture.py'
$pin = '76b6c5fc5988570db82a65e7826c958a04758c9a3a02e226cb2b79a4f4d511e9'
$r64sha = 'c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622'

python -B $f replay --mode control --probe-sha256 $pin --receipt "$v/receipts/honey-head-r63-control-ffd171.json"
if ($LASTEXITCODE -ne 0) { throw 'R63 cold replay failed' }
python -B $f replay --mode fixed --probe-sha256 $pin --port-sha256 $r64sha --receipt "$v/receipts/honey-head-r64-fixed-ffd171.json"
```

冷回放不启动 JVM 或游戏；它校验回执内的原始 `honey-head-contact.tsv`、输入散列、生存存档和真实子进程退出字段。Java `PASS WITNESS` 单独不是验收。

如需重新取证，由主窗串行使用同一侧车和新回执名称；追加 `--preflight-only` 只核验输入，不租槽。侧车若需重建，使用新的验证根 `tmp` 子目录，按输出更新侧车路径和 SHA-256（既有回执仍用上面的原 SHA）。

```powershell
$p = "$v/tmp/r64-honey-head-srg-sidecar/rb-honey-head-contact-v1-probe.jar"
$r64 = "$v/inputs/resourcefulbees-1.12.2-r64-c878423b.jar"
# python -B $f build --out-dir "$v/tmp/r64-honey-head-srg-rebuild"
python -B $f run --mode control --probe-jar $p --probe-sha256 $pin --receipt-name honey-head-r63-control-ffd171-recheck.json
if ($LASTEXITCODE -ne 0) { throw 'R63 honey head witness failed' }
python -B $f run --mode fixed --port-jar $r64 --port-sha256 $r64sha --probe-jar $p --probe-sha256 $pin --receipt-name honey-head-r64-fixed-ffd171-recheck.json
```
