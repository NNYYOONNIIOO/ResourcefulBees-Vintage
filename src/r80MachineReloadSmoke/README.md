# R80：R77 剩余六类配方的原生 `/reload` 回归

只用 Forge `14.23.5.2859`、Java 8u202 x64、正式生产 SRG 和官方 Farmer’s Future Delight **1.7.1 / 9983436**。侧车不注册方块、物品、流体或配方；夹具在侧车包内是独立 ZIP，不会作为模组自带世界资源加载。不装 JEI、假模组或第二份 FFD。不重做离心机。

## 一个 JVM、一个新世界、两次 `/reload`

1. **baseline**：启动前在新世界放入低层包。枚举只确认两条同类 ID 确已发布；接着两个对照都在原生槽位、真实方块或抛射物路径上实际消费。使用新的设备、测试用蜂罐/蜂及铺设的石块，不写产物。两枚突变花粉在此时制成，此后一直复用原物品的配方 ID。
2. **accepted**：同一个高层包覆盖全部十二条 ID，一次经真实 Forge `ICommandManager.executeCommand(…, "/reload")` 发布。每类 `selected` 的根类型是干扰项，`neoforge:mod_loaded` 查真实 FFD，输出必须来自 `neoforge:value`；`masked` 以 `neoforge:never` 覆盖同 ID，故意没有根类型且载荷不可解码。低层仍在磁盘，但六类均不能回退到低层产物。验证六个快照/公开集合引用均换新，且原版战利品缓存刷新。
   - **R80 条件同批验收（`srg-03`）**：发电的 `selected` 仍检查真实 FFD `mod_loaded`，再查 `registered`：显式 `minecraft:block`，值为投影到 FFD 幽匿催化体的 `minecraft:sculk_catalyst`。固化的 `selected` 增加 `tag_empty`，省略 `registry` 以使用默认 `minecraft:item`。低层 `#rb_r80:candidate_only` 含 `minecraft:stick`，高层用 `replace:true, values:[]` 清空；若读取上一快照，固化不会出 3 金锭。两项复用原出货断言。
3. **retained**：再添加最高层候选包（每类的出货都有不同值，原本被屏蔽的 ID 也有可用配方）；最后突变读取器遇到带合法突变正文的未知条件 `rb_r80:unsupported_test_condition`，实际命令回复必须指明该 ID 和坏条件。六个引用须逐个保留，原版战利品缓存未刷新；用**全新**方块、输入、住蜂或投射物再现上一阶段的选中结果和阴性结果，避免旧设备缓存假阳性。Forge 2859 在 `CommandEvent` 取消时也可返回 `1`（用本地 Forge `CommandHandler` 字节码确认），所以不能把返回值当发布证明。

每阶段同窗口的两组格子并行，各观察 105 个连续原生世界刻。住蜂由正常 `tryEnter` 接纳，只预置**存储时间**让它们已到期；之后由原生 Tile tick 放蜂并消费配方。下表是验收预期，不是已跑结果：

| 类别 | 实际消费入口 | 成功重载后的验证（拒绝后须重现） |
| --- | --- | --- |
| 固化 | Forge 流体能力灌入 + 固化仓自然 tick | 100 mB 水 → 3 金锭、余 35 mB；禁用组仍 100 mB 熔岩、无产物。 |
| 发电 | 流体能力灌入 + 发电机自然 tick | 29 mB 水 → 421 FE、余 10 mB；禁用组仍 29 mB 熔岩、0 FE。水/熔岩只通过夹具的 `#c:honey` 加入这些机器的入口，避免捆绑配方碰巧消耗。 |
| 繁殖 | 育种机实际输入槽 + 100 tick | 两个父母蜂罐不变，消耗两纸、一燧石、一海晶碎片，输出真正的红石蜂罐；禁用组两红石、一燧石、一海晶碎片保持原样、无新罐。 |
| 流蜜 | FFD 蜂／煤蜂入箱，真实放蜂、液体进箱 | FFD 蜂输出 551 mB；禁用组煤蜂照常输出**不同 ID 的原配** 250 mB，而不是低层的 451 mB。 |
| 蜂巢产物 | T1 橡木蜂巢 **和** T1 蜂房的真实放蜂、出货 | 煤蜂各出 3／5 金锭；禁用组红石蜂可使用无关的生成规则，出 1／8 红石蜜脾，不能出被盖住的黏土球。 |
| 突变 | 两枚重载前产出的真实花粉，原生投射物 tick 与方块撞击 | 选中组石头变钻石块；禁用组仍命中原石但不变更，不执行低层的铁块突变。 |

只签整合服本地通道、服务端 Tile/实体实际产物和固定事务。不是 TCP 专服、GPU/GUI、真实鼠标操作、自然寻巢、完整占巢等待时间或跨 JVM 持久化回归；也不是对六个读取器各注入一次坏条件，只在最后一个读取器注入坏条件来验六类整体的发布边界。

## 已验证的离线构建与交接

当前推荐侧车：`D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r80-recipe-consume/srg-03/rb-r80-machine-reload-srg.jar`，SHA-256 `502a25f292db10f7144bc1aa8822f792a010a6feaed221d476d6bf9499f25159`。冻结的 `srg-02` 未改动；复验现在要用 `srg-03`，否则没有 R80 两项条件覆盖。

12 项离线契约通过。`srg-03` 直接用固定 SHA 的 `srg-02` 重打包；逐条比对确认只替换了 `00-r80-baseline.zip` 和 `10-r80-conditional.zip`，所有 `.class`、Manifest 和 `20-r80-invalid.zip` 保持逐字节一致。没有新 JVM 或游戏进程，也没占用验证槽。`srg-02` 的 Java 8u202 编译、SRG 重映射和 R79 正式包预检是之前的结果；`srg-03` 与正式 R80 包的组合预检及原生验收仍待主窗执行。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$repo/src/r80MachineReloadSmoke"
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
# $port 与 $portSha 由主窗设为正式 R80 SRG 的绝对路径及独立冻结哈希；不要用 R79 跑这份夹具。
$probe = "$v/tmp/r80-recipe-consume/srg-03/rb-r80-machine-reload-srg.jar"
$probeSha = '502a25f292db10f7144bc1aa8822f792a010a6feaed221d476d6bf9499f25159'
python -B "$s/test_contract.py" -v
# 仅重新生成夹具版时（必须使用一个尚不存在的输出目录，无需 JVM）：
python -B "$s/repack-probe.py" --out-dir "$v/tmp/r80-recipe-consume/repack-01"
# 如需从源代码重编整个侧车，改用下面的构建命令，并使用它输出的 pin：
python -B "$s/build-probe.py" --java-home $jdk --gradle-home "$env:USERPROFILE/.gradle" `
  --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --port-jar $port --port-sha256 $portSha `
  --out-dir "$v/tmp/r80-recipe-consume/rebuild-01"
```

## 主窗实机：仅在唯一槽空闲时执行

```powershell
$pins = @('--port-sha256', $portSha, '--probe-sha256', $probeSha)
$inputs = @('--port-jar', $port, '--probe-jar', $probe, '--gradle-home', "$env:USERPROFILE/.gradle")
python -B "$s/run_release.py" preflight @pins @inputs
# 上一步必须退出 0；只有主窗控制游戏进程和单槽。建议每次起一个新的回执名。
$receipt = 'r80-machine-reload-01.json'
python -B "$s/run_release.py" run @pins @inputs --receipt-name $receipt
python -B "$s/run_release.py" verify @pins "$v/receipts/$receipt"
```

预检只读输入与内容 pin；不为启动器建目录。`run` 复用已签的私有桌面启动路径（无下载）和 `D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance`，并将 JVM 的 home/tmp 重定向到该槽内。成功需要 `PASS`、真实保存/断开、`level.dat` 与 Anvil region、正常私有子进程退出 `0`、三个不变的夹具 ZIP、三份精确的模组 pin，以及独立 `PASS_REPLAY`。原始 `*-trace.json` 与回执进入同一个 `receipts` 目录；成功且发布后释放槽，失败则原样保留给主窗排查。侧车失败或合约失败只能报 FAIL，不能以本页的预期值填回执。

## 2026-12-09：主窗实际消费验收

R80 [正式成品与验证索引](../../docs/FORGE_VALIDATION.md#ffd-171r80-机器配方合批与野蜂地形闭环)与 `srg-03` 在官方 FFD **1.7.1 / 9983436** 上通过。三段原生刻窗口为 `56..161`、`161..266`、`266..371`。第一条 `/reload` 发布，六个引用换新；第二条确因预设的坏突变条件拒绝，六个引用完全相同。全部六类实际输出及禁用负对照经独立 `verify` 得到 `PASS_REPLAY`，无例外；确认子进程退出、输入哈希不变和 Anvil 已落盘后回收原槽。[[签收回执]](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-machine-reload-ffd171-r80-01.json) · [[原始轨迹]](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-machine-reload-ffd171-r80-01-trace.json)
