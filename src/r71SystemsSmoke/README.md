# Forge 1.12.2 R71：八个生产修复，同一个整合世界

固定 Java 8u202 / Forge 14.23.5.2859 / 官方 Farmer’s Future Delight 1.7.1（Curse `9983436`）。八位子代理各自写修复、红绿回归和原生侧车，主窗统一构建、运行并独立重放。始终只用一份仓库和既有 `run/rb-active-instance`。

## 已签成品与证据

- [正式 JAR](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r71-af0f6059.jar) SHA-256 `af0f60597d4bca8725e55c3c19ee32c5e717c5e8002728fd51cbf1a1e635c785`（构建 revision `69676a4e`）；[生产构建和逐文件差异](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r71-production-pin.json)。`cleanTest build reobfJar verifyFfdMapping`：857 项中 855 通过、2 跳过、0 失败；98 项共用工具及 8 项 R71 回执契约通过。与冻结 R69 相比只变更 19 个类，无贴图、模型、翻译、数据或依赖变化；成品无夹带 26.3 原版内容。
- [R71-03 最终回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r71-03.json) `a98380015dd3ed2ef54123f4c64bcae6250d333e39c7e554fa4b24943aaf4788`；[原始证词](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r71-03-trace.json) `6eb544d2b8ad5bb56f18940f5790b389c287ce7233204d81fcaddc92cc270d9f`。同一连接端、一个受控平地存档，世界刻 `61→181`、一次原生 `/reload`，正常退出 `0`，`PASS` 和 `PASS_REPLAY`，自动回收验证槽。
- [SRG 侧车](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-r71-systems-e8952391-srg.jar) `e89523916d98ed955850e746a83ff021fd311add8cf9e300e397c90032b1c746`（revision `f86d6dc4`，[侧车 pin](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/systems-ffd171-r71-probe-e8952391-pin.json)，只用于 QA）。`-01` 场地预检失败；`-02` 八个原生案例均取得证词，但回执误要求 Gson 已省略的空 `fresh` 字段。修正独立回执校验后，用未变的正式包和侧车重新实跑 `-03`；旧回执原样保留，不回填 PASS。侧车 `-02/-03` 使用既有映射缓存、Java 8 编译和 SpecialSource 1.8.3 SRG 重映射，绕开 ForgeGradle 在 `--offline` 下发生的 MCPRepo HTTPS 等待；正式包仍由 Gradle 构建。

## 实机签收点

| 板块 | 生产提交与实机对照 |
| --- | --- |
| [扔花粉突变](../../docs/R71_MUTATION.md) | `6c21807c`：两份世界配方经 `/reload`，两颗真实抛射物在 `+5` 撞击并产箱。显式种子精确保存 `9007199254740993L`、原生 Tile 工厂再次读取仍相等；无种子对照仍不写那个键。没打开箱子，也没重开 JVM 验证这两个箱子。 |
| [信使物流](../../docs/R71_COURIER.md) | `0b92fda9`：真实控制器 `+1` 派单，收件侧随后满；同一只蜂在 `+3` 仍从第一个合格源槽取足 16 个带标记的木炭，`+5` 拒收，`+10` 清空目标，`+26` 真正转交原批货。两端在可达距离内，不签长途飞行或远端区块。 |
| [手摇离心机](../../docs/R71_CENTRIFUGE.md) | `496285a9`：八次原生曲柄激活，木棍真正被消耗并产带 `Kiln Charcoal` 名称的两个木炭；纸对照零消耗、零出货。检查服务端展示行；不替代 JEI 窗口。 |
| [育种机](../../docs/R71_BREEDER.md) | `2a9d2530`：两条原生机器队列 `+100` 产罐，正常罐使用入口释放真正的 FFD 幼蜂；20 次原生实体 tick 内锁定蜂 `-24000→-24000`，未锁定对照 `-23839→-23819`。 |
| [流蜜蜂箱](../../docs/R71_FLOW_INTERACTION.md) | `7481dcba`：正常放置入口拒绝受阻顶盖；清障后放置成功。探针玩家从真实方块副手取两次，各扣 1000 mB，保留手中两个空桶、主背包仅一桶。液量不足和倒灌均拒绝。各面不暴露流体能力。不称真人点击。 |
| [蜂蜜发电机](../../docs/R71_GENERATOR.md) | `0fba9fe9`：原生 `ACTIVE` 切换的同步通知中，实充填满后首刻保留 25 mB、熄灭并正常推送；只模拟充电的对照烧 5 mB。断连再腾出电池后两台都能恢复发电。 |
| [普通蜂箱烟熏](../../docs/R71_HIVE.md) | `609327d8`：两箱都剪出 4 枚蜜脾、损耗剪刀一次。下方第五格为石块时，第六格营火保护该住蜂；第五格为空气的对照会走原生放蜂。采用服务端模拟剪取，不签自然入巢或真人点击。 |
| [固化仓](../../docs/R71_SOLIDIFICATION.md) | `0b7bad1d`：`+3` 用原生 `/blockdata` 原地读写，同一 Tile 和持久数据不变。与未动仓同在 `+4` 扣 250 mB 并出 2 个 FFD 蜂蜜块；读同样 NBT 的新仓 `+7` 才完成。 |

不把人工平台或固定夹具算作自然刷蜂；本轮也没有跑标准 TCP 专服、实拍客户端 UI 或新一轮跨 JVM 存档。R70 已单独签过其指定数据，不重跑。

## 复跑

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$port = (Get-Content -Raw -LiteralPath "$v/receipts/systems-ffd171-r71-production-pin.json" | ConvertFrom-Json).port
$probe = (Get-Content -Raw -LiteralPath "$v/receipts/systems-ffd171-r71-probe-e8952391-pin.json" | ConvertFrom-Json).probe
$lanes = 'mutation,courier,centrifuge,breeder,flow,generator,hive,solidification'
python -B -X utf8 "$repo/src/r71SystemsSmoke/run-release.py" verify "$v/receipts/systems-ffd171-r71-03.json" `
  --lanes $lanes --port-sha256 $port.sha256 --probe-sha256 $probe.sha256
```

实跑改用 `run`，不传已有回执路径，传入 `--port-jar $port.path`、`--probe-jar $probe.path` 和新的 `--receipt-name`。如需重新构建，沿用 [R69 的固定 Gradle 缓存命令](../r68DataSmoke/README.md)，把探针 init 脚本换成 `src/r71SystemsSmoke/build.init.gradle`、任务换成 `r71SystemsSrgProbeJar`；构建新制品时也须绑定新哈希及新回执。无空槽不启动。
