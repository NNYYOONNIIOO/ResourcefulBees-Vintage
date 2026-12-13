# R76：离心机产物组件与实际 NBT 数字宽度

本 lane 使用既有 R58 stock runner 的同一个 `rb-active-instance`，不复跑 R58 工作台、旧版五种蜂或 JEI。固定 Minecraft 1.12.2 / Forge **14.23.5.2859** / 官方 FFD **1.7.1（Curse 9983436）**。探针与生产包分离，不注册方块、物品或测试实体。

## 一次运行的验收内容

1. 在新鲜的受控平地整合存档里，仅安装一份 [离心机配方夹具](r76-components-recipe.json)。实际服务端 `/reload` 必须刷新原版 loot 缓存、发布 `rb_r76:centrifuge/components`，并让此前不匹配的木棍获得一个加工配方。只往已注册的离心机输入槽放一根木棍，不填产物、不调用 `TileCentrifuge.crank()` 或私有出料方法。
2. 相隔连续八个世界刻，用真实生存玩家 `PlayerInteractionManager.processRightClickBlock` 走服务端原生方块右击。Forge 2859 先激活方块，处理器对空手随后返回 `PASS`；是否摇动由真实方块旋转、输入与产物独立证实。前七次输入留存、产物为零，第八次输入耗尽，才从真实机器槽拿到下表数据。观测实际显示名、`display.Name` 类型、`getRepairCost()` 与原始 NBT 类型，不从 JEI 声明推断。
3. 在同一台已出货的机器上，通过生产 `BeeSpawnBlockPredicate` 匹配实存方块实体（`fc762bac` 的实际作用域）。JSON `Count:2.0` 匹配实际产物的 Byte；同一件产物的整数 `RepairCost:5` 用显式整型 SNBT 匹配，用 JSON 数字 `5.0`（Byte）不匹配。另在机器的原生 `ForgeData` 上预置六个类型控制，检验 JSON `1.0 / 128 / 32768 / 2147483648 / 0.25 / 0.1` 在实际匹配中分别为 Byte、Short、Int、Long、Float、Double；同值错误宽度和已加载空位置必须失败。只预置测试控制，不写产物 NBT。

| 槽 | 真实 1.12 产物 | 实际自定义名 | 实际历史成本 |
| --- | --- | --- | --- |
| 1 | 木炭 ×2 (`minecraft:coal`, meta 1) | `R76 Tempered Charcoal`（String） | `4294967301 → 5`，Int 类型 |
| 2 | 木炭 ×2（同 ID / meta / 名称，须与槽 1 分堆） | 同上 | `2.75 → 2`，Int 类型 |
| 3 | 铁锭 ×2 | 无 | 显式 `0`：`getRepairCost() == 0`，无附加 NBT |

边界：这是服务端方块交互与实际产物，不是物理鼠标、客户端点击包、打开 GUI、铁砧合成或 JEI 验收。`fc762bac` 验的是生产单块谓词求值，不发出人造生成事件、不计蜜蜂自然生成，也不声称现代机器的内部 NBT 布局与 1.12 相同。默认侧车用裸配方；可在构建、运行和复核三步都加 `--wrapped-fixture` 使用固定 `neoforge:always` 的包装版。包裹仅改变文件的外形，正文不变；生产端需包含 [R77 条件配方修复](../../../docs/R77_RECIPE_CONDITIONALS.md)。

## 本地已执行的离线验收

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$smoke = "$repo/src/centrifugeCraftingAudit/release"
python -B -X utf8 "$smoke/test_components_contract.py" -v
python -B -X utf8 "$smoke/test_release_contract.py" -v
pwsh -NoProfile -File "$smoke/verify-r76-reference.ps1"
```

R76 Python 合同 7 项、原 R58 合同 8 项通过；Java 8u202 / SpecialSource 1.8.3 离线编译和 SRG 重映射通过。真实 **26.3** 内层 Mojang 服务器 JAR（SHA-256 `a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6`，与冻结外包 `META-INF/versions.list` 一致）和 DFU `10.0.21` 上运行了独立的 `R76CodecReference`。它用 `ItemStackTemplate.CODEC` 解同一夹具的模板（只读解码后的组件补丁，不建世界或实例化新版产物），并用 `NbtPredicate.CODEC` 检查六种宽度和同值异型比较。三组成本 `5 / 2 / 0`、`2147483648` 转成负 Int 拒绝、六个实际宽度及比较均符合，输出 `PASS_REFERENCE_26_3`。这个结果和 Python 合同均不等于 Forge 实机通过。

## 主窗：单槽实机及冷复核

R76 侧车已离线导出。以下用冻结 R76 生产 B；若改用 R77，由主窗另外指定其已冻结正式 SRG JAR **及独立 SHA-256**，不要指向进行中构建。版本号与官方 FFD 包不变。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$port = "$v/tmp/r75-beekeeper-control/r76-a/resourcefulbees-r76-production-b-srg.jar"
$portSha = 'aa5c1e38d32ee5524351a8293b77587ac9056395e5e7d642e5ec721e36edc46f'
$probe = "$v/centrifuge-crafting-audit/components-r76-srg/rb-centrifuge-components-probe.jar"
$probeSha = '69820a807fe859580015868afc67a72adae13f23a97db91a458f5de0a6f89be3'
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$common = @('--lane', 'r76', '--java', "$jdk/bin/java.exe", '--gradle-home', "$env:USERPROFILE/.gradle",
  '--installer', "$v/inputs/forge-installer.jar", '--ffd-jar', $ffd,
  '--port-jar', $port, '--expected-port-sha256', $portSha, '--probe-jar', $probe, '--expected-probe-sha256', $probeSha)
python -B -X utf8 "$smoke/run-release.py" @common --preflight-only
if ($LASTEXITCODE -ne 0) { throw 'R76 preflight failed' }
# 只由主窗在单槽空闲时执行；不要覆盖旧回执。
$receipt = 'centrifuge-components-r76-01.json'
python -B -X utf8 "$smoke/run-release.py" @common --receipt-name $receipt
if ($LASTEXITCODE -ne 0) { throw 'R76 native lane failed; see receipts and the retained slot' }
python -B -X utf8 "$smoke/components_contract.py" "$v/receipts/$receipt" --port-sha256 $portSha --probe-sha256 $probeSha
```

若必须重编侧车，改用一个新的**离线编译输出子目录**（不是实例），再把上文 `$probe` 和 `$probeSha` 设为实际输出和独立锁定的指纹：

```powershell
python -B -X utf8 "$smoke/build-probe.py" --lane r76 --port-jar $port --java-home $jdk `
  --gradle-home "$env:USERPROFILE/.gradle" --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" `
  --out-dir "$v/centrifuge-crafting-audit/components-r76-srg-rebuild"
```

`--preflight-only` 成功只代表固定输入、独立 SRG 侧车及冻结夹具已核对，不启动 JVM、不占槽。实机回执及原始 `-actions.tsv` 写到现有 `receipts`；要求同 nonce、连续八次右击、三份真实产物、类型反证、存档写盘和私有 JVM 正常退出。可用 `PASS_REPLAY` 冷复核。实机失败保留当前槽诊断；以上命令默认裸配方。包装版的主窗实测见下节。

## 2026-12-09 主窗实机：R77 包装配方

[回执](evidence/centrifuge-components-r76-r77-wrapped-20261209-02.json)和[原始动作轨迹](evidence/centrifuge-components-r76-r77-wrapped-20261209-02-actions.tsv)用 `--wrapped-fixture` 冷复核通过。实际保存的包装配方 SHA-256 `27413a8f45e3d17aa067be717e38314ec14b94c68a039c6388c0190723611f93`，与侧车中的已锁定夹具相同。原生 `/reload` 于第 38 tick 发布配方，第 46 tick 的第八次实际空手摇动才出料。两堆木炭保留独立自定义名称和 Int `RepairCost` `5`、`2`，零值铁锭没有额外 NBT；六种宽度及实存方块谓词的正负例通过。正常保存并回收唯一槽。没有重跑 JEI。

第一份 `...-01` 回执已实际发布配方，但因探针错误要求原生空手返回 `SUCCESS` 停在第一次摇动。Forge 2859 字节码显示 `Block.onBlockActivated` 成功后仍在空手分支返回 `PASS`；只修了侧车断言，没改生产。原失败回执、动作及主机日志留在现有 `work/forge-validation/receipts`，正常退出后才回收并复用同一槽。
