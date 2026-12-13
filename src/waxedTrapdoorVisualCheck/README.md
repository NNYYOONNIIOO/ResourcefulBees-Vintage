# 蜡制活板门：固定 26.3 默认外观的 UV 对照

**场景**：默认资源包、无遮挡的 `resourcefulbees:waxed_trapdoor`，闭合下半、高处俯视。固定 26.3 的同名 blockstate 把 `facing=north,half=bottom,open=false` 不旋转地交给自己的 `waxed_trapdoor_bottom` 模型。它使用 `template_orientable_trapdoor_bottom` 的 `up` UV `[0,16,16,0]`。Forge R55 同一状态走旧版 `trapdoor_bottom`，`up` 是 `[0,0,16,16]`：在同一个面上反向读取 V。窄边也有差异，26.3 闭合侧边取纹理的 `0..3`，旧版反向取 `16..13`；打开模型两条窄边还缺少 26.3 的 90° 取图方向。

有效模型和原贴图均从固定 JAR 读取，不从相似的另一种木活板门推断。两包使用同一张 16×16 PNG（`191a0382add709e973bea9190d42b79919fbe1587a68846668b35c7c1081678e`）。R55 **16/18** 个面布局不同；默认俯视面 **140/256** 个纹素中心采样不同（两边均不透明时 **84** 个 RGB 不同，另有 **56** 个 alpha 不同）。例如面内零基坐标 `(4,1)`，donor 是 `(188,129,56)`，R55 是 `(203,151,62)`，两边均不透明。固定 FFD 1.7.1 / 9983436 JAR 不覆盖这些资源路径。

修复只在本模组的 `waxed_trapdoor_bottom/top/open` 模型中明写 UV。保持原几何、剔除面、粒子纹理、旧版 `thin_block` 物品变换、16 个状态映射和同一张 PNG。生成器仍负责状态、物品和配方，唯独不再生成这三份模型；打包时也排除旧增量构建可能留下的三个生成件。不写 `assets/minecraft`，不改普通原版门、FFD、放置或红石。离线复验：**18/18** 个有效面布局一致，默认俯视面 **256/256** 个原始纹素中心采样一致。

## 纯离线复跑

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$m = "$v/colony-controller-ui/source-rebuild-26.3"
$check = @(
  '--donor', "$m/build/libs/resourcefulbees-2.0.1-alpha.1.jar",
  '--donor-client', "$m/nfrt/artifacts/minecraft_26.3_client.jar",
  '--forge-client', "$env:USERPROFILE/.gradle/caches/minecraft/net/minecraft/minecraft/1.12.2/minecraft-1.12.2.jar",
  '--baseline', "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar"
)
python -B "$r/src/waxedTrapdoorVisualCheck/verify.py" @check
```

主窗已有合批构建时，在同一命令末尾加 `--candidate-jar <实际发布 JAR 的绝对路径>`：要求三份源模型各打包一次，且状态映射、物品父模型和 PNG 没有变化。把真正的 R55 误传作候选已验证会被拒绝。脚本钉住四份输入 SHA-256，不写回执/缓存，不需要 Gradle 或客户端。R57 已用本入口当时版本验成品：三模型各一份、状态／物品链接／PNG 不变、18 面与 256 个采样吻合。该初版只核对静态纹素，**不能证明同层粒子别名可解析**。以上不是世界光照、含水状态、第三方资源包或 GPU 画面验收。

## 1.12 实际粒子解析复验

R57 的三份显式模型把 `particle: #texture` 从上游父模板抄到与 `texture` 同一层。固定 Forge 2859 的 `ModelBlock.resolveTextureName("#particle")` 实际在三个 R57 包内条目上都返回 `missingno`（不是活板门六个面的纹理）。现在三份模型把粒子直接绑定到同一张原 `resourcefulbees:block/waxed_trapdoor`，原 PNG、UV、模型布局及父级物品变换未动。真实 Java 8u202 mapped `ModelBlock` 逐个检查 R57 原成品和当前源码，三个均为 `missingno → resourcefulbees:block/waxed_trapdoor`。[CPU 原件日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/waxed-trapdoor-particle-r57-red-source-green.log) SHA-256 `1640bc10000a7d7706f91088d75eae75528e0efde7bf9ef24b7b7f245cacdcd7`。现行脚本要求本体显式粒子 ID，`WaxRedstoneTest` 另测真实解析器与物品继承，不会再接受 R57 的同层别名。此处不签世界中的实际破坏粒子帧或已修候选打包结果。
