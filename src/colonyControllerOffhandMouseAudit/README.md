# 蜂群控制器升级页：鼠标侧键换副手

固定 26.3 `ColonyControllerScreen` 继承原生 `AbstractContainerScreen` 的鼠标快捷栏检查：控件未消费且非主／次键、非选取方块的鼠标按键，可在空光标悬停槽送出 `SWAP` 按钮 40。Forge 2859 允许把「交换主副手」绑定 `button - 100`，但鼠标调用 `mouseClicked`，不是已有桥接的 `keyTyped`；旧代码在控制器升级页按 Mouse 4 没有发送交换。

修复只在升级页、无现有库存手势时检查额外鼠标键。命中按本次点击坐标、按原生槽边界计算；优先保留选取方块、弹窗、页签、左右键和修饰键。命中后仍经旧副手桥验证空光标、当前窗、槽位和玩家；只送一次原始 `windowClick`，不变更容器及包格式。键盘路径继续以渲染的悬停项为准。

## 主窗离线红绿

```powershell
& 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/colonyControllerOffhandMouseAudit/verify.ps1'
```

以 JDK 8u202 和现有 Forge 2859／官版 FFD 1.7.1 映射开发类编译固定旧 GUI blob、当前生产源及同一个测试。runner 复用验证根已有 mapped classpath 清单，只允许在固定的 `tmp/controller-offhand-audit` 写出一份小型编译／日志目录；离开此专项后可以手动清此派生目录，非游戏实例。不初始化实际 LWJGL 窗口或游戏。旧版仅正例失败（0 次调用）；当前 5/5，同一实际坐标送一次 `windowClick(73, 30, 40, SWAP, player)`，即使上一帧的悬停是另一槽。其余覆盖其他页签／按键／空区、持栈、配置冲突、手势及原键盘路径。主窗已复跑，未验真人侧键、整合服网络／实际槽位状态或逐像素 GUI；不把过往键盘交换回执用于本项。
