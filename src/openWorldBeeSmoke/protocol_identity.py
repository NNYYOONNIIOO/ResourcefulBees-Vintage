"""Pre-registered Plains natural-nest inputs shared by the two independent probes."""
from hashlib import sha256
from pathlib import Path

PROTOCOL = Path(__file__).resolve().with_name('protocol.json')
PILOT_SEED = 1313166164
PILOT_SHA256 = '597621378f9ddf9f038525973e5654708912db5e8dadadae6a25844bb5085f01'
# Fixed before scouting either extra seed. Never rewrite the pilot or reserialize it.
PROTOCOL_PINS = {
    PILOT_SEED: PILOT_SHA256,
    0: '339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f',
    -7046029254386353131: '73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba',
}
SEED_MARKER = b'  "world_seed": 1313166164,'


def protocol_pin(seed):
    if type(seed) is not int or seed not in PROTOCOL_PINS:
        raise ValueError('not a pre-registered Plains natural-nest world seed')
    return PROTOCOL_PINS[seed]


def seed_for_pin(pin):
    for seed, expected in PROTOCOL_PINS.items():
        if pin == expected:
            return seed
    raise ValueError('not a pre-registered Plains natural-nest protocol SHA-256')


def protocol_bytes(seed=PILOT_SEED):
    pin = protocol_pin(seed)
    raw = PROTOCOL.read_bytes()
    if sha256(raw).hexdigest() != PILOT_SHA256 or raw.count(SEED_MARKER) != 1:
        raise ValueError('frozen Plains pilot protocol bytes changed')
    derived = raw.replace(SEED_MARKER, f'  "world_seed": {seed},'.encode('ascii'), 1)
    if sha256(derived).hexdigest() != pin:
        raise ValueError('derived Plains protocol does not match pre-registered SHA-256')
    return derived
