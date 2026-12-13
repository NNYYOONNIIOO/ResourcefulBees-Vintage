"""Match block/hive and native bee controls to the exact candidate of a manual-mode comparison."""

import json
import re

from flight_reference_runtime import require, sha


def regression_row(path):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and not receipt.get('entity_flower') and not receipt.get('entity_flower_save')
            and receipt['child_exit_confirmed']
            and receipt['jvm_exit'] == 0 and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected the regular manual-mode suite')
    checks = receipt['checks']
    require('native FFD autonomous block flower scan remains functional' in checks
            and 'Dipper block and hive addresses survive entity NBT round-trip' in checks,
            'Missing native or block/hive regression controls')

    def tick(label):
        rows = [re.fullmatch(re.escape(label) + r' \(tick (\d+)\)', step) for step in checks if step.startswith(label)]
        require(len(rows) == 1 and rows[0], f'Missing journey event: {label}')
        return int(rows[0][1])

    retarget = tick('world-ticked active block visit stops when the Dipper replaces its order')
    nectar = tick('world-ticked replacement visit earns nectar at the ordered block')
    hive = tick('world-ticked bee carries nectar into the Dipper-assigned RB nest')
    require(0 < retarget < nectar < hive, 'Wrong order of journey events')
    return dict(mode=receipt['phase'], ffd=receipt['ffd_version'], artifacts=receipt['artifacts'],
                receipt_sha256=sha(path), checks=len(checks), retarget_tick=retarget, nectar_tick=nectar, hive_tick=hive)


def matched_block_and_hive_regressions(candidates, paths):
    regressions = [regression_row(path) for path in paths]

    def artifact_key(row):
        return row['mode'], row['ffd'], *(row['artifacts'][key] for key in ('port', 'probe', 'ffd'))

    require(len(candidates) == len(regressions)
            and {artifact_key(r) for r in regressions} == {artifact_key(r) for r in candidates},
            'Expected one regular regression for each exact candidate build and configuration')
    return regressions
