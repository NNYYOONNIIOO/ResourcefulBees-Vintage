# Water travel comparison CLI

The historical `--forge RECEIPT` (repeatable) command still reports differences
without treating them as failures. To gate a final Forge result, replace those
arguments with `--strict --baseline RECEIPT --candidate RECEIPT`. Select two
completed, distinct Forge runs and a saved `--reference`; strict mode is offline
and does not accept `--forge` or live capture arguments.

From the port root, replay the stored R0 (baseline) and R8 (candidate):

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$ref = 'src/smoke/fixtures/natural-offspring-persistence/reference'
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$report = Join-Path $env:TEMP "coal-water-strict-$([guid]::NewGuid()).json"
python -B "$ref/compare-bee-water-travel.py" --bundle "$v/inputs/minecraft-server-26.3.jar" --ffd-jar $ffd `
  --reference "$v/receipts/coal-water-comparison-eight-r0.json" --strict `
  --baseline "$v/receipts/coal-water-ffd171-eight-r0.json" `
  --candidate "$v/receipts/coal-water-ffd171-eight-r8.json" --report $report
```

Strict mode requires all **10 RB trials** in the candidate to match the 26.3
comparison fields, and all **60 native FFD rows** to match the Forge baseline
(not 26.3). Position and FFD geometric `sourceDepth` use absolute `1e-6`;
`incoming`, `velocity` and `jumpDelta` use absolute `1e-7`. Flags are exact,
and Forge `nativeDepth` must be present and null. The baseline must exercise
the fixture's water boundaries. Non-finite, missing or malformed rows are
input errors. R0 → R8 passes; the largest FFD position
delta in those receipts is about `1.07e-14` blocks.

Exit **0** means accepted. Exit **1** means not accepted; the fresh report
still includes `strict_acceptance`, both receipt hashes, RB first differences,
and the changed FFD rows and fields. Exit **2** signals invalid inputs, usage
or output errors. The script never overwrites a report.

Run the targeted offline tests with `python -B "$ref/test_compare_bee_water_travel.py" -v`.
