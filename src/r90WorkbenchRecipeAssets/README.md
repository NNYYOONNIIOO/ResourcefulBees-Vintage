# R90 普通工作台配方资产校验

`verify.py` 用冻结的 R89 JAR 和固定 26.3 Resourceful Bees JAR（均校验 SHA-256）逐一核对 `assets/resourcefulbees/recipes/`。15 条已有配方只允许按固定上游槽位替换 16 个原料定义，必须保留配方 ID、图案、产物和条件；其余 99 条配方必须与 R89 字节一致。原料标签成员及未证投影见 [R90 基线审计](../../docs/R90_WORKBENCH_BASELINES.md)。

固定 JAR 同时包含 `data/resourcefulbees/recipe/crafting/centrifuge_crank.json` 和 `data/resourcefulbees/recipe/centrifuge_crank.json`。前者由普通 `minecraft:crafting_shaped` 读取，无 NeoForge 条件或其他附加字段；用 `c:ingots/iron` 和 `c:rods/wooden`，图案为 `["S S", " I ", "S S"]`，产出一个 `resourcefulbees:centrifuge_crank`。校验要求它独立存在，且不能改动后者。

## 本地 PowerShell 复现

```powershell
$root = 'D:/codex/2026-12-01/qi-wa'
$repo = "$root/outputs/ResourcefulBees-1.12.2"
$fv = "$root/work/forge-validation"
$scripts = "$repo/src/r90WorkbenchRecipeAssets"
$r89 = "$root/outputs/ResourcefulBees-Vintage-Forge-1.12.2-r89.jar"
$donor = "$fv/colony-controller-ui/source-rebuild-26.3/build/libs/resourcefulbees-2.0.1-alpha.1.jar"
$scratch = "$fv/tmp/r90-workbench-recipe-assets/repro-$([Guid]::NewGuid().ToString('N'))"
$java = 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'
$dist = Get-ChildItem -LiteralPath "$env:USERPROFILE/.gradle/wrapper/dists/gradle-4.9-bin" -Directory |
    Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'gradle-4.9/lib') } |
    Select-Object -First 1 -ExpandProperty FullName
if (!$dist) { throw 'Cached Gradle 4.9 library directory missing' }
$lib = Join-Path $dist 'gradle-4.9/lib'
New-Item -ItemType Directory -Path "$scratch/tmp", "$scratch/home" -Force | Out-Null
$oldTemp, $oldTmp = $env:TEMP, $env:TMP
$env:TEMP = $env:TMP = "$scratch/tmp"
try {
    & $java '-Xmx512m' "-Djava.io.tmpdir=$env:TEMP" "-Duser.home=$scratch/home" `
        -cp "$lib/*" groovy.ui.GroovyMain "$scripts/replay.groovy" $repo $scratch
    if ($LASTEXITCODE -ne 0) { throw 'Asset replay failed' }
    python -B "$scripts/verify.py" "$scratch/projection" $r89 $donor
    if ($LASTEXITCODE -ne 0) { throw 'R90 asset check failed' }
} finally {
    $env:TEMP, $env:TMP = $oldTemp, $oldTmp
}
```

预期：复放 22 个生成闭包，验证 115 条配方。把 `verify.py` 的第一个参数替换为 R90 发布 JAR 可直接校验打包结果；替换为 `$r89` 则应以非零状态报告 15 条未迁移旧配方及 1 条缺失的曲柄配方。

这里只用缓存中的 Groovy/Ant/Gradle API 类执行生产转换闭包，不启动 Gradle 或游戏，也不改 Forge 或 FFD。通过表示配方资源正确，不等于已验证运行时注册、标签重载或 JEI 显示。
