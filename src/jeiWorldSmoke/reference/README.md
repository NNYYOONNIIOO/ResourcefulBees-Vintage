# Resourceful Bees 26.3: flower selector reference

This probe records the 30 shipped Resourceful Bees definitions' block and
entity selectors in the fixed 26.3 / `2.0.1-alpha.1` runtime. It queries the
live registries and mod predicates rather than reading the bee JSON alone.
It does not test or backport vanilla plant behavior. The Forge JEI smoke
compares only members available in 1.12.2 or FFD `9963505`, and checks that
unsupported Minecraft plants were not added to the port.

## Reproduce on Windows

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
python -B src/jeiWorldSmoke/reference/run.py `
  --baseline "$work/agent-rb26-baseline" --harness "$work/rb26-can-hydrate-cane-reference" `
  --java-home 'D:/java25' --work-root $work
```

The command uses the audited Git object `e273b930a624ee33425b8b201236b15ae3f3ebae`
for the scratch-only GameTest bootstrap, validates the pinned baseline and
requires an exact match to [flower-domains.tsv](flower-domains.tsv). It does
not open an existing save, run a standard server, or create an EULA file.
