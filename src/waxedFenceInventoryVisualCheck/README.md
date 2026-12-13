# 蜡木栅栏物品：固定 26.3 的有效库存模型

**工作树离线已验证，随 R58 合批。** R57 仍是旧的库存模型；候选成品另验。以下定向对照不启动 Minecraft，也不执行 Gradle。只比较默认包中的 `resourcefulbees:waxed_fence` **物品**，不签放置方块、相邻连接、含水、所有原版栅栏或 GUI 像素。

固定 26.3 的 `items/waxed_fence.json` 和 Forge R56 的 `models/item/waxed_fence.json` 最终都绑定 `resourcefulbees:block/waxed_fence_inventory`。这两份 RB 模型都继承 `minecraft:block/fence_inventory`，但各客户端的原版父模板不同：26.3 是 **8 个长方体／40 面**，上横档 Y `[12,15]`、下横档 `[6,9]`；R56 有 **4 个长方体／24 面**，上横档 `[13,15]`、下横档 `[5,7]`。用同一张完全不透明的原蜡木板 PNG，从东侧正投影，以模型坐标一单位为采样，轮廓 R56 覆盖 176 格，donor 覆盖 200 格，**48 格不同**。例如 `(Y,Z)=(12,7)` 单元只在 donor 有模型，`(5,7)` 只在 R56 有。这是固定模型的几何证据，不是 GUI 像素计数；两套模型的共同物品变换相同。

补丁把 donor 的 8 个模型元素及全部 40 面的 UV 固定到**本模组的库存模型**，保留兼容的显示变换；不抄入 26.3 独有的 `on_shelf` 变换。用原 `waxed_planks` 资源给 `texture` 和 `particle`，不改 PNG。1.12 `ModelBlock` 若把父子层展平后还写同一层 `particle: #texture`，会报 `upward reference`；因此显式写同一个原 sprite。`gradle/legacy-content.gradle` 只让出 `waxed_fence_inventory.json`，并排除该路径的旧增量生成件；不动已有物品绑定、放置的 post/side、blockstate、配方、语言、FFD 或 `assets/minecraft`。

## 纯离线复跑

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$m = "$v/colony-controller-ui/source-rebuild-26.3"
$t = "$v/tmp/waxed-fence-inventory"
$verify = "$r/src/waxedFenceInventoryVisualCheck/verify.py"
$inputs = @(
  '--donor', "$m/build/libs/resourcefulbees-2.0.1-alpha.1.jar",
  '--donor-client', "$m/nfrt/artifacts/minecraft_26.3_client.jar",
  '--forge-client', "$env:USERPROFILE/.gradle/caches/minecraft/net/minecraft/minecraft/1.12.2/minecraft-1.12.2.jar",
  '--baseline', "$v/inputs/resourcefulbees-1.12.2-r56-673a1d6c.jar",
  '--ffd', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
)
# 冻结期间，读取验证根中待合的原样文件：
python -B -X utf8 $verify @inputs --source "$t/waxed_fence_inventory.json"
```

脚本钉住上述五个 JAR 的完整 SHA-256，排除官方 FFD 1.7.1 / 9983436 对本入口的覆盖。固定 R56 作为待验证源和同层粒子别名反例各退出 1，正确源退出 0。另用 8u202 和 Forge 2859 mapped 类的实际 `ModelBlock`、`FaceBakery`，在**不启动游戏**的 JVM 中确认 R56 为 24 个 quad、候选为 40 个，顶点投影为 176／200；两者粒子都解析到原纹理。辅助源码与结果见[验证根](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/waxed-fence-inventory)的 `CheckFenceModel.java`、`headless-model-check.log`。这是定向 CPU 烘焙，未运行客户端完整模型注册、光照或 GPU。

**仅开放下一批生产写入之后**：主窗可检查并应用 [production-fence-inventory.patch](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/waxed-fence-inventory/production-fence-inventory.patch)（SHA-256 `59e5470dd827fcb779b813fdcfb46e3bf213906b26a3db6219f399ec8269c9dc`）。再去掉 `--source` 用工作树文件复测；打包完成后添 `--candidate-jar <发布 JAR 绝对路径>`，校验库存模型仅一份，旧物品链接、世界模型／状态、配方及 PNG 仍相同。实机若要看，最短是在相同 GUI 缩放下对比物品栏的同一个 `waxed_fence` 堆栈，无需重新跑其他装饰或机器。
