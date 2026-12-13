# R75 A 控制包的离线重建记录

## 适用输入和限制

`control.py` 从当前仓库 Git 对象库读取指定的冻结源码快照，只反向应用 `f502997bdbd77b62b340cb32d12ad0754aa171ff` 的两个文件补丁。它要求补丁提交是快照祖先，并检查这两个源文件从补丁提交到冻结快照没有后续变化。它不 checkout、不改工作树源码，不调用 Gradle，也不触碰游戏运行槽。

输入固定为：

- 默认旧冻结 B：源码 `9e993d5a88cf9d477dbf7765038083378544206a`，原路径 `work/forge-validation/port-build/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar`，SHA-256 `18db036e077713ee31a8752434552eb44c618c15c6b1a82a71fd7a4a66b326b7`。若存在唯一旧归档 `work/forge-validation/tmp/r75-beekeeper-control/resourcefulbees-r75-frozen-b-srg.jar`，默认优先使用它，但仍严格验证同一 SHA。
- 编译和运行均固定官方原版 FFD 1.7.1 / Curse 文件 9983436：`work/forge-validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar`，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。FFD 不被重打包或修改。
- 缓存 MCP→SRG 映射：`work/forge-validation/port-build/build/createMcpToSrg/output.tsrg`，SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3`。
- JDK `1.8.0_202` 和现有 Gradle/Forge 缓存（Forge 2859 mapped API、SpecialSource 1.8.3、Minecraft 1.12.2 server classpath、JSR-305）。脚本记录每个缓存输入的字节 SHA。

脚本仅在 `work/forge-validation/tmp/r75-beekeeper-control/<label>/` 生成文件，默认标签 `a01`，目录必须之前不存在；所有 JVM、javac 和 Git 子进程的 home/temp 路径也限定在这棵树中。它只读 B、缓存和 Git 对象，不占用 `rb-active-instance`。等目标 B 构建结束并冻结后再调用；之后不要覆盖它，直到 A/B 比对完成。

```powershell
python -B "$repo\src\r75BeekeeperRestockSmoke\control.py" `
  --jdk 'C:\Program Files\Java\jdk1.8.0_202' --gradle-home "$env:USERPROFILE\.gradle" --label legacy-a04
```

### 用新冻结 B 生成同底 A

三项 pin 一起给出：`--b-jar`、`--b-sha256`、`--snapshot`。JAR 必须是指定的构建 `port-build/build/libs` 或控制根 `tmp/r75-beekeeper-control` 的直接子文件，使用绝对路径，不接受重定向或其他运行目录。SHA-256 为 64 个十六进制字符；源码 pin 为本仓库完整 40 字符 Git commit SHA，不接受分支名或缩写。它必须是生成 B 时记录的源码快照；两类编译校准不替代整包的构建来源记录。

```powershell
# $frozenB、$frozenBSha256、$frozenBCommit 取自主窗已完成的构建冻结记录。
python -B "$repo\src\r75BeekeeperRestockSmoke\control.py" `
  --jdk 'C:\Program Files\Java\jdk1.8.0_202' --gradle-home "$env:USERPROFILE\.gradle" `
  --label new-b-a01 --b-jar "$frozenB" --b-sha256 "$frozenBSha256" --snapshot "$frozenBCommit"
```

新 B 不需要另复制一份；helper 读取原件，且不会复制或重打包整份 B。若保留旧证据，只需上述一份旧 B 归档。A 必须从对应 B 重新生成，不能把旧 A 混配给新 B。只更换所列两个 hook 类，所以新 B 的 GUI 修复与其他类和数据会原样进入新 A；FFD 和映射 pin 不可覆盖。

A 成品：`work/forge-validation/tmp/r75-beekeeper-control/<label>/resourcefulbees-r75-beekeeper-control-a-srg.jar`。`proof.json` 记录选定的 B 路径、源码提交、固定输入与 A/B SHA、反向补丁 SHA、两类 SHA、成员校验和缓存依赖 SHA；`A-*.javap.txt` / `B-*.javap.txt` 保存 SRG 反汇编。全尺寸 A 只有一份磁盘内容，临时验证名和发布名为硬链接。输出拒绝覆盖，重跑用未占用的新标签。

## 重建和逐字节边界

1. 从所选 Git 快照取两个 B 源文件，要求与 `f502997b` 对应源字节相同，不读取当前工作树源码。
2. 用 Java 8 `javac -g -encoding UTF-8 -source 8 -target 8 -proc:none -implicit:none`，以及缓存 Forge 2859 映射 API、未映射 FFD 9983436、冻结 B 和缓存编译依赖，只编译显式的两个生产源文件。再用缓存 SpecialSource 1.8.3 和上述固定映射生成 SRG 类。
3. 先重编译和映射 B：两类 `.class` 必须分别逐字节等于实际冻结 B JAR 内类，且 B 整包 SHA 仍匹配，才生成 A 源副本。对 A 源副本应用逆向补丁并逐文件与 `f502997b^` 比较，再重编译、映射并替换 B 的同名 ZIP 成员。
4. ZIP writer 保留其余每条本地记录原始字节，保持原成员次序和元数据，只为两个 class 重压缩并更新各自 CRC/尺寸及 Central Directory 偏移；无旁路成员、额外文件或全 JAR 解压重写。随后独立读取新 ZIP，校验全部 CRC、成员清单，以及每个非目标成员的解压数据和本地记录原字节相同（旧冻结 B 有 2,813 个成员，新 B 按自身清单校验），并校验两个目标 class 的 Java 8 版本及 marker。
5. `check.py` 的离线 `hook_delta` 函数另从原始 ZIP 按成员解压并校验改变集合严格等于 `BeekeeperHarvestGoal.class` 与 `FfdBeekeeperWork.class`。SRG `javap -p -c -v` 证据表明 A 的安装路径没有 `resetWorkCheckOnLoad` 调用、A 工作类没有该重置方法或 `lastWorkCheck` 常量；B 有对应调用及 NBT 删除指令。A 两类仍包含原有 native SRG 调用，主版本为 52。

## 实测产物（2026-12-09）

首轮 `a01` 已完成；`a02` 和 `a03` 独立复跑得到相同成品 SHA-256。`a01/proof.json` 是首轮完整输入及字节证据。A SHA-256：`c9b226f661d1ff7cade45357d5312b7746998593daea724464218f27b520e3bd`。B 生产 JAR、官方 FFD 及映射输入在检查后仍与固定哈希相同。此控制 JAR 不代表游戏结果；主窗应先确认 B 的真实 JVM 已退出并释放唯一槽，再串行用 A 启动 runner。R75 runner 对 A 还要求真实读档后在保存的 `lastWorkCheck + 300` 边界前没有原生工作，并在边界处之后观察正控补货。
