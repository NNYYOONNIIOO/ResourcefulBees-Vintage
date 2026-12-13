"""A single, exclusively owned runtime slot shared by the validation probes."""

from contextlib import contextmanager
import os
from pathlib import Path
import shutil
import stat


SLOT = 'rb-active-instance'
LEGACY_PATTERNS = ('rb-offspring-*', 'rb-minecraft-*')


def receipt_directory(scratch, requested):
    """Keep durable results in a sibling so scratch is only used during a run."""
    directory = (scratch.with_name('receipts') if requested is None else requested).resolve()
    if directory == scratch or directory.parent != scratch.parent:
        raise ValueError('Receipt directory must be a separate sibling of --scratch')
    if any((parent / '.git').exists() for parent in (directory, *directory.parents)):
        raise ValueError('Receipt directory must be outside the checkout')
    return directory


def _busy(path):
    return FileExistsError(f'Validation instance already exists: {path}. '
                           'Wait for it to exit, then check any retained diagnostics before clearing it.')


def reserve_runtime(scratch):
    scratch = scratch.resolve(strict=True)
    for pattern in LEGACY_PATTERNS:
        for previous in scratch.glob(pattern):
            if previous.is_dir() or previous.is_symlink():
                raise _busy(previous)
    runtime = scratch / SLOT
    try:
        runtime.mkdir()  # Atomic: a concurrent launcher cannot take another slot.
    except FileExistsError:
        raise _busy(runtime) from None
    return runtime, runtime.lstat()


def discard_runtime(scratch, runtime, identity):
    # Never remove a retained/pre-existing slot, the shared parent, or a replacement.
    current = runtime.lstat()
    if (runtime != scratch.resolve(strict=True) / SLOT or runtime.resolve(strict=True) != runtime
            or not stat.S_ISDIR(current.st_mode)
            or getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
            or not os.path.samestat(current, identity)):
        raise ValueError(f'Managed runtime was replaced: {runtime}')
    shutil.rmtree(runtime)


def log_tail(path, limit=4096):
    try:
        with Path(path).open('rb') as source:
            source.seek(max(0, source.seek(0, os.SEEK_END) - limit))
            return source.read(limit).decode('utf-8', errors='replace')
    except OSError:
        return None


@contextmanager
def disposable_runtime(scratch):
    runtime, identity = reserve_runtime(scratch)
    try:
        yield runtime
    finally:
        discard_runtime(scratch, runtime, identity)
