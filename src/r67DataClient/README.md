# R67：单槽客户端数据验收

固定成品 `94e7ef9d`（JAR SHA-256 `0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af`）。使用 Java 8u202 x64、原版 SRG Minecraft 1.12.2、Forge `14.23.5.2859`、官方 FFD `1.7.1`（Curse `9983436`）及真实 JEI `4.16.1.1013`，在一个私有 Windows 桌面的同一整合世界运行。侧车不进入成品，也不启动标准专服或用旧 FFD 重跑已确认的样例。

- 启动前从侧车精确预置养蜂人夹具及三份自定义蜂配置。第一项检查实际 Forge 注册的实体对世界中真罂粟和蒲公英的 `isFlower`，覆盖整段省略、空对象、显式空列表。此项只核对花源谓词，不推断自然飞行或采蜜。
- [育种](breeder/README.md)、[离心机](centrifuge/README.md)、[交易](trades/README.md) 依次在原生服务端世界 END tick 运行，复用同一玩家，保留其他切片的数据包。不替换世界时钟或用离线构造的输出冒充生产结果。
- [JEI](jei/README.md) 在同一客户端等到包发布稳定以后，查实际 JEI 类别、配方 ID、焦点索引和输入布局；离心机不能可靠显示的真实捕蜂罐谓词必须不出现。不会把注册表观察冒充人工点击和截图。

## 复跑

优先离线复核同一回执。构建只在已有的 `port-build`、`project-cache` 和 `tmp` 内执行，不克隆新仓、不建第二个实例、不用系统临时目录。若需重跑，先确认 `run/rb-active-instance` 空闲，给新回执取未用过的名字；不能改写历史失败回执。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
Set-Location -LiteralPath $repo
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
$env:GRADLE_OPTS = "-XX:-UsePerfData -Djava.io.tmpdir=$v/tmp"
.\gradlew.bat --offline --no-daemon '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' `
  "-Drb.pinnedMaven=$v/inputs/maven" --project-cache-dir "$v/project-cache" "-PportWorkDir=$v/port-build" `
  -I "$v/use-verified-ffd.init.gradle" -I "$repo/src/r67DataClient/build.init.gradle" r67DataClientSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'SRG sidecar build failed' }
$probe = "$v/port-build/build/r67-data-client/srg/rb-r67-data-client.jar"
$sha = (Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant()
python -B -X utf8 "$repo/src/r67DataClient/run-release.py" preflight --probe-jar $probe --probe-sha256 $sha
if ($LASTEXITCODE -ne 0) { throw 'Invalid witness inputs' }
$name = 'data-client-ffd171-r67-next.json'
python -B -X utf8 "$repo/src/r67DataClient/run-release.py" run --probe-jar $probe --probe-sha256 $sha --receipt-name $name
if ($LASTEXITCODE -ne 0) { throw "Witness failed; see $v/receipts/$name" }
python -B -X utf8 "$repo/src/r67DataClient/run-release.py" verify "$v/receipts/$name" --probe-sha256 $sha
```

产物是 `*-trace.json`（客户端证词）和同名主回执（含原始文件哈希、实际私有 JVM PID/退出、源与入槽 JAR 校验、原生 Anvil 文件哈希）。确认退出且原子归档以后清理唯一槽；失败保留最小诊断，未确认退出不回收。冷读只复核归档证据，不启动 JVM，并非本案再次打开 Anvil 世界。

## 已签回执

[最终源码 SRG 实跑 `-03`](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r67-03.json)（SHA-256 `f17cd8ef48d9b32fb7f68f991ea4295087047bb92cda182ef4d7321f37d6d15c`）、[原始 JSON](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r67-03-trace.json)（`20a6bda2fc8a8abc66ece3abd2d2a591bb1c839c3a34f3777a3009827d392653`），[固定侧车](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/rb-r67-data-client-403c9bcf-srg.jar)（`403c9bcf4b5cf7182f2e9eda97a1e5c336c0a95e89ba24481e369c42c324d060`）。同一进程的原生世界 tick `62→163`、`164→180`、`181→192` 分别取证；JEI 观察到同连接五份客户端发布，在最后发布稳定后取证。进程退出 `0`，主窗按档冷验并另核数量、生产槽、流体、交易 NBT 摘要及真实 JEI 精确 ID 均通过，运行槽已回收。

| 证据 | 本轮原始观察 |
| --- | --- |
| 自定义蜂 `core/v1` | 三个自定义实体正确注册；省略与显式空列表拒绝真罂粟，显式空对象接受；三者都拒绝真蒲公英。 |
| 嵌套育种 | 真实 `/reload` 配方数 `20→21`；11 台、29 槽，兰花、绒球葱配金粒、交换双亲顺序的蒲公英这三个正例仅在相对刻 `+100` 提交，八个阴性不动。每个正例扣首饵 3、次饵 2、额外材料 1，产绿宝石 1、玻璃瓶 3；六组生产展示代表项与两个双亲方向均一致。 |
| 离心机 | 同真 `/reload` 后 7 台手摇机在 16 个真实世界刻测试。自命名木炭扣一件、得红砖 3、净水 137 mB；真正捕获的 FFD 原生蜂罐扣一件、得纸 2、熔岩 73 mB。普通煤、木棍、错误品种罐、空罐和仅展示罐均不扣料。 |
| 真实 JEI | `visible_nested` 在原生 JEI 注册表只出现 1 次，真实输入布局只有 `minecraft:coal@1 × 1` 且无 NBT；普通煤、木棍不索引到这条记录。`hidden_partial` 在类别、空罐输入、纸和熔岩输出焦点均无行，但在服务端有效。 |
| 养蜂人 | 真实生成命令写了 `[0.125, 0.625]`，五刻后未重载仍没有新报价。首次显式 `/reload` 后得到 `0.21626902`、`0.6003078`、`0.58028096`；世界包同 ID 等端点覆盖后新报价为 `0.875`。五只旧村民的原生 `Offers` 保持，既有 L1/L2 与 L3 候选表对照不变。 |

[`-01` 历史回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r67-01.json) 归档上限不足，继续保留 `FAIL`，不计入通过；[`-02`](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/data-client-ffd171-r67-02.json) 的前一侧车已完整通过，这里以前述最终侧车 `-03` 签收。没有复跑 R66 平面育种、R65 空桶费用或已确认的五蜂 JEI，也不是自然授粉、人工 JEI 截图、标准专服或 Anvil 冷开验收。
