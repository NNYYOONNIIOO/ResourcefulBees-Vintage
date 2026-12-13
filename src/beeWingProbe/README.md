# 煤炭蜂翼部与身体动画：固定 26.3 对照

翼角对照基线 `f593c01197b5b6287555519686e8baba74b2c9f3`；时钟对照基线 `2257e2e3ef07008727abc504b102ef5564851426`（已修正翼角），Forge `14.23.5.2859`、FFD `9963505`。现代侧固定 Minecraft `26.3`、NeoForge `26.3.0.46-beta`、Resourceful Bees `2.0.1-alpha.1`、GeckoLib `5.5.7`。启动脚本验证这四个现代产物的 SHA-256，并核对两端的 `Coal.json`、`ore.geo.json` 和 `bee.animation.json` 字节一致。

## 测到什么

- 26.3 的 `CustomBeeEntity.registerControllers` 无条件添加 `animation.bee.fly`，零过渡、循环；只有创建控制器时 `!isNoAi()` 才加 `animation.bee.fly.bobbing`。原版 `Bee.isFlying()` 会随 `onGround()` 变化，但 RB 这条 `fly` 选择器不读它。Forge 的 `LegacyBeeModel.render` 本来就不以着地状态暂停翼部动作。
- 用相同渲染年龄驱动稳定悬空、稳定着地、着地→起飞（从悬空进入着地再离开）、初始 NoAI 四组。两端各自的四组翼部姿态逐点相同；不应添加“着地收翼”分支。翼部 X/Y 转角为零，左右 Z 转角镜像。
- 对齐**片段**相位后，发现 Forge 原本在同一关键帧把双翼向相反的垂直方向转。GeckoLib 的网格烘焙反转 X，游戏保持 Y 朝上；Forge 骨骼先用 X 原向、Y 向下，`RenderLivingBase.prepareScale` 再翻转 X/Y。这个差异不是两个坐标系中的数值看起来异号：用煤炭蜂实际网格，计算铰点局部、Y 向上的翼尖位移，仍然异号。左右翼的铰点到外端分别是 `9/16`、`10/16` 格。

| 片段时间（秒） | 固定 26.3 左/右翼尖 ΔY（格） | Forge 基线左/右 | 修正后左/右 |
| --- | ---: | ---: | ---: |
| `0.000` | `−0.32264 / −0.35849` | `+0.32264 / +0.35849` | `−0.32264 / −0.35849` |
| `0.025` | `−0.16915 / −0.18794` | `+0.16915 / +0.18794` | `−0.16915 / −0.18794` |
| `0.050` | `0 / 0` | `0 / 0` | `0 / 0` |
| `0.100` | `+0.32264 / +0.35849` | `−0.32264 / −0.35849` | `+0.32264 / +0.35849` |

前一分片的翼角修正只作用于 `animation.bee.fly` 的 `leftWing` / `rightWing` **Z 动画增量**。不动共享几何转换、静态骨骼角、身体/腿、bobbing、FFD、实体 AI 或原资源。

## fly 时钟

GeckoLib 5.5.7 的 `AnimationController` 首次求值启动普通 `fly` 时从片段 `0s` 开始。以后按渲染年龄差推进，在 `LoopType.LOOP` 处理前已把时间钳到片段末端：跨界不保留超量，一次漏掉多圈也从 `0s` 继续。NeoForge 的实体渲染状态用 `tickCount + partial`，Forge 2859 的 `RenderLivingBase` 对主模型和各层传入同一个 `ticksExisted + partial`。

| 渲染年龄（tick） | 固定 26.3 / 修正后 fly（秒） | 已修正翼角、但尚未修时钟的 Forge |
| --- | ---: | --- |
| `12.25`，首帧 | `0` | 绝对年龄 `0.6125s` |
| `62.75`，末端前 | `2.525` | 即使人为对齐首帧也只在循环前一致 |
| `63.75`，跨过末端 | `0` | 人为对齐首帧后仍取余为 `0.025s` |
| `64.25`，跨界后下一帧 | `0.025` | 人为对齐首帧后取余为 `0.050s` |

- 两端共用 `src/test/resources/bee-fly-clock-frames.csv` 的 25 帧：同一年龄重复出图、两只同物种蜂交错、恰到末端、一次跨过两圈、固定 `partial=1` 插值、渲染年龄回退、以及新实例复用旧蜂的实体 ID 和 UUID。26.3 的小幅回退用上一年龄的整数 tick 配新年龄的小数；大幅回退保持本帧相位，只改下一帧的年龄基准。若回退触及片段起点，`fly` 暂不提交增量（夹具中的 `off`），下次正向推进从零恢复。
- Forge 将时钟缓存在实体**对象身份**的弱键上，值不持有实体；主模型、复用主模型的层和独立 `boneOnly` 层共用。`RenderLivingBase` 只为主模型传 `setLivingAnimations`，独立层显式传入同一 `partial`。夹具检查每帧主模型、重用主模型、独立骨骼模型的姿态，且新实例不继承旧相位。
- `partial=1` 对照用了真实的现代 `DeltaTracker.Timer`，全局计时器仍按 `0.5` 插值；固定插值不推进，也不改最后的年龄基准。不是对现代全局 `/tick freeze` 或暂停菜单做过真机验证。身体动画的时钟与 `fly` 分开，见下节。

## 身体 bobbing

- 固定参考在真正的 GeckoLib 实例缓存中注册 `fly`、可选 `bobbing`，按实际顺序写入同一个骨骼快照。第一次注册时为 NoAI 就没有 bob；之后开／关 AI 不会改变已建的控制器。有效 bob 非叠加：替换 `body` 的转角和位移，`fly` 的身体俯仰让位，但翼仍继续运行。
- 原 bob 资源为无显式长度的两条单帧 MoLang 表达式，烘焙长度是 `Double.MAX_VALUE`。表达式读的 `life_time` 是 `(本帧年龄 − 此实例最低已渲染年龄) / 20`，不是 bob 游标、更不是绝对实体年龄。因此 `fly` 循环不复位 bob；`partial=1` 会暂停游标，但若渲染年龄变化，姿态仍变化。回拨触及 bob 游标的起点会暂不提交该状态；回到更低的年龄则同时更新 `life_time` 基准。
- Forge 保留原动画文件，用同一个按实体对象弱引用的状态持有两条独立的游标。只在 bob 有效时应用原余弦平移／偏航，并复刻 Gecko 的角度和 26.3 正弦表的量化。`fly` 的 X/Z **动画增量**换算到 Gecko 的方向，不改静态骨骼角。按移动后的 Y 向上坐标（模型像素）和统一骨骼方向比对角度，不把数值度量差当作姿态差。
- 共用 `src/test/resources/bee-bob-clock-frames.csv` 的 39 帧，覆盖首帧、重复、交错、两种 NoAI 转换、飞行时钟的精确循环端点、保持插值、回退、复用 ID/UUID 的不同实例及未注册 bob 时的俯仰。参考侧复算 78 次，Forge 分别测主模型、复用层和独立骨骼模型，共 117 次。基线 `fdad43e` 接上断言时，煤炭蜂 `12.25` tick 首帧的身体 Y 实得 `−1.3777331` 像素（参考 `+1.6000000`）；禁用 bob 的 `fly` 俯仰方向也相反。当前对照值如下：

| 帧 | 身体 Y（像素） | 身体偏航（度） | 身体俯仰（度） |
| --- | ---: | ---: | ---: |
| 初次渲染，AI 已启用 | `+1.60000` | `−20.00000` | `0` |
| 后来切 NoAI，bob 仍存在 | `+1.17078` | `−18.61043` | `0` |
| 初次为 NoAI，后来开 AI，`fly` 俯仰峰值 | `0` | `0` | `−5.00000` |
| 回拨至 bob 游标起点且未恢复 | `0` | `0` | `0` |

## 方法与未覆盖项

- 现代侧只启动真实 FML `CLIENT in DEV` 类加载器，然后使用真实 GeckoLib 资源重载、RB 蜂定义的渲染 codec、`CustomBeeModel`、控制器注册与 `extractControllerState`、`AnimationProcessor.createBoneSnapshots` 和 `RenderUtil.prepMatrixForBone`。不启动 `Minecraft.main`。无世界时，用渲染专用实体夹具提供真实的同步字段和帧时间；直接调用控制器，绕过需要已登录客户端的 renderer state 收集。读取烘焙网格最外翼尖，对该骨骼应用真实矩阵，不取屏幕截图。
- Forge 用实际继承 FFD 的煤炭蜂和 `LegacyBeeModel.render`。只隐藏模型根节点来阻止 OpenGL/display list 提交，姿态计算保留；用骨骼的真实 `ModelBox` 顶点范围、`ModelRenderer` 旋转值及 `RenderLivingBase` 的向上变换求同一铰点的 ΔY。没有物理或联机 tick，着地标记是夹具输入。
- 没有做两端 GPU/真实图层合成、资源包替换、其他蜂种和骨骼完整姿态、真实世界中切换 NoAI、物理落地、真实换世界或联机同步验证。NoAI 转换覆盖的是渲染夹具里同步标志的直接设置。新版时钟的实例更替是直接构造同 ID/UUID 的新蜂，不模拟连接事件或等待 GC。没有启动普通服务端或写 EULA。

## Windows 复验

现代侧，已有固定参考准备包和 JDK 25，从本仓运行，选择尚不存在的外部 `--scratch`：

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
python src/beeWingProbe/reference/run-reference.py --baseline "$work/agent-rb26-baseline" --jdk D:/java25 --scratch "$work/ffd17-bee-wing-animation-f593c01/ref-recheck"
```

期望 `RB26_BEE_WING_PROBE_OK frames=52`、`RB26_BEE_FLY_CLOCK_PROBE_OK frames=25 evaluations=50` 和 `RB26_BEE_BOB_CLOCK_PROBE_OK frames=39 evaluations=78`，独立 `java.log` 可在 `--scratch` 内核对。

### 当前 Forge 离屏复验

用官方 FFD **1.7.1 / 9983436**。从本仓根目录按 [FFD 输入前检](../../docs/R83_FFD171_OPERATOR_PINS.md)
取得 `@ffdGradleArgs`，用仅本分片持有的已填充 Gradle 缓存，将 `$check` 设为新的外部工作目录。
这是 JUnit 与构建入口，不启动客户端：

```powershell
.\gradlew.bat --offline --no-daemon @ffdGradleArgs '-Dnet.minecraftforge.gradle.test_certs=false' `
    --project-cache-dir "$check/project-cache" "-PportWorkDir=$check/port" `
    test --tests '*BeeWingPoseTest' --tests '*LegacyBeeModelTest' verifyFfdMapping assemble
```

### 历史 Forge 复验命令（FFD 9963505，不作为当前指引）

Forge，从本仓运行；用 Java 8 和仅本分片持有的外部 Gradle 缓存（例如从已有 warm cache 复制、不要共享写入）：

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$check = "$work/ffd17-bee-wing-animation-f593c01"
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$check/gradle-home"
$env:JAVA_TOOL_OPTIONS = '-Djava.awt.headless=true -Dnet.minecraftforge.gradle.test_certs=false -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=2500 -Dsun.net.client.defaultReadTimeout=2500'
$env:JAVA_OPTS = "-Xmx1400m $env:JAVA_TOOL_OPTIONS"
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' --project-cache-dir "$check/project-cache" -I "$work/ffd-9963505-input/use-verified-ffd.init.gradle" "-PportWorkDir=$check/port" test --tests '*BeeWingPoseTest' --tests '*LegacyBeeModelTest' verifyFfdMapping assemble
```

标准输出哨兵 `FORGE_BEE_WING_PROBE_OK frames=52`、`FORGE_BEE_FLY_CLOCK_PROBE_OK frames=25 evaluations=75`、`FORGE_BEE_BOB_CLOCK_PROBE_OK frames=39 evaluations=117` 在 `port/build/test-results/test/TEST-com.teamresourceful.resourcefulbees.client.BeeWingPoseTest.xml` 中。时间基线 `2257e2e` 接上新断言时，`12.25` 首帧左翼实得 `+26.25°`（期望 `+35°`）；即使从年龄 `0` 出图，跨过 `51.5` tick 时左翼也只有 `+17.50°`（期望 `+35°`）。

验证记录：[固定参考](D:/codex/2026-12-01/qi-wa/work/rb26-bob-clock-verified-01/verified-results.json)退出 `0`；Forge 断言在基线失败，修正后 7 项针对性测试及 401 项完整 JUnit、`verifyFfdMapping`、`build`／`reobfJar` 通过，见[本体版构建回执](D:/codex/2026-12-01/qi-wa/work/bob-clock-forge-mod-only-01/verified-build-results.json)。进程日志及 XML 只留在外部 scratch，不纳入 Git。
