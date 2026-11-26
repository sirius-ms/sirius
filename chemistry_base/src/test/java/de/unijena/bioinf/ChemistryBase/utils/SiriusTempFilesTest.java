/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Bright Giant GmbH
 *
 *  This library is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Lesser General Public
 *  License as published by the Free Software Foundation; either
 *  version 3 of the License, or (at your option) any later version.
 *
 *  This library is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Lesser General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License along with SIRIUS.
 *  If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.ChemistryBase.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SiriusTempFilesTest {

    private static final Path HOME = Path.of("/home/user");
    private static final String JAVA_TMP = "/java-tmp";

    // ---- location ----

    @Test
    void configuredLocationWinsOnEveryOs() {
        Map<String, String> env = Map.of("TMPDIR", "/env-tmp", "XDG_CACHE_HOME", "/xdg");
        for (String os : new String[]{"Linux", "Windows 11", "Mac OS X"})
            assertEquals(Path.of("/configured"), SiriusTempFiles.resolveRoot("/configured", env, os, JAVA_TMP, HOME));
    }

    @Test
    void linuxDefaultsToTheXdgCacheInsteadOfTmp() {
        assertEquals(HOME.resolve(".cache/sirius/tmp"), SiriusTempFiles.resolveRoot(null, Map.of(), "Linux", "/tmp", HOME));
    }

    @Test
    void linuxUsesXdgCacheHomeWhenSet() {
        assertEquals(Path.of("/xdg/sirius/tmp"),
                SiriusTempFiles.resolveRoot(null, Map.of("XDG_CACHE_HOME", "/xdg"), "Linux", "/tmp", HOME));
    }

    @Test
    void linuxIgnoresARelativeXdgCacheHome() {
        // the XDG Base Directory specification: relative paths are invalid and must be ignored
        assertEquals(HOME.resolve(".cache/sirius/tmp"),
                SiriusTempFiles.resolveRoot(null, Map.of("XDG_CACHE_HOME", "relative/cache"), "Linux", "/tmp", HOME));
    }

    @Test
    void linuxRespectsTmpdirWhichJavaItselfIgnores() {
        assertEquals(Path.of("/scratch/sirius"),
                SiriusTempFiles.resolveRoot(null, Map.of("TMPDIR", "/scratch", "XDG_CACHE_HOME", "/xdg"), "Linux", "/tmp", HOME));
    }

    @Test
    void blankValuesCountAsUnset() {
        assertEquals(HOME.resolve(".cache/sirius/tmp"),
                SiriusTempFiles.resolveRoot("  ", Map.of("TMPDIR", " ", "XDG_CACHE_HOME", ""), "Linux", "/tmp", HOME));
    }

    @Test
    void windowsAndMacOsKeepTheirOnDiskUserTempDirectory() {
        assertEquals(Path.of(JAVA_TMP, "sirius"), SiriusTempFiles.resolveRoot(null, Map.of(), "Windows 11", JAVA_TMP, HOME));
        assertEquals(Path.of(JAVA_TMP, "sirius"), SiriusTempFiles.resolveRoot(null, Map.of(), "Mac OS X", JAVA_TMP, HOME));
    }

    // ---- sweep ----

    private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");

    private static Path abandonedSession(Path root, String id, Instant lastModified) throws IOException {
        Path dir = Files.createDirectories(root.resolve("session-" + id));
        Files.writeString(dir.resolve("sirius-tmp_1.mvstore"), "traces");
        Files.createDirectories(dir.resolve("upload"));
        Files.writeString(dir.resolve("upload/run.mzML"), "<mzML/>");
        Path lock = Files.writeString(root.resolve("session-" + id + ".lock"), "");
        Files.setLastModifiedTime(lock, FileTime.from(lastModified));
        return dir;
    }

    @Test
    void sweepDeletesSessionsOfProcessesThatAreGone(@TempDir Path root) throws IOException {
        Path dir = abandonedSession(root, "1-A", NOW.minus(Duration.ofDays(1)));

        SiriusTempFiles.sweep(root, NOW, null);

        assertFalse(Files.exists(dir));
        assertFalse(Files.exists(root.resolve("session-1-A.lock")));
    }

    @Test
    void sweepKeepsSessionsWhoseProcessStillHoldsTheLock(@TempDir Path root) throws IOException {
        Path dir = abandonedSession(root, "2-B", NOW.minus(Duration.ofDays(1)));
        try (FileChannel channel = FileChannel.open(root.resolve("session-2-B.lock"), StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            SiriusTempFiles.sweep(root, NOW, null);
        }
        assertTrue(Files.exists(dir.resolve("sirius-tmp_1.mvstore")));
    }

    @Test
    void sweepKeepsSessionsThatAreJustStarting(@TempDir Path root) throws IOException {
        // a starting process creates its lock file a moment before it locks it
        Path dir = abandonedSession(root, "3-C", NOW.minusSeconds(5));

        SiriusTempFiles.sweep(root, NOW, null);

        assertTrue(Files.exists(dir.resolve("sirius-tmp_1.mvstore")));
    }

    @Test
    void sweepNeverDeletesTheOwnSession(@TempDir Path root) throws IOException {
        Path dir = abandonedSession(root, "4-D", NOW.minus(Duration.ofDays(1)));

        SiriusTempFiles.sweep(root, NOW, dir);

        assertTrue(Files.exists(dir.resolve("sirius-tmp_1.mvstore")));
    }

    @Test
    void sweepLeavesEverythingElseInTheRootAlone(@TempDir Path root) throws IOException {
        Path foreignFile = Files.writeString(root.resolve("notes.txt"), "keep");
        Path foreignDir = Files.createDirectories(root.resolve("session-not-ours"));
        Path foreignLock = Files.writeString(root.resolve("other.lock"), "");
        Files.setLastModifiedTime(foreignLock, FileTime.from(NOW.minus(Duration.ofDays(1))));

        SiriusTempFiles.sweep(root, NOW, null);

        assertTrue(Files.exists(foreignFile));
        assertTrue(Files.exists(foreignDir));
        assertTrue(Files.exists(foreignLock));
    }

    @Test
    void sweepDoesNotFollowSymbolicLinksOutOfTheSession(@TempDir Path root, @TempDir Path outside) throws IOException {
        Path precious = Files.writeString(outside.resolve("project.sirius"), "results");
        Path dir = abandonedSession(root, "5-E", NOW.minus(Duration.ofDays(1)));
        Files.createSymbolicLink(dir.resolve("link"), outside);

        SiriusTempFiles.sweep(root, NOW, null);

        assertFalse(Files.exists(dir));
        assertTrue(Files.exists(precious));
    }

    @Test
    void sweepDeletesTemporaryProjectsUnusedForAWeek(@TempDir Path root) throws IOException {
        Path projects = Files.createDirectories(root.resolve(SiriusTempFiles.PROJECTS_DIR_NAME));
        Path old = Files.writeString(projects.resolve("sirius-tmp-project-OLD.sirius"), "");
        Files.setLastModifiedTime(old, FileTime.from(NOW.minus(Duration.ofDays(8))));
        Path recent = Files.writeString(projects.resolve("sirius-tmp-project-NEW.sirius"), "");
        Files.setLastModifiedTime(recent, FileTime.from(NOW.minus(Duration.ofDays(6))));
        Path foreign = Files.writeString(projects.resolve("my-results.sirius"), "");
        Files.setLastModifiedTime(foreign, FileTime.from(NOW.minus(Duration.ofDays(30))));

        SiriusTempFiles.sweep(root, NOW, null);

        assertFalse(Files.exists(old));
        assertTrue(Files.exists(recent));
        assertTrue(Files.exists(foreign));
    }

    @Test
    void sweepKeepsOldTemporaryProjectsThatAreOpen(@TempDir Path root) throws IOException {
        Path projects = Files.createDirectories(root.resolve(SiriusTempFiles.PROJECTS_DIR_NAME));
        Path open = Files.writeString(projects.resolve("sirius-tmp-project-OPEN.sirius"), "");
        Files.setLastModifiedTime(open, FileTime.from(NOW.minus(Duration.ofDays(8))));
        // the project storage (MVStore) locks its file while the project is open
        try (FileChannel channel = FileChannel.open(open, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            SiriusTempFiles.sweep(root, NOW, null);
        }
        assertTrue(Files.exists(open));
    }

    @Test
    void sweepOfAMissingRootDoesNothing(@TempDir Path parent) {
        assertDoesNotThrow(() -> SiriusTempFiles.sweep(parent.resolve("missing"), NOW, null));
    }

    // ---- session ----

    @Test
    void sessionIsLockedWhileItsProcessRuns(@TempDir Path root) throws IOException {
        try (SiriusTempFiles.Session session = SiriusTempFiles.Session.open(root)) {
            assertTrue(Files.isDirectory(session.dir()));
            assertTrue(session.dir().getFileName().toString().startsWith("session-"));
            // an old-enough lock file of a running session survives the sweep of another process
            Files.setLastModifiedTime(session.lockFile(), FileTime.from(Instant.now().minus(Duration.ofDays(1))));
            SiriusTempFiles.sweep(root, Instant.now(), null);
            assertTrue(Files.isDirectory(session.dir()));
        }
    }

    @Test
    void closingTheSessionDeletesItsFiles(@TempDir Path root) throws IOException {
        SiriusTempFiles.Session session = SiriusTempFiles.Session.open(root);
        Files.writeString(session.dir().resolve("sirius-tmp_1.mvstore"), "traces");

        session.close();

        assertFalse(Files.exists(session.dir()));
        assertFalse(Files.exists(session.lockFile()));
    }
}
