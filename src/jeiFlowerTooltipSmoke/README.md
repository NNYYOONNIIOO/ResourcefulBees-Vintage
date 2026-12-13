# R60 stock JEI：四蜂授粉蜂花简中悬停

只补[四蜂既有交叉证据](../../docs/POLLINATION_FOUR_BEES_ZH_CN_EVIDENCE.md)缺的一场、四页、五次真实物品悬停。使用固定 R60、Forge 14.23.5.2859、Java 8u202、官方 FFD 1.7.1 / 9983436 和 JEI 4.16.1.1013。旧说明、生产、语言、旧探针均未改。**主窗 stock 实机和冷回放已通过，见末节。**

## 主窗：唯一槽运行及 cold replay

在无其它验证 JVM、只由主窗持有运行权时执行。现有私有桌面 helper 和 `{run}/rb-active-instance` 单槽复用；没有自建第二实例，也不下载或调用 Gradle。

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$cache = "$env:USERPROFILE/.gradle"
$jei = "$cache/caches/modules-2/files-2.1/mezz.jei/jei_1.12.2/4.16.1.1013/91767806d0329ef91b9277142a359b078c57e92d/jei_1.12.2-4.16.1.1013.jar"
$runner = "$repo/src/jeiFlowerTooltipSmoke/run-release.py"
$probe = "$v/tmp/jei-flower-tooltip-r60-srg/rb-jei-flower-tooltip-probe.jar"
$probeSha = '2d5bda593320e5cf72757fe75cfab9ed1135d308319bd210cf3b639006450068'
$pin = @('--java', "$jdk/bin/java.exe", '--gradle-home', $cache, '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/farmers-future-delight-9983436.download", '--jei-jar', $jei,
    '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r60-48e333dd.jar", '--probe-jar', $probe,
    '--expected-probe-sha256', $probeSha)
$receipt = 'jei-flower-tooltip-ffd171-r60.json'
python -B $runner check @pin
# 只有上一条退出 0 且槽空闲时再执行：
python -B $runner run @pin --scratch "$v/run" --receipt-name $receipt
# 完全冷读；不载入 Java、JAR、Gradle 缓存或实际槽：
python -B $runner replay --receipt "$v/receipts/$receipt" --expected-probe-sha256 $probeSha
```

`check` 只读输入和缓存，不抢槽，不执行 Java。R60 正式包 SHA-256 `48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c`；FFD SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`；JEI `52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685`；Forge 安装器 `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76`。预检对比包内简中标题、四蜂有词条、FFD 两个模型及译名，以及 stock 简中资产。运行只在租约内放 JAR/解包 natives 和生成新世界，不放测试标签或数据包。启动或运行失败时保存诊断；有私有子 JVM 退出见证并发布回执才回收已启动的槽，退出不明则保留槽。

`replay` 要求成功回执、同一五个输入指纹、精确槽位和数量契约和私有桌面 PID/退出 **0**；从同名 `-evidence` 目录重算 `observations.json`、`jei-flower-tooltip-result.txt`、`desktop.txt`、`client.log` 的 SHA-256，再独立重算结果。缺文件、任一散列变化、仅 JVM 退出 0 而无 `CAPTURED`、缺 page/hover、汇总与原始值不一致均失败。失败后新跑用新的 `--receipt-name`，不要覆盖已有回执。此侧车不产 PNG。

## 验收边界

等待正式客户端登录资源快照；从 Forge 实体注册表和 JEI 实体 ingredient 注册表取蜂的原生身份。按 `JeiWorldProbe.showFocusedCategory` 的路径开 `GuiInventory`、`show(INPUT focus)`、保留焦点切分类。在当前已绘制的 `resourcefulbees:bee_pollination_flowers` 里读取 `RecipesGui` 真实标题「授粉蜂花」，核对上方实体组槽 0 / 下方物品组槽 0。物品的 JEI 矩形为 `(40,54,18,18)`，一像素 padding 后的绘制原点 `(41,55)`；实体为 `(41,10,16,16)`。

| 焦点（`resourcefulbees:`） | 下方物品槽完整候选 | 实际悬停首行，顺序固定 |
| --- | --- | --- |
| `red_mushroom_bee` | `farmers_future_delight:crimson_nylium@0`、`farmers_future_delight:warped_nylium@0`、`minecraft:dirt@2`、`minecraft:mycelium@0` | `mycelium@0` 菌丝 → `dirt@2` 灰化土 |
| `crimson_fungus_bee` | 同上四项 | `crimson_nylium@0` 绯红菌岩 |
| `warped_fungus_bee` | 同上四项 | `warped_nylium@0` 诡异菌岩 |
| `nether_quartz_bee` | 仅 `minecraft:quartz_block@0` | `quartz_block@0` 石英块 |

这是 13 个蜂—栈关联、5 条有效悬停。按 R58 的 `DrawScreenEvent.Pre/Post` ＋ Forge `RenderTooltipEvent.PostText` 同帧路径，只在目标正常轮播到绘制位置时移动游戏光标，核对现场 `getDisplayedIngredient()`、鼠标命中的真实槽/栈和事件栈，三者精确一致才记录。不会调用 `getTooltip`、替换 JEI 栈、冻结轮播或模拟翻译。保留全部实际提示行，只验去格式码的首行；槽组、候选 ID/meta、事件与简中首行分别报错。

FFD 锁定原包的 `BlockNetherNylium` 构造函数用 `warped` 布尔值选 **两个独立的注册路径**；`FFDBlocks` 分别建实例，`FFDItems` 分别经 `blockItem` 产生物品，R60 的花源投影按旧版子类型规则生成栈。没有接受 `minecraft:*_nylium`、混用一 ID 的另一个 meta、屏障占位或其它泥土/石英变体。「普通石英块」是旧交接描述的变体；实际 1.12.2 `tile.quartzBlock.default.name` 是「石英块」（stock `zh_cn.lang` SHA-1 `3622414e677312c3ccd9c02cefd8e9d1d973a991`），不误判成缺翻译。

不重复旧 14 路授粉行为，不做英文、不测育种、离心机或曲柄。不验 AI 采粉、产蜜、纹理的像素外观或任意世界的标签覆盖。真实运行仅签所列固定包的默认花源界面和 tooltip。

## 离线重建与控制

```powershell
python -B "$repo/src/jeiFlowerTooltipSmoke/test_run_release.py" -v
python -B "$repo/src/jeiFlowerTooltipSmoke/build-probe.py" --java-home $jdk --gradle-home $cache `
    --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --out-dir "$v/tmp/jei-flower-tooltip-r60-rebuild"
```

复用 R58 的 Java 环境隔离、确定性归档和 stock/单槽 helper。R58 启动模板的写夹具数据包和语言切换没有沿用。编译只读既有 snapshot 缓存，Java 8u202 `javac` + SpecialSource 1.8.3 `--live`；映射 SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3`。只在验证根 `tmp` 下使用新子目录，无系统 TEMP；重复构建另给新目录。离线通过 11 项契约及固定包预检，同一源的未重映射 MCP 包即使给出其正确哈希也被拒绝；这些不算运行证据。

## 主窗实测和冷回放

同一简中 stock 客户端中，四个真实 RecipeLayout 都匹配「授粉蜂花」；下方物品槽成员精确共 13 个蜂—栈关联。实际 Forge tooltip 五次分别为「菌丝」「灰化土」「绯红菌岩」「诡异菌岩」「石英块」。配方分类、实体焦点、现场物品槽轮播、鼠标命中栈、Forge 事件栈一致。与先前 1.7.0 的自然采蜜回路、同旧版的 JEI 反查、R60 成品内有中文资源分别记录，不互相替代。

[实机回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/jei-flower-tooltip-ffd171-r60.json) SHA-256 `dc7e20735396ad7443463d51575b3c3a9a71daa1731b623ef30965becf8c74b0`；确证私有 JVM 退出 `0`，同一槽回收，从原始观察、原始退出证据和整份日志冷回放通过。11 项合同独立复跑通过。这里不签花源贴图像素或四种蜂在 1.7.1 的整段 AI 航迹。
