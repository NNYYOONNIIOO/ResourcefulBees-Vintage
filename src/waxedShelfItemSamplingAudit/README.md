# 蜡木搁板物品：R61 / 固定 26.3 的 UV 取样差异

**已冻结：离线 CPU A/B，不是客户端截图。** 只验正常 `resourcefulbees:waxed_shelf` 物品栈。两端都用同一张原图、同样的三块几何和显示变换；位置、面法线、轮廓均未见错位。找到的是 Forge 1.12 烘焙向面内缩 UV 后，少数贴图色阶在纹素边界取到了相邻一格，不是紫黑缺图、放错模型、图标变形，也不是已签的挂牌发光字问题。这个差异有可见的颜色采样结果，但是否在普通画面可稳定察觉**尚无实机证据**，不建议因此阻塞 R62。

## 固定输入与模型路由

- Forge 端以 [R61 发布包](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r61-caa22635.jar) 为准；SHA-256 `caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86`。R60 的入口、模型和 PNG 与 R61 字节相同，本侧车只烘焙 R61 一次。实际 [`ClientShelfContent`](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/main/java/com/teamresourceful/resourcefulbees/shelf/ClientShelfContent.java#L22) 绑定 `waxed_shelf#inventory`（meta 0）→ `models/item/waxed_shelf.json` → `resourcefulbees:block/waxed_shelf_inventory` → `minecraft:block/block`。独立运行只调用现有 2859 mapped 缓存的 `FaceBakery`，不是运行了 stock 客户端。官版 FFD **1.7.1 / 9983436** 无该路径覆盖。
- [固定上游入口](D:/GitHub/ResourcefulBees-26.3/src/generated/resources/assets/resourcefulbees/items/waxed_shelf.json) → [原物品模型](D:/GitHub/ResourcefulBees-26.3/src/generated/resources/assets/resourcefulbees/models/block/waxed_shelf_inventory.json) → 26.3 客户端 `minecraft:block/template_shelf_inventory` → `minecraft:block/block`。原入口、原模型及[原图](D:/GitHub/ResourcefulBees-26.3/src/main/resources/assets/resourcefulbees/textures/block/waxed_shelf.png) 与固定源码重建 JAR 一致。模板与 Forge 展平 JSON 的 18 面、UV 和关注的 `display` 一致。原 32×32 PNG SHA-256 `003b25bf7304f4364fd1a4e374fb4fce0f1394f4c3c3ea060930b67a8d2e46b5`。
- 同一输入分别进入 Mojang 26.3 官方客户端和 NeoForge **26.3.0.46-beta** source-rebuild patched 客户端的原生 `FaceBakery`；两端的类文件不同，但本样例两份顶点、UV、解码 ARGB 导出逐行完全一致。探针使用同一个小型 CPU sprite 空间，不创建纹理上传、渲染材质或游戏窗口。所有核心输入 SHA-256 见回执；没有把重建 JAR 当历史二进制。

## 新差异和采样

| 取景 | 同位置取样（左上角 0 起） | 26.3 | R61 |
| --- | --- | --- | --- |
| `gui` 原显示变换 `[30,225,0]` / 位移 `[2.5,-1.5,0]` / 缩放 `0.625`；GUI 2× 的 32×32 槽 | **(12,23)**，`shelf_bottom.up`，1/1024 个未打光颜色样本改变 | UV `(29.00052,8.61614)` → `(29,8)`，`#C18E3C` | UV `(28.99051,8.61490)` → `(28,8)`，`#BC8138` |
| `firstperson_righthand` 原显示变换 `[0,135,0]` / 位移 `[0,-2,0]` / 缩放 `0.5`；共用 96×96 正交相机 | **(39,36)**，`shelf_top.north`；24/9216 个未打光颜色样本改变 | UV `(0.99306,0.16667)` → `(0,0)`，`#BC8138` | UV `(1.00708,0.17033)` → `(1,0)`，`#B57934` |

裁切按像素中心投射，选正确朝向最近的面并做最近纹素采样；没有光照、雾、GPU/atlas filtering、实体相机、手持摆动或图集环境。比如外壳北面 U 边从 26.3 的 `[0,16]` 纹素变为 Forge 的 `[0.016,15.984]`，不是源 JSON 改了 UV。手持行只证明**给定手持模型变换下的颜色分歧**，不是说实际玩家画面固定差 24 像素。两套软件样本的占位轮廓相同。

已签的 [R58 栅栏物品／活板门粒子](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/waxedDecorationGpuSmoke/README.md)、[放置搁板湿态](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/shelfSmoke/CLIENT.md) 和 [R61 真实挂牌文字](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/waxHangingSignScopeSmoke/README.md) 都没有被重跑；它们也不签这个搁板**物品**的取样。

## 离线冷复现与最小下一步

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
py -3 -B -X utf8 "$r/src/waxedShelfItemSamplingAudit/verify.py" --label r61-shelf-ab-main
```

预期退出 0：`PASS shelf item CPU A/B: 18 coincident quads, GUI 1 / right-hand ortho 24 differing unlit samples`。需要本机已缓存的 JDK 8u202、JDK 25 和固定 JAR，缺项直接退出。每个标签只用一次，所有 Java/Python 输出都在验证根 `tmp/waxed-shelf-item-sampling/<label>`；只编译两个小型 CPU 探针，没有运行 Gradle、修改缓存或分配实例。已封存 [report.json](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/waxed-shelf-item-sampling/r61-shelf-ab-2/report.json) SHA-256 `d08c5882af454f070626938a2ec630700159c48f17e72a69e19c436e28597083`，有 [GUI A/B/差掩码](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/waxed-shelf-item-sampling/r61-shelf-ab-2/gui-2-A-B-diff.png) 和 [手持模型 A/B/差掩码](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/waxed-shelf-item-sampling/r61-shelf-ab-2/right-hand-ortho-6-A-B-diff.png)，均按 26.3／Forge／差的顺序排列，不是截图。

**下一个验证原子**：只有主窗已有客户端时，给原版库存同一槽放一件 `waxed_shelf`，锁 GUI Scale 2、无遮挡、无悬停遮罩，保存该 32×32 裁切和版本/缩放；若已有固定 26.3 同条件，可串行取对应裁切。先确认是否确有可见异常，不拿上表未打光色值当实机预期，也不为这一个采样点单独开实机。**若确有需要修的差异**：候选只动本模组 `waxed_shelf_inventory.json` 的已证面 UV（先离线试逆抵消 2859 拟合，验证出界和原贴图包不串色），以 R61 为红、候选同投影的对应纹素与 donor 一致为绿；额外要求三块 18 面、显示变换、轮廓、PNG、放置模型/状态均不变。若仅引擎取样舍入而实机不可感知，保留此说明即可；不要换 PNG、改通用 FaceBakery／原版模板或碰铺放渲染。未修改生产或暂存。
