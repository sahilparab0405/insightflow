import os
import time
from typing import Any

from fastapi import HTTPException, status

if os.name == "nt":
    import msvcrt
else:
    import fcntl


class LeaseLockError(HTTPException):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(
            status_code=status.HTTP_409_CONFLICT,
            detail={"code": code, "message": message, "details": []},
        )


def _try_lock_nonblocking(fd: int) -> bool:
    if os.name == "nt":
        try:
            os.lseek(fd, 0, os.SEEK_SET)
            msvcrt.locking(fd, msvcrt.LK_NBLCK, 1)
            return True
        except OSError:
            return False
    try:
        fcntl.lockf(fd, fcntl.LOCK_EX | fcntl.LOCK_NB, 1, 0)
        return True
    except OSError:
        return False


def _unlock(fd: int) -> None:
    if os.name == "nt":
        try:
            os.lseek(fd, 0, os.SEEK_SET)
            msvcrt.locking(fd, msvcrt.LK_UNLCK, 1)
        except OSError:
            pass
        return
    try:
        fcntl.lockf(fd, fcntl.LOCK_UN, 1, 0)
    except OSError:
        pass


class ExclusiveFileLock:
    """
    Cross-process byte-range lock on an existing 1-byte lock file (never creates missing files).
    Uses Win32 msvcrt.locking on Windows and POSIX fcntl.lockf elsewhere to match Java FileChannel.tryLock.
    """

    def __init__(self, lock_path: Any, *, timeout_ms: int = 0, busy_code: str = "OPERATION_BUSY") -> None:
        self.lock_path = lock_path
        self.timeout_ms = max(0, timeout_ms)
        self.busy_code = busy_code
        self._handle: Any = None
        self._locked = False

    def __enter__(self) -> "ExclusiveFileLock":
        try:
            handle = open(self.lock_path, "r+b", buffering=0)
        except FileNotFoundError as exc:
            raise LeaseLockError(
                "OPERATION_REVOKED",
                "Operation lease workspace does not exist or has already been retired.",
            ) from exc
        except OSError as exc:
            raise LeaseLockError(
                self.busy_code,
                f"Operation lock file is currently inaccessible: {self.lock_path.name}",
            ) from exc

        self._handle = handle
        fd = handle.fileno()
        deadline = time.monotonic() + (self.timeout_ms / 1000.0)
        while True:
            if _try_lock_nonblocking(fd):
                self._locked = True
                return self
            if time.monotonic() >= deadline:
                handle.close()
                self._handle = None
                raise LeaseLockError(
                    self.busy_code,
                    f"Could not acquire operation lock '{self.lock_path.name}' within timeout.",
                )
            time.sleep(0.025)

    def __exit__(self, _exc_type: Any, _exc: Any, _tb: Any) -> None:
        if self._handle is not None:
            try:
                if self._locked:
                    _unlock(self._handle.fileno())
            finally:
                self._locked = False
                self._handle.close()
                self._handle = None
