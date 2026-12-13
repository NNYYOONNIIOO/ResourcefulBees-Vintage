# Stock Forge 2859：Icy/Coal 几何资源包热重载验收

**R56 真实 Forge GPU 已通过，并经主窗冷读归档复核。** 这里的目标是固定 26.3 已支持的**自定义 `.geo.json` 资源包**，不是默认蜂展示、贴图／动画、JEI/Beepedia 的像素签收。上游缓存与旧 R55 类路径差异见 [BEE_GEOMETRY_RESOURCE_PACK_PARITY.md](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/docs/BEE_GEOMETRY_RESOURCE_PACK_PARITY.md)。冻结的 Forge 格式包只把 `slime.geo.json` 中 `torso.cubes[0].size[1]` 从 7 改到 14；Coal 取 `ore.geo.json`，Slimy 与 Icy 共用 `slime`，不是阴性。原包与 pin 见 [inputs.json](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-geometry-reload/inputs.json)。

## 直接使用已映射 sidecar（无需 Gradle）

主窗使用已经归档的 R56 正式 SRG 包；若换候选，`--port-jar` 和 `--expect-port-sha256` 一起换成主窗签录的路径和 SHA。**仅第二条 Python 命令启动游戏**，串行使用既有 `run/rb-active-instance`，不需要用户或桌面输入。只装 RB、官方原版 FFD `1.7.1 / 9983436` 及 sidecar，网络代理禁用，不写系统临时目录。重跑换一个新的 `--evidence-name`。退出未获证实时不清理槽。

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$runner = "$r/src/beeGeometryPackSmoke/run.py"
$opts = @(
    '--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', 'C:/Users/wubid/.gradle',
    '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--probe-jar', "$v/tmp/bee-geometry-pack-smoke/rb-bee-geometry-pack-probe-srg.jar",
    '--expect-probe-sha256', 'c53788765c02519c047118ad5fea46da4f867d00e658768c522737db2892a0b8',
    '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar",
    '--expect-port-sha256', '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b',
    '--pack', "$v/tmp/bee-geometry-reload/rb-icy-tall-torso-112.zip",
    '--scratch', "$v/run",
    '--evidence-name', 'bee-geometry-pack-ffd171-r56-01'
)
python -B -X utf8 $runner @opts --check-only
if ($LASTEXITCODE -ne 0) { throw 'Input preflight failed' }
# 主窗确认唯一实机槽空闲后执行：
python -B -X utf8 $runner @opts
if ($LASTEXITCODE -ne 0) { throw 'Read session.json, result.json (if present), and client.log' }
```

如需在正常离线合批中重建，保留现有外置 `-PportWorkDir`、官方 FFD pin 和原项目缓存参数，追加 `-I src/beeGeometryPackSmoke/build.init.gradle beeGeometryPackSrgProbeJar`；任务输出 `<portWorkDir>/build/bee-geometry-pack-probe/srg/rb-bee-geometry-pack-probe.jar`，替换上面探针路径和 SHA。这个可选 init 不改或参与普通生产 JAR。本地已用 8u202 `javac` 和同一套 MCP→SRG `SpecialSource 1.8.3 --live` 定向编译；共享 Gradle 未运行。

## 取证和判定

1. 真整合服线程生成两只成年、无 AI、无重力的蜂；客户端核对正常收到的 ID/UUID。先等真实世界帧，再在**同一客户端渲染回调、同一 tick、同一实体对象和注册 renderer／模型宿主**绘制六次。走 stock `RenderManager.renderEntity` 的世界实体绘制，不构造客户端替身或调用 GUI immediate 路径；固定正交相机和 partial tick，把每只蜂隔离在 192×192 FBO 读回。不是整屏世界截图。
2. 初始空包栈；经 `ResourcePackRepository#setRepositories` 和 `Minecraft#refreshResources` 开包再撤包。真实 `SimpleReloadableResourceManager` listener 注册即回调一次，**不算切换**；另外两次回调须在对应刷新内部。同一 manager 的实时 `getResource` 记录源包名称、完整 ResourceLocation、SHA-256：只有 Icy 中间步取到冻结覆盖。不是只读磁盘 ZIP 代替线上资源栈。
3. 每次绘制**之后**只读注册 renderer 持有的模型和实际烘焙 `ModelBox`；探针不调用 `selectedGeometry`、不注入缓存。Icy torso 高 **7→14→7**，回到同一内置宿主，开包新增至少 32 个轮廓像素，撤包逐字节恢复。Coal **7→7→7**，源包／列表／RGB 均不变。实际 RGB 必须含可见模型，不允许全空白。
4. stock `ModelRenderer.displayList` (`field_78811_r`) 的正 ID 须经 `glIsList` 证实有效。撤包回调返回后、Icy 世界绘制前，原覆盖列表仍有效；同一次 Icy 绘制后立刻检查这些 ID 全部无效，内置列表仍有效，检查在 Coal 的下一次绘制和下一客户端帧**之前**。这只见证上一份 Icy 覆盖在真正切回内置时释放；不签未再次绘制的渲染器、任意热重载次序或其他 GPU 资源的生命周期。

`receipts/bee-geometry-pack-ffd171-r56-01/` 保留 `session.json`（绑定输入、nonce、真实私有 Java 退出码和各证据 SHA）、`result.json`（各阶段实际资源、mesh、GL ID）、`frames.rgb`（阶段优先，阶段内 Icy 后 Coal）、`contact.png`（**上 Icy，下 Coal；列为关、开、撤**）、`client.log`、`desktop.txt`。R55 可选复用同侧车作为已知红，不是前置：同样获取到覆盖，但应读到 `7→7→7` 并报告失败；没有运行过就不签旧包红或候选绿。

离线记录在 [bee-geometry-pack-smoke 验证目录](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/bee-geometry-pack-smoke)：`compile.log`、`specialsource.log`、`srg-javap.txt`（含 `func_110549_a` listener SAM、`func_110436_a` 刷新、world render 的 SRG 调用）、`verifier.log`。`--check-only` 已对归档 R56 与冻结 ZIP 通过；合成记录仅核验 verifier 能拒绝缺回调、错源、原网格、Coal 污染、像素错误和列表泄漏，**不是真实 GPU、原生回调或 GL 删除的签收**。真实预览 GUI、现代 26.3 GPU 及所有默认蜂模型不在本任务覆盖内。

## 最短手工备选

若 sidecar 启动链阻塞，在同一现有候选实例上把冻结 ZIP 放入 `resourcepacks`，初始禁用。使用可执行命令的创造测试世界，原地面南生成以下两只蜂，保持机位和这两个实体不变。经原版 Options → Resource Packs 做关→开→撤；每次应用完成保存 F2 截图及客户端日志，核对 Icy torso 变化／恢复和 Coal 不变（不比较翅膀等动画像素）。手工结果只能签画面对照，不能签 mesh 高度、管理器回调和 GL 删除。

```mcfunction
/tp @p ~ ~ ~ 0 0
/summon resourcefulbees:icy_bee ~-1.5 ~1.3 ~5 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b}
/summon resourcefulbees:coal_bee ~1.5 ~1.3 ~5 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b}
```

## 主窗 R56 实测

同一个 Forge 2859 / Java 8u202 / 官方 FFD 1.7.1 客户端，正常注册的 renderer 绘制两只服务器生成的真实蜜蜂。关→开→撤两轮真实资源管理器回调，只在开时取到自定义 Icy 几何。Icy 躯干 `7→14→7`，开包有 `2490` 个 RGB 像素变动（`1098` 个新增轮廓像素），撤包与该场关包帧逐字节一致。Coal 三帧完全相同。Icy 的 21 个覆盖 GL 列表在刷新撤回后仍有效，随后在实际下一次 Icy 世界绘制中释放；Icy 原版 21 个及 Coal 原版 29 个列表都仍有效。没有把连续编号视为 GL 证据：这是 `glIsList` 原位检测。

[关联退出与输入 SHA 的会话 JSON](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-geometry-pack-ffd171-r56-01/session.json) SHA-256 `98d574704e6612365dccd055c6231075544b3afb2d051002b6b031c08ffe1536`；[接触图](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/bee-geometry-pack-ffd171-r56-01/contact.png)（上 Icy，下 Coal），原始 RGB SHA-256 `c5e18cfd98fbdfc4f0ccdd358649152d55a8de4bc512cffee468dad37805ca2c`。归档重读通过，私有 JVM 正常退出 `0` 后回收唯一槽。这不是 R55 发布件 GPU 红测、现代像素对照、选包 UI 或真实预览 GUI；只验此已知模型覆盖和退回。
