# 蜂蜜棒棒的招募与端点编辑消息

固定 26.3 的招募和端点编辑提示是字面字符串。下表给出新增键、原英文和建议简中。全部是完整句子，无格式参数。起点、终点各有一句，语言文件可独立调整语序。

| 键 | en_us | zh_cn |
| --- | --- | --- |
| `items.resourcefulbees.honey_dipper.courier_unavailable` | Selected courier is unavailable or invalid. | 选中的信使蜂不可用或无效。 |
| `items.resourcefulbees.honey_dipper.courier_missing_ability` | This bee does not have the Courier ability. | 这只蜜蜂没有信使能力。 |
| `items.resourcefulbees.honey_dipper.courier_recruit_failed` | Courier recruitment failed. Check colony range and controller availability. | 招募信使蜂失败。请检查蜂群工作范围以及控制器是否可用。 |
| `items.resourcefulbees.honey_dipper.courier_already_member` | Courier already belongs to this colony. | 这只信使蜂已属于该蜂群。 |
| `items.resourcefulbees.honey_dipper.courier_transferred` | Courier transferred to the selected colony. | 信使蜂已转入选中的蜂群。 |
| `items.resourcefulbees.honey_dipper.courier_recruited` | Courier recruited into the selected colony. | 已招募信使蜂加入选中的蜂群。 |
| `items.resourcefulbees.honey_dipper.edit_requires_dipper` | Hold a Honey Dipper to edit route endpoints. | 请手持蜂蜜棒棒编辑路线端点。 |
| `items.resourcefulbees.honey_dipper.edit_source_selected` | Route edit selected. Click the new source with your Honey Dipper. | 已选中路线进行编辑。请用蜂蜜棒棒点击新的起点。 |
| `items.resourcefulbees.honey_dipper.edit_destination_selected` | Route edit selected. Click the new destination with your Honey Dipper. | 已选中路线进行编辑。请用蜂蜜棒棒点击新的终点。 |
| `items.resourcefulbees.honey_dipper.edit_route_missing` | The selected route no longer exists. | 选中的路线已不存在。 |
| `items.resourcefulbees.honey_dipper.edit_no_capability` | This block does not expose the route's resource capability. | 此方块未提供该路线所需的资源接口。 |
| `items.resourcefulbees.honey_dipper.edit_endpoint_rejected` | Unable to update the selected route endpoint. | 无法更新选中路线的端点。 |
| `items.resourcefulbees.honey_dipper.edit_endpoint_queued` | Route endpoint update queued successfully. | 路线端点更新已成功加入队列。 |
| `items.resourcefulbees.honey_dipper.edit_wrong_dimension` | The selected route belongs to another dimension. | 选中的路线位于另一个维度。 |
| `items.resourcefulbees.honey_dipper.edit_controller_invalid` | The selected colony controller is no longer valid. | 选中的蜂群控制器已失效。 |

复用现有 `items.resourcefulbees.honey_dipper.out_of_range`（`Endpoint is outside the colony operating radius.` / `该端点超出蜂群的工作范围。`）和 `items.resourcefulbees.honey_dipper.controller_unloaded`（`The selected colony controller is not loaded.` / `选中的蜂群控制器尚未加载。`）。`%s` 坐标和蜂名继续沿用原调用。

## 复验交接

沿用同一 Forge 共享槽及 R20 的 `colonyGuiSrgProbeJar`，用本轮匹配的生产 JAR 和探针 JAR。仓库已有构建参数与 `$runner`、`$inputs` 定义见 [现有运行入口](README.md)。由主窗口在语言进包后运行，回执名必须未使用：

```powershell
.\gradlew.bat @gradleArgs build colonyGuiSrgProbeJar
python -B $runner @inputs --language zh_cn --receipt-name colony-gui-dipper-chat-zh-cn-ffd171-r1.json
```

探针复用控制器的 Edit Source 点击。接着在集成服务器调用真实蜜棒右键入口：用相同的终点作起点，验证拒绝且保留选择；再用另一只箱子，验证成功入队且清空选择。客户端按顺序对三条实收系统聊天检查组件类型、键、空参数与本地化文本。回执应出现 `translated Dipper chat for source selection, rejection and queueing`。简中仍是 14 张截图；重开总览/类型窗可辅助检查聊天，不把字幕当作 OCR 门槛。

Java 8 已离线编译；未启动客户端或 Gradle。探针只自动覆盖起点选中、入队拒绝和成功这三条，不声称实机覆盖招募、终点选中或其它错误提示，也不代替物理鼠标在世界里点箱子。

## R24 简中客户端结果

Forge `14.23.5.2859` 与官方 FFD `1.7.1` 在 `1024×768` 验证了三条实际送达客户端的系统聊天。探针按顺序核对起点选中、端点被拒和成功入队的组件、翻译键和简中文本。端点被拒时仍可继续点选，入队后选择清除。控制器重新打开且四页回归通过。主窗复核全部 14 张截图，JVM 退出 `0` 并回收运行槽。[R24 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/colony-dipper-zh-cn-ffd171-r24.json)

回执 SHA-256 `bd7ce6a8db3b7d13ccf593b714bcdd9027e837a2765873b808e2d96992f8a913`。构建使用生产 JAR `238eddce670deb7d66265383f41dc33ef7da6f942c3c7171ade8c2def78a991f` 与 SRG 探针 `d17bab55fe95ebd84b4ec26c4f0252d126a773210f6561974b34518fe782237c`。
