# R58 蜡木装饰：真实破坏粒子与库存 GPU 像素

**主窗已完成 R58 实机与冷回放。** 已签的 `waxedTrapdoorVisualCheck`、`waxedFenceInventoryVisualCheck` 不重做：它们证明 CPU 资源/模型，不证明原生粒子和 GUI 帧缓冲。现有 `beeconGpuSmoke` 把目标和 FBO 都写死在 Beecon TESR，不能换入栅栏或活板门直接跑。本侧车只复用已跑过的 stock stage、独占槽和私有桌面 launcher；不修改旧探针、生产或打包。

## 主窗复跑（一次实机）

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$r/src/waxedDecorationGpuSmoke"
python -B "$s/test_contract.py" -v
python -B "$s/run-release.py" --preflight-only
# 上行退出 0，且主窗确认唯一实例槽已经释放后，才执行：
python -B "$s/run-release.py" --receipt-name waxed-decoration-r58
```

- 复用 R58 `inputs/resourcefulbees-1.12.2-r58-50ff5309.jar`，SHA-256 `50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7`；Forge 2859、官版 FFD **1.7.1 / 9983436**、Java 8u202。缓存只读；预检只验固定输入与 SRG 类，不分配槽。
- 侧车成品：`D:/codex/2026-12-01/qi-wa/work/forge-validation/waxed-decoration-gpu/release-srg-r1/rb-waxed-decoration-gpu-probe.jar`，SHA-256 `eba91077c24414bd1be32f814dc01cc97a7ff7c38822c1baf9d3c43bb4d5acc9`。不需重编。若要离线复编，可用 `python -B "$s/build-probe.py" --out-dir "$v/waxed-decoration-gpu/release-srg-cold"`，只读现有 mapped Forge、MCP→SRG 映射与 SpecialSource 缓存，javac / remap 的 TEMP 和 home 留在该专项子目录。
- 唯一运行槽为 `D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance`；不操作系统鼠标、不下载、不启动第二实例。避免改变窗口或移动光标覆盖目标槽。私有 launcher 的 JVM 上限为 420 秒。回执名已存在则拒绝，诊断复跑用新后缀，例如 `--receipt-name waxed-decoration-r58-r2`。成功发表后才清槽；若 JVM 已启动但失败，保留原运行与日志供主窗诊断，不自行清。

## 通过判据

1. **活板门**：服务端放入北向、闭合、下半 `resourcefulbees:waxed_trapdoor`，等待客户端看到同一状态且该位置没有已有粒子。服务器调用原生 `World.destroyBlock(pos, false)`（其 `2001` 世界事件走正常整合服包）；随后客户端必须看到同位置变回空气，并在实际 `ParticleManager` terrain 队列里读到 **64 个**该位置的原生 `ParticleDigging`。64 个的源状态、层号 1 和实际绑定的 sprite 对象都必须吻合；统一 ID 为 `resourcefulbees:block/waxed_trapdoor`，为已拼接的 16×16 非 `missingno`。不自行生成粒子、改纹理或发替代效果包。
2. **栅栏**：打开原版生存 `GuiInventory`。同一槽和同一真实游戏 color attachment 录 **空 → 一件 `resourcefulbees:waxed_fence` → 清空**。填/清由整合服正常库存容器同步，客户端等实物入槽后读取原版已经绘制的缓冲；没有手动调物品渲染器或构建 FBO。`glReadPixels(GL_RGB)` 原样归档 3 个 32×32 底朝上的 crop，每个 **3,072 B**。第三帧须逐字节恢复第一帧，第二帧须有非平坦的图标像素差，并记录 GL vendor/renderer/version（排除已知软件渲染）、槽号、crop、变化像素数和边界。`inventory-triptych.png` 是无损的空/有/清空横排，只做行序翻转，不是完整游戏截图。
3. 预期 `PASS wax decoration R58`；在 `D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-decoration-r58/` 生成 `receipt.json`、`wax-gpu-actions.tsv`、原样 RGB 和 PNG。`passed=true`、`world_saved=true`、`child_exit_confirmed=true`、`exit_code=0`，回执绑定输入、真实退出、世界保存与证据 SHA-256。

**仅签**这一种干燥活板门的真实粒子选图和 R58 的原版库存栅栏像素。不是活板门粒子画面像素对比、真实挖掘/掉落、R57 GPU 阴性、26.3 像素/顶点 1:1、栅栏世界方块渲染或资源包矩阵。栅栏截图空白控制只能证明实际绘制，不代替已签的上游 40 面几何对照。

## 主窗 R58 实测

正式包的真实活板门破坏事件生成 **64 颗**原生 `ParticleDigging`，64/64 均绑定原 `resourcefulbees:block/waxed_trapdoor` sprite。原版库存同一槽空→栅栏→清空：NVIDIA RTX 4060 的实帧中有 **322 个像素变化、21 种颜色**，清空后逐字节回到原图。见[回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-decoration-r58/receipt.json) SHA-256 `9c94021218f1a2eb532428db11bf5cfc265db2e247a17a114320623929616bf0`和[原库存三帧裁切](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-decoration-r58/inventory-triptych.png)。主窗 7 份离线契约均通过；JVM 退出 0、原生世界保存、单槽回收；冷读原 TSV 与三份 RGB，重新生成 PNG 字节和回执完全一致。这里只签粒子的真实 sprite 与栅栏实际绘制，不把三帧当作 26.3 像素 1:1。
