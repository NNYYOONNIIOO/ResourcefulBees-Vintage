# Beekeeper’s Resolve — headless SRG smoke

The coal smoke and this fixture call the same `ResolveHarvestChecks`: bulk shears win/miss, ordered tagged drops and exact world RNG state, scrape latch/queue NBT round-trip, null and no-effect harvests, and suppressed drops that still consume donor RNG. This fixture loads the registered hive and Resolve effect from the release JAR, with a real server player and no network channel. It does not start a normal server or client.

Append `-I src/resolveHarvestSmoke/build.init.gradle resolveHarvestSrgProbeJar` to the existing Java 8 release build, keeping the pinned FFD mirror and the same `-PportWorkDir`. This only adds the separate test JAR at `<portWorkDir>/build/resolve-harvest-probe/srg/rb-resolve-harvest-probe.jar`; it does not change any run task or the production JAR.

## R11 runner

From the repo, after R11 has produced the reobfuscated release and probe JARs:

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
python -B src/resolveHarvestSmoke/run-release.py `
    --java 'D:\java8\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --port-jar "$v\port-build\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
    --probe-jar "$v\port-build\build\resolve-harvest-probe\srg\rb-resolve-harvest-probe.jar" `
    --ffd-jar "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar" `
    --scratch "$v\run" --receipt-name resolve-harvest-ffd171-r11.json
```

Wait for the shared `run/rb-active-instance` slot to be free. The runner uses Sculk's cached stock server/Forge classpath and headless launch, checks the original FFD 1.7.1 file 9983436, and does not install or download anything. A successful run writes `passed: true` to `receipts/resolve-harvest-ffd171-r11.json` alongside the artifact hashes. The runner only discards a launched slot after the JVM exits and its receipt is published. Use a new receipt name for a rerun.

## R13 baseline release verification

The reobfuscated R13 baseline passed the live SRG check using the same probe JAR as R12. The receipt records `passed: true`, exit code `0` and confirmed JVM exit. The shared `run/rb-active-instance` slot was reclaimed after the run.

- `resolve-harvest-ffd171-r13.json` receipt SHA-256: `d66c1e70938d84339f849a1e111b0824c9d399d403c3d9dc9da1abbbc65380f4`
- R13 port JAR SHA-256: `90fee1f97b4fbe70a6c57cb015593d690ec26eed66bc6cfdac1c83d527fea17b`
- R12/R13 SRG probe JAR SHA-256: `818340cb9ebf69d6f5cd492155c7aec17c840756a9a68078d8bfad367e0486f9`
- `parallel-eight-ffd171-r13-baseline-build.log` SHA-256: `70b448aa3b96c73e098c9775a4b3f3481c2b5eaf94dfe2df6f7161acde0477a4`. `verifyFfdMapping build` completed successfully; the `:test` XML records **558 tests, 0 failures, 0 errors, 0 skipped**.

## R11 old-produced negative

Confirmed receipt: `D:\codex\2026-12-01\qi-wa\work\forge-validation\receipts\resolve-harvest-ffd171-r11-old-negative.json`. The R11 probe, not byte-identical to R12/R13, loaded the pre-Resolve port against the stock Forge 14.23.5.2859 server and pinned FFD 1.7.1 / CurseForge 9983436, then naturally failed the first Resolve win assertion with `Wrong number of Resolve drop entities (seed 6)`. The receipt records `passed: false`, exit code `1`, no EULA or `server.properties`, and `launch_attempted: true` / `child_exit_confirmed: true`; the shared runtime was discarded after the confirmed JVM exit. This is expected behavioral-negative evidence for the pre-Resolve output, not a runner or archive-preflight failure.

Recorded artifact hashes:

- pre-Resolve port: `81b72f47e31da895fdaa022b0babb9d5b3138ab1cfcfa7767ca227e2b83f7382`
- Resolve probe: `a1226b25d4aa9bdc22bd7d2b77c0262fdaf7e891fdc021203eb608abe0f8ef8b`
- FFD 9983436: `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`
- Forge universal: `bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d`
- Minecraft server: `fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e`
