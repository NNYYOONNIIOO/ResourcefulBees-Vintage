# R58 stock JEI 繁殖悬停：简中与英文

本侧车仅验 **`resourcefulbees:breeding`**。复用 `jeiWorldSmoke/run-client-release.py` 的 stock Forge/JEI 输入校验、缓存布局、独立桌面及单槽工具；**不装旧 JEI 探针**，不跑离心机、手摇曲柄、机器罐或旧截图矩阵。生产和旧侧车均不改。

## 唯一实例运行（由主窗执行）

Java 8u202 / stock Forge 2859 / FFD 1.7.1 文件 9983436 / JEI 4.16.1.1013 / 固定 R58。离线构建已完成，不需要先跑 Gradle。确认持有 `rb-active-instance` 租约且无其它 JVM 后：

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$cache = "$env:USERPROFILE/.gradle"
$jei = "$cache/caches/modules-2/files-2.1/mezz.jei/jei_1.12.2/4.16.1.1013/91767806d0329ef91b9277142a359b078c57e92d/jei_1.12.2-4.16.1.1013.jar"
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$probe = "$v/tmp/jei-breeding-r58-srg-02/rb-jei-breeding-tooltip-probe.jar"
$probeSha = '88ab9bfed4e491ad4f2a0cec9d6b60cd84c5f08900ccdd7e7846baa6ff335b94'
python -B "$repo/src/jeiBreedingTooltipSmoke/run-release.py" `
    --scratch "$v/run" --receipt-name 'jei-breeding-tooltip-ffd171-r58.json' `
    --java "$jdk/bin/java.exe" --gradle-home $cache --installer "$v/inputs/forge-installer.jar" `
    --ffd-jar $ffd --jei-jar $jei --port-jar "$v/inputs/resourcefulbees-1.12.2-r58-50ff5309.jar" `
    --probe-jar $probe --expected-probe-sha256 $probeSha
if ($LASTEXITCODE -ne 0) { throw 'R58 JEI breeding-hover acceptance failed; inspect receipt and slot' }
```

在同一条命令追加 `--check-only` 只读核对哈希和 SRG，不访问游戏、不保留槽，亦不启动 Java。正式执行不覆写同名回执或证据目录；重试用新名字。原始 `client.log`、私有桌面 PID/退出日志、客户端 verdict、原始 `observations.json` 和十张独立游戏帧 PNG 保存于 `receipts/jei-breeding-tooltip-ffd171-r58-evidence/`，回执逐件记录 SHA-256。预期客户端 verdict `CAPTURED`、runner `PASS`、`child_exit_confirmed: true`、`jvm_exit: 0`。确认退出并发布回执后才回收自己取得的槽；无法确认退出时保留槽，不绕过。通常只需一次启动和一场世界；探针总期限 3 分钟。

## 真正见证的行为

`fixture.json` 以 `data/rbjeibreeding/recipe/tooltip.json` 放入新世界 datapack，走正常整合服务器加载和生产同步索引。等待世界专有 `minecraft:dragon_breath` **输出焦点**出现在真 JEI 繁殖分类；选到 `RecipesGui` 当前实际绘制的 `RecipeLayout`，既不自建 wrapper，也不比较手工 `I18n.format` 或直调生产 callback。先 `zh_cn`，再经 stock Forge 的 `LanguageManager` 和语言资源刷新，重开同一行做 `en_us`。每一目标通过 LWJGL 移动本地游戏光标，核对真实页面 hit、槽号/方向、显示物和 Forge `RenderTooltipEvent.PostText` 事件堆叠；`DrawScreenEvent.Pre/Post` 约束同帧，PNG 从游戏 framebuffer 原样读取。`PostText` 行及边界被保留，常规物品／mod 名等非繁殖提示不作全文固定。只读使用固定 JEI 4 具体布局（`recipeLayouts`、`GuiIngredient`），不用假的 JEI 或替换渲染器。

键前缀为 `gui.resourcefulbees.jei.breeding.tooltip.`，每语言各五行观测，顺序如下：

| 悬停 / 槽 | 目标及顺序固定的键（后缀） | 关键参数 |
|---|---|---|
| `zero-feed` / item 1 | `either_jar` → `not_consumed` | 普通蜂罐预览 1 个；实际 feedAmount 0 |
| `captured-feed` / item 3 | `captured_bee_preview` → `consumes` → `returns` | 煤蜂罐预览 3 个，成功消耗 3，返还 3 × `玻璃瓶` / `Glass Bottle`（声明模板数故意是 12） |
| `optional` / item 4 | `either_jar_consumed` → `consumes` | 省略 optional，实际默认罐；成功消耗 1 |
| `child-item` / item 5 | `selection_weight` → `chance_after_selection` | 普通物品龙息；权重 `5 / 8`（`62.5%`），独立选中后 `12.5%` |
| `child-entity` / entity 2 | 同上，两条必须在**实体**提示也出现 | 独立声明钻石蜂；事件 `ItemStack.EMPTY`，不是物品提示重放 |

文本验收逐条匹配冻结中英文实际字面值，允许 Minecraft 色码；拒绝缺失、错语种、错顺序、用权重百分比冒充配置成功率、`%s`/`%%` 残留及提示超出显示尺寸。PNG/文字是运行证据，不作 OCR 或与 26.3 的像素匹配；未证明字体排印主观质量、繁殖实际消耗/随机分布、其它语言/分辨率/类型，也不声称人工可操作或物理鼠标点击（打开页面用 JEI focus API）。

## 离线重建及复核

```powershell
python -B "$repo/src/jeiBreedingTooltipSmoke/test_run_release.py" -v
python -B "$repo/src/jeiBreedingTooltipSmoke/build-probe.py" --java-home $jdk --gradle-home $cache `
    --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --out-dir "$v/tmp/jei-breeding-r58-srg-rebuild"
```

只读既有 Forge snapshot 映射缓存与 JEI 发行物；Java 8u202 `javac` + 现有 SpecialSource 1.8.3 `--live` 产生仅含观察者的 SRG JAR。映射 SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3`；fixture SHA-256 `f5669edbdaa026058ed49aabca03937f30ac53e832f82a1bd44022b2e30f34cb`。产物只落验证根 `tmp` 内新目录，不运行游戏或 Gradle。`tmp/jei-breeding-r58-inspect/` 中有构建、预检、9 个离线契约和 R58 实物 `.lang`/原版瓶名比对日志；映射版 probe 的预检红例也通过。离线合成行不是运行回执。

收到实跑后，可从独立 JSON 复验同一验收契约，再与回执中的 SHA 对照原始 PNG / 日志：

```powershell
python -B -c 'import json,runpy,sys; r=runpy.run_path(sys.argv[1]); print(r["validate_observations"](json.load(open(sys.argv[2], encoding="utf-8"))))' `
    "$repo/src/jeiBreedingTooltipSmoke/run-release.py" "$v/receipts/jei-breeding-tooltip-ffd171-r58-evidence/observations.json"
```

## 主窗 R58 实测

一次真实 stock JEI 客户端，加载 fixture 后按 `zh_cn → en_us` 测过同一繁殖分类页。每种语言五个原生悬停事件共十个：不消耗、消耗／返还、空或装蜂罐、物品与实体的权重及独立成功率均按预期显示。原进程退出 `0`，唯一槽已回收。主窗复跑 9 项侧车契约，从磁盘验证 `observations.json`、完整证据 manifest 和十张 PNG 哈希，抽查[煤蜂罐中文悬停图](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-breeding-tooltip-ffd171-r58-evidence/zh_cn-captured-feed.png)。[主窗回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-breeding-tooltip-ffd171-r58.json) SHA-256 `4bdfa49def6884fb8b6d0cb6fae00bd3e6dbf524c0b9f2d5c73caffe1fa4821b`，冷读原始观测 SHA `2e514c04f7fb7b6a2093834bd48d07507fecb54155d2ce904c044b9bd1e24b0a`。

## R65：用同一侧车只验蜂蜜突变

`--fluid-mutation` 切至单独的 `rb-jei-honey-mutation-tooltip-v1` 协议：两个世界包覆盖分别把煤蜂的彩虹蜂蜜**源→流**和 Beeper 的普通蜂蜜**流→源**接到真 JEI `resourcefulbees:mutation`。按真 JEI 的流体输出反查打开布局，采集英／简中各四帧，验证输入/输出槽、实际 Forge 流体名、`1000 mB`、命中坐标、同帧 `RenderTooltipEvent.PostText` 行和 PNG。预期语言是独立字面值，不能用流体贴图相同、误入其它槽或直接调用生产 tooltip 回调冒充。离线合约现为 12 项，原繁殖 9 项不变；该模式**不启用繁殖场景**。

用上节相同的 Java 8u202 / Forge 2859 / 原始 FFD 1.7.1 / JEI 4.16.1.1013，复用同一槽和 R65 成品：

```powershell
$side = "$repo/src/jeiBreedingTooltipSmoke"
$probe = "$v/tmp/jei-honey-mutation-r65/rb-jei-breeding-tooltip-probe.jar"
$probeSha = '94e7b3c44a563ee8ce81d6b24d87f17a492a79d241e7ddadf556eeaa99671360'
$port = "$v/inputs/resourcefulbees-1.12.2-r65-ee10577e.jar"
$receipt = 'jei-honey-mutation-ffd171-r65-01.json'
# 构建探针仍使用上节 build-probe.py，将 --out-dir 改成验证根 tmp 的新子目录。
# 重跑必须换回执名；已归档的证据优先离线验证，不必再次启动。
python -B "$side/run-release.py" --fluid-mutation --scratch "$v/run" --receipt-name $receipt `
  --java "$jdk/bin/java.exe" --gradle-home $cache --installer "$v/inputs/forge-installer.jar" `
  --ffd-jar $ffd --jei-jar $jei --port-jar $port --probe-jar $probe --expected-probe-sha256 $probeSha
python -B "$side/run-release.py" verify-fluid "$v/receipts/$receipt"
```

[本次原始回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-honey-mutation-ffd171-r65-01.json) SHA-256 `f5e153e26abb34862ca76aca2642f40bb55149fcbebe9e2e746655d619b57590`；`PASS`、`PASS_REPLAY`，Java 启停退出 `0`，单槽已回收。实测的 [简中彩虹蜂蜜流动产出](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-honey-mutation-ffd171-r65-01-evidence/zh_cn-rainbow-flowing-output.png) 和 [英文普通蜂蜜流动输入](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-honey-mutation-ffd171-r65-01-evidence/en_us-honey-flowing-input.png) 是该轮 framebuffer 原图。图标／美术未改；这场只签整合世界登录后的 JEI，**不**签 `/reload`、真实方块突变、自然流动、第三方流体或 26.3 整屏像素等价。
