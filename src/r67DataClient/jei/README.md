# R67 离心机：真实 JEI 4 客户端证据

此切片随 `rbr67dataclient` 私有 sidecar 打包，不进生产 JAR。固定 Java 8u202、Minecraft 1.12.2 / Forge `14.23.5.2859`、R67 生产包 `0a6d83be…`、官方 FFD 1.7.1（Curse `9983436`）和 JEI `4.16.1.1013`，沿用上层协调器的入包、版本和哈希校验。客户端不安装或改写配方；使用旁边 `centrifuge` 切片在同一世界里经 `/reload` 安装、随后保留的两条私有配方。

## 取证与判读

- `JeiLane.Observer` 由真实 JEI 发现，只接收 `onRuntimeAvailable`，不注册分类或配方。启用 `-Drb.r67DataClient.enabled=true` 后，Forge 客户端 `START` 事件在服务端切片运行期间也会观察 R67 的客户端资源快照。只有当前 `WorldClient`、开放的 `NetworkManager` 相同且至少观察到两个不同的已接收快照身份（登录及至少一次后续发布），才允许采集。随后在同一快照、同一 JEI runtime 下跨过一次完整的 tick，给生产 `WorldJeiRecipes` 的 `END` 刷新机会；协调器从客户端 `END` 调用 `JeiLane.tick(Minecraft)`，未就绪返回 `null`。观测的客户端 tick 与代数是本切片本地计数，合并到一帧的包可能只见最后一代，不是服务端 reload 序号，也不要求配方本身在后续 reload 变化。
- 只用 JEI 的 `IRecipeRegistry` 取已注册且可见的 `resourcefulbees:centrifuge`。该分类的无 focus 配方列表必须恰有一条 **`r67centrifuge:visible_nested`**；同一个 ID 也须出现在木炭用途与水产出查询，煤炭（meta 0）和木棍用途不可返回该 ID。用水的 **OUTPUT** focus 创建 JEI 原生 `IRecipeLayoutDrawable`，不会用预期输入缩窄物品输入槽。读取布局中的实际槽、所有备选及当前显示栈，要求恰有一个物品输入槽（0），且仅为 `minecraft:coal`、meta `1`、数量 `1`、无 NBT（旧端的木炭）。水的 focus 只用于找行，不证明流体量；精确出货及默认／零概率由离心机机器切片负责。
- **`r67centrifuge:hidden_partial`** 不应出现在同一分类，无 focus、空蜂罐用途、纸或熔岩产出查询都必须按该 ID 找不到。其它配方匹配同样的 focus 不影响断言。不造捕获罐，不依据空蜂罐证明服务端匹配；与机器切片的真实 FFD 捕获罐运行结果一起读，才可区分“服务端能执行但没有 JEI 展示代表”和“配方未加载”。
- `status: PASS` 才通过；`DIFFERENCE` 保留已观测的分类、精确 ID 命中、focus、布局或异常及失败断言。就绪后缺分类、目标行或正确输入不再以 `null` 掩盖。客户端快照身份只用于等待，不读服务端表，不调用生产 `displayRecipes()` / `previewInput()`，不调用分类或 wrapper 的构造及填槽方法来替代 JEI。此处没有截图、屏幕点击、donor UI 或五蜂覆盖声明，也不单独证明其它服务器切片的 reload。

## 定向离线校验

可用 Java 8 `javac -proc:none -source 8 -target 8` 单编 `java/local/rb112/r67client/JeiLane.java`。用验证根已有的 `tmp/solidification-custom-data-red-green/classpath.txt` 中的 Forge `2859`、JEI `4.16.1.1013`、FFD `9983436`（MCP `snapshot_20171003-1.12`）及依赖，去掉其中的共享 `port-build/build/classes/java/main` 和 `port-build/build/resources/main`，改用验证根 `inputs/resourcefulbees-1.12.2-r67-0a6d83be.jar` 提供 port 类型。将 `-d`、工作目录、`TEMP`/`TMP` 和 `-J-Djava.io.tmpdir` 指向验证根 `tmp` 下独有子目录。本次用 Java 8 `javac` 编译通过，并以缓存的 SpecialSource 1.8.3 `--live` / `createMcpToSrg/output.tsrg` 重映射；`javap` 核对了 `tick(Minecraft)`、JEI 观察者、Forge 订阅和客户端 SRG 调用。此项只验证编译和接口，不启动游戏、不跑共享 Gradle，也不是实机 JEI 回执；正式客户端证据由上层协调器产出。
