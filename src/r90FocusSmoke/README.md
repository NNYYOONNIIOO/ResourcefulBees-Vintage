# R90：同一整合世界的图鉴／信使焦点探针

**交付的是离线编译的独立 SRG 侧车，不是原生通过回执。** 不运行浏览器、Gradle、安装器、游戏或单槽前检。只接受冻结的 Minecraft **1.12.2 / Forge 14.23.5.2859 / Java 8u202 x64 / 官方 FFD 1.7.1（9983436）**。不测试 1.7.0，不加载 JEI，也不运行离心机、曲柄或工作台配方场景。

## 一个客户端、一个生存世界、两个正式 GUI

| 路径 | 合成输入及断言 |
| --- | --- |
| [R89 Beepedia](../../docs/R89_BEEPEDIA_PREVIEW.md) | 归档 R72 图鉴夹具用真实生存书在服务端发现 **Wither Bee**；等原版物品同步和生产发现消息到达同一玩家后，由物品右击打开正式图鉴。点击已发现结果 `100`，滚轮把它裁出（侧栏 `80`，结果按钮已不在当前列表），`→` 到预览 `2`；Enter／小键盘 Enter／Space 不改变焦点、物种、页签、搜索、排序或偏移。`↓/↑` 经概览 `30` 往返。Tab／Shift+Tab 从预览到概览、再退回结果，揭示结果时只复位侧栏。Escape 返回原世界。 |
| [R89 Colony Couriers](../../docs/R89_COLONY_COURIER_ARROWS.md) | 在**原连接、原玩家、原整合世界**放正式控制器并注册一只真实、已收纳的 courier；空手原生激活，等服务端窗口和生产 roster 同步。Tab 建焦点，Enter 选 Couriers。`↑/↓` 验证页签边界、选择器 `13`、模式 `11`、手动首选路线 `14` 及底部不环回。通过模式按钮及真实同步切自动，再验底部停在 `11`，之后切回手动。最后临时将 Inventory 从 `E` 绑到 `↓`，由 `13` 移到 `11` 的同一键必须也关闭此窗口；读原生 `CPacketCloseWindow` 的窗口号、服务端恢复库存容器、客户端关闭，并还原 `E`。 |

键盘和鼠标记录临时放入 LWJGL 2 事件队列，Shift 只在该批键盘事件期间模拟 held 状态；走 `GuiScreen.handleInput()` 的 Forge Pre/分派/Post 路径。**不直接调用** `keyTyped`、`mouseClicked`、`scrollAt` 或生产数据安装函数；私有 UI 字段只读。屏幕交接守卫检查相同的 `WorldClient`、整合服对象、PLAY `NetworkManager`、玩家 UUID 和维度。显式 Enter 才切页／切模式；其他箭头不操作服务端调度或容器。覆核窗口为 GUI scale 2 的 `1024×768`（逻辑 `512×384`）或归档短窗 `854×480`（逻辑 `427×240`），**一次只用一档**。

复用来源：编译时从 Git `112336d1615caeea8481c1cbd20723fd9cf51e76` 读取 [R72BeepediaLane](../r72ParitySmoke/java/local/rb112/r72/R72BeepediaLane.java) 原字节，只调用发现用构造器；队列格式沿用 [BeepediaSidebarChecks](../smoke/java/com/teamresourceful/resourcefulbees/smoke/BeepediaSidebarChecks.java) 的归档鼠标入口。控制器采用 [R76 侧车](../colonyControllerVerticalFocusSmoke/java/local/rb112/colonyverticalfocus/ColonyVerticalFocusProbe.java) 的放置、激活与出站窗口见证、[ColonyMenuChecks](../smoke/java/com/teamresourceful/resourcefulbees/smoke/ColonyMenuChecks.java) 的原生 courier 注册方式，以及 [工作台侧车](../r89CraftingTagSmoke/README.md) 的本地 SRG 构建与同一 stock 宿主。旧探针不会作为另一个 mod 启动。

## 离线构建（不涉及单槽）

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
python -I -S -B "$repo/src/r90FocusSmoke/build.py" --validation-root $v
```

Python 3.11+；默认使用现有 `C:/Program Files/Java/jdk1.8.0_202`、本机 `.gradle` 缓存，可用 `--java-home`、`--gradle-home` 指向相同固定输入。仅从磁盘读取冻结 R90、TSRG、2859 mapped 依赖和官方 FFD（FFD 映射件只用于编译；不作运行模组）。将 `TEMP`、`TMP`、`TMPDIR` 与 Java `java.io.tmpdir` 指到本次独占的 `$v/tmp/r90-focus-build-*`。输出 `rb-r90-focus-srg.jar`、`build.json`（输入与侧车 SHA-256）、`javac.log`、`remap.log` 和 `javap` 证据。JAR 只含私有侧车类及一个归档 R72 辅助类，没有游戏类、生产类或资源。`BUILT_SRG_NOT_LAUNCHED` 不表示游戏已启动。

| 运行输入 | SHA-256 |
| --- | --- |
| `ResourcefulBees-Vintage-Forge-1.12.2-r90.jar` | `8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b` |
| `farmers-future-delight-1637097-9983436.jar` | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |
| `forge-installer.jar`（只读，同 stock 宿主） | `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76` |
| `java.exe` 8u202 x64 | `c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47` |

## 主窗授权后的接线（本次不要执行）

- 继续用[工作台 runner](../r89CraftingTagSmoke/run.py) 已采用的 [R67 stock `launch`](../r67DataClient/run-release.py) 与私有桌面；先按主窗既有规则取得**唯一**租约，不探测后绕过、抢占或另建实例。既有 stock `launch` 默认就是全尺寸，短窗可沿用 [R76 的尺寸适配](../colonyControllerVerticalFocusSmoke/run.py)。不要执行旧工作台或 R76 整个场景。
- 主窗在已有 `launch(root, cache, pins, paths, receipt, ...)` 调用里，传入本目录 `runpy.run_path('.../verify.py')` 提供的 `staged=...['STAGED']`、`configure=...['configure']`、`switches=...['switches']`。`paths/pins` 使用 `installer`、`port`、`ffd`、`probe` 四个键，`probe` 使用本次构建 JAR/SHA；仅布置这三个模组，不携带旧探针、额外资源包或存档。`receipt['run']` 由主窗生成新的 32 位小写 hex nonce，开始前保留它给冷核对。不需要额外 Gradle 或游戏启动器。
- hooks 仅给已分配的 `client` 写 `.rb-r90-focus`（nonce + LF），并传 `-Drb.r90Focus.enabled=true`、`-Drb.r90Focus.run=<nonce>`、`-Drb.r90Focus.game=<规范的 client 绝对路径>`。专用模组在标题界面校验 lease 形状、版本和**已加载** JAR 的固定字节，之后只开一个新生存平坦世界 `rb112-r90-focus`（seed `90112289`）并自行保存退出。不要手工点键、改 GUI 状态或补发快照。

## 以后冷核对原始证据

运行方需先留存真实 JVM 日志、私有桌面退出证明（子 JVM `0`）、三份模组的前后 SHA 以及 `level.dat`／Overworld Anvil 区块清单；未确认退出时依原单槽规则保留现场。侧车不接管租约或回收。它只在 `$v/tmp/r90-focus-native-<nonce>/` 新建 `trace.json` 和 **8 张未裁切 PNG**；每张在对应 `DrawScreenEvent.Post` 读取实际 framebuffer，绑定前后状态、渲染号、停在边缘的指针及文件 SHA-256。预览没有独立高亮纹理，不能从 PNG 猜焦点；以同次渲染重读的原屏幕焦点状态为准。

```powershell
# $nonce 来自已授权的这次主窗启动，$probe 指向原始离线构建 JAR。
python -I -S -B "$repo/src/r90FocusSmoke/verify.py" --evidence "$v/tmp/r90-focus-native-$nonce" --run $nonce --probe $probe
```

校验器只读真产物，拒绝错 nonce、错误或缺失步骤、非原窗口关闭、无保存／断连、错误 PNG 尺寸／内容编码及散列不符。`RAW_FRAMES_AND_FOCUS_OK` 是 **36 个动作与 8 张原帧**的冷核对，不取代主窗的进程／存档见证。不签收旧归档、合成日志或人工截图。声音、物理键盘、锁定详情、打开 picker 内的方向键、`↑` 重绑及完整离线红绿矩阵不在本侧车覆盖范围。
