# 双面蜡木悬挂标牌：远处望远镜内的彩色发光字描边

**主窗独立离线复跑已通过，已合入生产源；尚未运行发布客户端作像素验收。** 普通玩家在 16 格以外用第一人称望远镜读标牌时，固定 26.3 仍为**彩色发光字**提交描边；Forge R59 少了这圈描边。R58/R59 的 `RenderWaxedHangingSign.class` 实测逐字节相同，SHA-256 `eac09dcd748d4a9400e155c8ac314cc15e7db225ecf6bb6126397443062245fe`。这不是原图遗失，也不是前后面的文字数据被串换。

## 固定来源与最小红绿

- 原树由 `ModBlocks` 注册 vanilla `CeilingHangingSignBlock` / `WallHangingSignBlock`，`ResourcefulBees` 把两块加入 vanilla `HANGING_SIGN` 方块实体类型。实际官方 26.3 client 的 `AbstractSignRenderer.isOutlineVisible`：本地玩家第一人称且正在 `isScoping()` 时直接为真，否则是相机到方块中心距离平方 `<16²`。`submitSignText` 只给发光字启用描边；黑色发光总描边，普通彩色发光描边为染色 RGB 的 0.4 倍，发光主体仍用本色和满亮度。以实际官方 client 字节码复核；用同批固定 NeoForge 重建的 sources 提取 Java 判断用于回放，不把重建包当历史包。
- 固定上游重建模组与 R59 的**方块、物品、编辑器三张原 PNG 均逐字节一致**。26.3 与旧端在文字变换处都在同一基准朝向的背面另转 180°，且分别取两面文字；本补丁不改变两面法线、文字位置、材质、染色数据或光照强度。未签全部朝向的画面。
- 旧端 `drawSide` 只有 `color == 0 || (camera != null && distance² < 256)`。官版 FFD **1.7.1 / 9983436** 的 `ItemSpyglass` 使用时进入原生 active hand；其第一人称缩放也核对 active stack 恰为 FFD 自己的 `SPYGLASS`。前提是该 stock 配置启用并注册 FFD 自己的铜内容/望远镜，不宣称其他模组的镜子等价。
- 已合入的 `scoped-outline.patch` 只修改 `RenderWaxedHangingSign.java`：距离判断前补第一人称、非空玩家、正在使用该 FFD 实例的条件。仍将同一个 flag 分别传给正／反面，现有 FFD 非发光分支继续不画描边。不改生产 GUI、贴图、标牌方块、编辑包或 FFD 自身。

| 单行案例 | 固定 26.3 语义 | R59 实际 FFD 函数提交 | 仅应用候选 |
|---|---|---|---|
| 正面红色发光，第一人称实际使用，24 格 | 有描边 | 0 个偏移调用，仅红色主体 `#FF0000` | 8 个 `#660000` 偏移调用，主体不变 |
| 背面青色发光，同条件 | 有描边 | 0 个偏移调用，仅青色主体 `#00FFFF` | 8 个 `#006666` 偏移调用，主体不变 |
| 其余 10 个控制 | 不改变 | 15 格彩色、远处黑色各 8；恰 16 格、仅持镜、第三人称两种、其他物品、空使用栈、非发光、没玩家和相机各 0 | 与 R59 相同 |

回放先核对发布包字节码、正式 FFD 使用入口和现代 client 字节码。它从固定 Git 源 + 仅在 work 里对一份 Java 文件应用补丁，使用缓存真实 Forge/FFD ABI 编译候选；然后用提取的原/新判断调用**官版 FFD JAR 中未改动的 `SignTextRendering.draw`**，只把输出接到记录坐标和 ARGB 的 `FontRenderer` 测双。被统计的是 FFD 的 **字体调用**，不是 26.3 的顶点数、GPU 像素、实机使用或真实相机事件。

## 离线复跑，无游戏、无 Gradle

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$r/src/waxHangingSignVisualAudit"
python -B "$s/verify.py" --out-dir "$v/wax-hanging-sign-visual/replay-cold"
# 可选：在主仓尚未应用时，只核验补丁可应用性；这条不落入主仓。
git --no-optional-locks -C $r apply --unidiff-zero --check -- "$s/scoped-outline.patch"
```

需新专项输出路径，旧路径不覆盖。`verify.py` 内固定官方 26.3 client、NeoForge 26.3.0.46-beta sources、26.3 模组重建包、R59 和 FFD 的完整 SHA-256；默认用 Java 8u202。结果应为 `PATCH_COMPILED`、两个 `modern_outline=true stock_strokes=0 candidate_strokes=8` 及 `PASS: 2 expected sealed-release reds, 12 candidate greens`。无运行槽或联网依赖；编译与 JVM 的 tmp/home 只在此专项工作目录。字体测双不参与发布构建。

## 主窗如需实机

在已获授权的唯一 stock slot 内，用一块干燥北向墙挂标牌。近处分别编辑、染色并使用发光墨囊：北侧正面写 `FRONT` 染红，南侧背面写 `BACK` 染青，避免黑色特例。固定白天/亮背景，分别回到各自法线方向约 24 格、对准该面，第一人称按住真正的望远镜（右键，不是只手持）；候选应在保持主体染色的同时出现暗色描边，放开后在该距离描边消失。近处 15 格和远处黑色发光可用作不变对照。用同一块标牌的双面即可，不需再跑 R58 活板门、栅栏或标牌编辑烟测。未报告任何实际 GPU 图像。
