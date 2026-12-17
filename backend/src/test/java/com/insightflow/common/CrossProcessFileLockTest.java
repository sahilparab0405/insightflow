package com.insightflow.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Proves real cross-process lock interoperability between Java FileChannel.tryLock(0, 1, false)
 * and Python analytics-service ExclusiveFileLock (msvcrt.locking on Windows / fcntl.lockf on POSIX).
 */
class CrossProcessFileLockTest {

    @TempDir
    Path tempDir;

    private static Path resolvePythonExecutable() {
        Path[] candidates = {
            Path.of("../analytics-service/.venv/Scripts/python.exe"),
            Path.of("analytics-service/.venv/Scripts/python.exe"),
            Path.of("../analytics-service/.venv/bin/python"),
            Path.of("analytics-service/.venv/bin/python"),
        };
        for (Path p : candidates) {
            if (Files.isExecutable(p)) {
                return p.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    private static Path resolveAnalyticsRoot() {
        Path p1 = Path.of("../analytics-service").toAbsolutePath().normalize();
        if (Files.isDirectory(p1.resolve("app"))) {
            return p1;
        }
        return Path.of("analytics-service").toAbsolutePath().normalize();
    }

    @Test
    void javaAndPythonContendBidirectionallyAndRecoverOnExit() throws Exception {
        Path pythonExe = resolvePythonExecutable();
        Assumptions.assumeTrue(pythonExe != null, "Python venv not present; skipping live cross-process lock check.");
        Path analyticsRoot = resolveAnalyticsRoot();
        StorageService storageService = new StorageService(tempDir.toString());

        Path runningLock = tempDir.resolve("running.lock");
        Files.write(runningLock, new byte[] {'0'}, StandardOpenOption.CREATE_NEW);

        // Direction 1: Python acquires lock -> Java tryLock must fail (null) -> Python exits -> Java acquires
        String pythonHoldScript =
                "import sys, time\n"
                + "sys.path.insert(0, r'" + analyticsRoot.toString().replace("\\", "\\\\") + "')\n"
                + "from pathlib import Path\n"
                + "from app.utils.file_lock import ExclusiveFileLock\n"
                + "p = Path(r'" + runningLock.toAbsolutePath().toString().replace("\\", "\\\\") + "')\n"
                + "with ExclusiveFileLock(p, timeout_ms=0):\n"
                + "    print('LOCKED', flush=True)\n"
                + "    time.sleep(1.5)\n";

        Process pyProc = new ProcessBuilder(pythonExe.toString(), "-c", pythonHoldScript)
                .redirectErrorStream(true)
                .start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(pyProc.getInputStream(), StandardCharsets.UTF_8))) {
            String readyLine = reader.readLine();
            assertEquals("LOCKED", readyLine, "Python process must signal after acquiring running.lock");

            try (FileChannel ch = FileChannel.open(runningLock, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                FileLock contended = storageService.tryAcquireSingleByteLock(ch);
                assertNull(contended, "Java FileChannel.tryLock must see contention while Python holds lock");
            }

            assertTrue(pyProc.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, pyProc.exitValue());

            try (FileChannel ch = FileChannel.open(runningLock, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                FileLock acquired = storageService.tryAcquireSingleByteLock(ch);
                assertNotNull(acquired, "Java must acquire lock cleanly after Python exits");
                acquired.release();
            }
        } finally {
            pyProc.destroyForcibly();
        }

        // Direction 2: Java holds lock -> Python must contend cleanly -> Java releases -> Python acquires
        String pythonTryScript =
                "import sys\n"
                + "sys.path.insert(0, r'" + analyticsRoot.toString().replace("\\", "\\\\") + "')\n"
                + "from pathlib import Path\n"
                + "from app.utils.file_lock import ExclusiveFileLock, LeaseLockError\n"
                + "p = Path(r'" + runningLock.toAbsolutePath().toString().replace("\\", "\\\\") + "')\n"
                + "try:\n"
                + "    with ExclusiveFileLock(p, timeout_ms=0):\n"
                + "        print('ACQUIRED')\n"
                + "except LeaseLockError:\n"
                + "    print('CONTENDED')\n";

        try (FileChannel ch = FileChannel.open(runningLock, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            FileLock javaHeld = storageService.tryAcquireSingleByteLock(ch);
            assertNotNull(javaHeld);

            Process pContend = new ProcessBuilder(pythonExe.toString(), "-c", pythonTryScript)
                    .redirectErrorStream(true)
                    .start();
            assertTrue(pContend.waitFor(10, TimeUnit.SECONDS));
            String contendOut = new String(pContend.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            assertEquals("CONTENDED", contendOut, "Python must fail non-blocking lock while Java holds FileLock");

            javaHeld.release();
        }

        Process pAcquire = new ProcessBuilder(pythonExe.toString(), "-c", pythonTryScript)
                .redirectErrorStream(true)
                .start();
        assertTrue(pAcquire.waitFor(10, TimeUnit.SECONDS));
        String acquireOut = new String(pAcquire.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals("ACQUIRED", acquireOut, "Python must acquire lock once Java releases FileLock");
    }
}
