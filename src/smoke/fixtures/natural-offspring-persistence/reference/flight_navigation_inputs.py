"""Source pins shared by the 26.3 bee navigation and travel fixtures."""

from pathlib import Path

from flight_reference_runtime import BUNDLE, INNER, require, run_reference, sha

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[4]
JAVA_ROOT = 'src/main/java/com/teamresourceful/resourcefulbees/common/'
PINNED_SOURCES = {
    JAVA_ROOT + 'entities/pathfinding/BeePathNavigation.java': '91a42518e2d90004dd55f6f636e2e074ae41381a19a87f7015c4b98ff9663681',
    JAVA_ROOT + 'entities/pathfinding/BeeNodeEvaluator.java': '2485a2f4e50efc4dbf7a4db99be51a9c1df7a9b1206996689c4347e736534896',
    JAVA_ROOT + 'lib/util/LevelUtils.java': '2e4b308df435daca41de4ca02815dc67693f6dad1c5bb377ccf9c8b2382516b1',
    JAVA_ROOT + 'setup/data/beedata/CombatData.java': '8a22f0a3ec321e78ba676e004256076fed6a22a93e92797ee0d9eed6dba230c9',
    'src/main/resources/data/resourcefulbees/defaults/default_bees/Diamond.json':
        'f9e03f916427da5df0d812be86efc8aaee5c2e66486eaae7b1002a060788fbd4',
}
ANNOTATIONS_SHA256 = 'ebc7aec252ed0c7d2d04c039d7f00e69f7b86b1f493c741d67b3ef31b986b054'
POLLINATION_SOURCES = {
    JAVA_ROOT + 'entities/goals/ModBeePollinateGoal.java': 'd67c0724abda3b5886616565b76ccd93126d383bc3e2022cc046a4825eaf5268',
    'src/main/resources/data/resourcefulbees/defaults/default_bees/Coal.json':
        '0c440ffbb0a10b41a94b3b7431a082edeb2bc894dd6f1794bf4b96f76b83ef2f',
}
DIPPER_SOURCES = {
    JAVA_ROOT + 'items/HoneyDipperItem.java': '97919ee0c66cf204e7221f8a6d955c15dac338b3584ff10e7a3747640f60bd62',
    JAVA_ROOT + 'entities/entity/ResourcefulBee.java': '574777e8a64b9fb450c2d55059b26b4e7fa305c3d80fa406a0bd1f02e52dda76',
}
WANDER_SOURCES = {
    JAVA_ROOT + 'entities/goals/BeeWanderGoal.java': '4610c2a6f87e0894ff3fdda6a6fac1c4376705b31d54bd4451b23af65053b420',
    JAVA_ROOT + 'lib/util/MathUtils.java': 'ad48456e5b78d551773a084ff42ce704ae6f9248bb62d8f02d051d2dc4e42d21',
    JAVA_ROOT + 'lib/util/RandomPositionGenerator.java': 'e11f3f03e0d3f4e08ab72180b199032e35e375fcda96aa6d71f4596488045689',
}
WANDER_ACCESS = {
    'src/main/resources/META-INF/accesstransformer.cfg': '204976e4a20767d82e6164d8aadb02439ce9f20e0556bb696d5724c5ac36b3a9',
}


def run_navigation_reference(program, donor, annotations, java, bundle, scratch, *, tsv=''):
    donor, annotations, scratch = (p.resolve(strict=True) for p in (donor, annotations, scratch))
    require(not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch), 'Use an external scratch directory')
    dipper = program in {'BlockRetargetReference.java', 'EntityFlowerReference.java'}
    wander = program == 'WanderSelectionReference.java'
    shared_probe = {'WanderArrivalReference.java': 'wander/WanderArrival.java',
                    'FlightHeightReference.java': 'flight/FlightHeight.java',
                    'PollinationStartReference.java': 'pollination/PollinationStartTrace.java',
                    'PollinationReplayReference.java': 'pollination/PollinationReplayTrace.java'}.get(program)
    save_flower = program == 'EntityFlowerSaveReference.java'
    pollination = dipper or save_flower or program in {'PollinationApproachReference.java', 'PollinationClockReference.java',
                                                      'PollinationStartReference.java', 'PollinationReplayReference.java'}
    water = program == 'BeeWaterTravelReference.java'
    pins = (PINNED_SOURCES | POLLINATION_SOURCES) if pollination else PINNED_SOURCES
    water_pins = {
        **{name: digest for name, digest in POLLINATION_SOURCES.items() if name.endswith('/Coal.json')},
        **{name: digest for name, digest in DIPPER_SOURCES.items() if name.endswith('/ResourcefulBee.java')},
        JAVA_ROOT + 'entities/entity/CustomBeeEntity.java': '310014066aaad92511de49811c8c05a9bd6b74809b5f2a10572588713465ef4a',
    } if water else {}
    pins = pins | water_pins
    if dipper:
        pins = pins | DIPPER_SOURCES
    elif pollination:
        pins = pins | {name: digest for name, digest in DIPPER_SOURCES.items() if name.endswith('/ResourcefulBee.java')}
    if pollination or wander:
        pins = pins | WANDER_ACCESS
    if wander:
        pins = pins | WANDER_SOURCES
    actual_pins = {name: sha(donor / name) for name in pins}
    require(actual_pins == pins, 'Expected the pinned Resourceful Bees 26.3 source inputs')
    require(sha(annotations) == ANNOTATIONS_SHA256, 'Expected JetBrains annotations 26.1.0')
    program = HERE / program
    support = (HERE / 'FlightNavigationReference.java', HERE / 'LevelUtils.java')
    fixture = HERE.parent / 'java/com/teamresourceful/resourcefulbees/smoke/offspringpersistence'
    if program.name == 'BeeWaterTravelReference.java':
        support += (HERE / 'FlightTravelReference.java', fixture / 'BeeWaterTravelTrace.java')
    if program.name == 'FlightClockReference.java':
        support += (HERE / 'FlightTravelReference.java', fixture / 'FlightClockScenarios.java')
    if pollination:
        adapters = ('BeeConfig', 'GeneralConfig', 'BeeEntityAccessor', 'BeeInvoker', 'ResourcefulBee')
        support += (HERE / 'FlightTravelReference.java', *(HERE / 'pollination' / (name + '.java') for name in adapters))
        if program.name == 'PollinationClockReference.java':
            support += (fixture / 'PollinationClockTrace.java',)
        if program.name == 'BlockRetargetReference.java':
            support += (REPO / 'src/manualModeSmoke/shared/com/teamresourceful/resourcefulbees/smoke/retarget/BlockRetargetTrace.java',)
    preparer = HERE / 'PollinationReferenceAccess.java' if pollination else None
    if wander:
        preparer = HERE / 'WanderReferenceAccess.java'
        support += (HERE / 'FlightTravelReference.java', HERE / 'wander/UtilityClassException.java',
                    REPO / 'src/manualModeSmoke/shared/com/teamresourceful/resourcefulbees/smoke/wander/WanderSelection.java')
    if shared_probe:
        if not pollination:
            support += (HERE / 'FlightTravelReference.java',)
        support += (REPO / 'src/manualModeSmoke/shared/com/teamresourceful/resourcefulbees/smoke' / shared_probe,)
    sources = tuple(donor / name for name in pins if '/pathfinding/' in name or '/entities/goals/' in name or name in WANDER_SOURCES)
    lines, log_hash = run_reference(bundle.resolve(strict=True), java.resolve(strict=True), program, tsv, scratch,
                                    extra_sources=(*support, *sources), extra_jars=(annotations,), prepare_classes=preparer)
    return lines, {
        'version': '2.0.1-alpha.1', 'bundle_sha256': BUNDLE, 'inner_sha256': INNER,
        'compiled_donor_sha256': {p.name: actual_pins[p.relative_to(donor).as_posix()] for p in sources},
        **({'item_contract_sha256': DIPPER_SOURCES} if dipper else {}),
        **({'resourceful_bee_save_contract_sha256': {name: digest for name, digest in actual_pins.items()
                                                    if name.endswith('/ResourcefulBee.java')}} if save_flower else {}),
        **({'access_config_sha256': WANDER_ACCESS} if pollination or wander else {}),
        **({'water_inheritance_sha256': water_pins} if water else {}),
        'probe_sha256': {p.name: sha(p) for p in (program, *support, *((preparer,) if preparer else ()))}, 'log_sha256': log_hash,
        'fluid_adapter': 'Built-in vanilla water/lava only; no modded-block or NeoForge fluid-hook coverage',
    }
