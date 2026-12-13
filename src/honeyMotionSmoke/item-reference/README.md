# Honey item motion: pinned 26.3 vs Forge 2859 / FFD 9963505

This is an opt-in fixture, not a normal client/server launcher. The reference runs the fixed RB 2.0.1-alpha.1 in Minecraft 26.3 + NeoForge 26.3.0.46-beta as an unpublished, non-dedicated `GameTestServer`. The port bench reuses the `62c2174` headless `WorldServer` fixture, loading Forge 14.23.5.2859 and FFD 1.7.0 (9963505), in both mapped and reobfuscated (SRG) form. Neither launcher runs a dedicated main, joins a game, publishes a world, or writes `eula.txt` or `server.properties`.

## Reproduce on Windows

PowerShell, Python 3.11+, JDK 25 for the reference, JDK 8 for Forge. Use a fresh external build/profile for each run. Assign `$val/gradle-home` to your **private copy** of the populated Forge cache (for example, copy the previous honey-motion cache into the empty private directory, excluding `*.lock` / `*.lck`). The baseline, verified FFD Maven input, and Forge installation are only inputs. Do not use the shared Gradle user home.

```powershell
$w = 'D:/codex/2026-12-01/qi-wa/work'
$repo = "$w/ffd17-honey-item-port-repo"
$val = "$w/ffd17-honey-item-validation"
$f = "$repo/src/honeyMotionSmoke"
python -B "$f/item-reference/run.py" --baseline "$w/agent-rb26-baseline" --java-home 'D:/java25' --work-root $val
```

The reference runner verifies the archived sources, runtime SHA-256s and the exploded mod against the pinned jar. It prints the scratch path, where `verified-results.json`, `launch.json`, `pinned-artifacts.json`, `profile/game.log` and `profile/honey-item-evidence.txt` reside.

Run `legacy` at the fixture-only commit (`62c2174` plus the fixture); use `parity` at the production commit. `honeyMotionExpected=parity` always refers to the pre-existing **current** patch, not the item patch.

```powershell
$mode = 'legacy'  # or 'parity' at the production commit
$out = "$val/forge-$mode-dev-new"
$release = "$val/forge-$mode-release-new"
$env:JAVA_HOME = 'C:/Program Files/Java/jdk1.8.0_202'
$env:GRADLE_USER_HOME = "$val/gradle-home"
$env:JAVA_OPTS = '-Xmx1400m'
$env:JAVA_TOOL_OPTIONS = '-Djava.awt.headless=true -Dnet.minecraftforge.gradle.test_certs=false -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'
Set-Location -LiteralPath $repo
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 '-Dorg.gradle.jvmargs=' --project-cache-dir "$val/project-cache" -I "$w/ffd-9963505-input/use-verified-ffd.init.gradle" -I "$f/run.init.gradle" "-PportWorkDir=$out" '-PhoneyMotionExpected=parity' "-PhoneyItemExpected=$mode" -x downloadAssets assemble verifyFfdMapping honeyMotionSrgProbeJar honeyMotionSmoke
$install = "$w/ffd17-honey-motion-validation/forge-release-input"
python -B "$f/run-release.py" --java "$env:JAVA_HOME/bin/java.exe" --forge-install $install --ffd-jar "$install/official-9963505.jar" --port-jar "$out/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar" --probe-jar "$out/build/honey-motion-probe/srg/rb-honey-motion-probe.jar" --scratch $release --expected parity --item-expected $mode
```

For a patch comparison: `python -B .../item-reference/compare.py --before <legacy honey-item-result.txt> --after <parity honey-item-result.txt> --other-after <parity mapped or SRG result> --reference <26.3 honey-item-evidence.txt>`. Both launchers also retain the original 36-current / 6-drop / 3-item Forge matrix. See [BASELINE.md](BASELINE.md) for the source trace and baseline, and [PARITY.md](PARITY.md) for the Forge patch and measured remaining differences.
