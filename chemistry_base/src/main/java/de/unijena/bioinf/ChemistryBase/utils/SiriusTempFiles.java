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

import de.unijena.bioinf.ChemistryBase.jobs.SiriusJobs;
import de.unijena.bioinf.jjobs.TinyBackgroundJJob;
import de.unijena.bioinf.ms.properties.PropertyManager;
import io.hypersistence.tsid.TSID;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Where SIRIUS keeps its temporary files: the scratch data of running computations (e.g. the trace storages of the
 * LC-MS feature detection, copies of uploaded input files) and temporary projects.
 * <p>
 * The location is on disk on every OS. Windows and macOS keep their per-user temp directory, which is on disk.
 * Linux has none: {@code /tmp}, which Java uses there regardless of {@code $TMPDIR}, is a RAM disk on many
 * distributions, so SIRIUS uses the XDG cache directory instead. See {@link #resolveRoot}.
 * <p>
 * Each process writes its scratch data into a session directory of its own ({@link #sessionDir()}). The data is
 * deleted when the computation that created it ends, the session directory when the process exits. What a crashed or
 * killed process leaves behind is removed by {@link #sweepInBackground()} at the next start: a session belongs to a
 * running process as long as that process holds the lock on its lock file. Temporary projects live outside the
 * sessions ({@link #projectsDir()}), since they outlive a computation; the sweep removes them after a week of disuse.
 */
@Slf4j
public final class SiriusTempFiles {

    /** Overrides the location of the temporary files. */
    public static final String LOCATION_PROPERTY = "io.sirius-ms.temp.location";

    static final String PROJECTS_DIR_NAME = "projects";
    static final String TEMP_PROJECT_PREFIX = "sirius-tmp-project-";
    private static final String SESSION_PREFIX = "session-";
    private static final String LOCK_SUFFIX = ".lock";
    private static final Pattern SESSION_LOCK = Pattern.compile("session-\\d+-[0-9A-Z]+\\.lock");

    /** A process creates its lock file a moment before it locks it; younger lock files are left alone. */
    private static final Duration MIN_LOCK_AGE = Duration.ofMinutes(1);
    /** Temporary projects not modified for this long are deleted, unless open. */
    private static final Duration TEMP_PROJECT_MAX_AGE = Duration.ofDays(7);

    private static volatile Path root;
    private static volatile Session session;

    private SiriusTempFiles() {
    }

    /**
     * The location of the SIRIUS temporary files, see {@link #resolveRoot}. Created if missing.
     */
    public static Path root() {
        Path r = root;
        if (r == null) {
            synchronized (SiriusTempFiles.class) {
                r = root;
                if (r == null) {
                    String configured = System.getProperty(LOCATION_PROPERTY, PropertyManager.getProperty(LOCATION_PROPERTY));
                    r = resolveRoot(configured, System.getenv(), System.getProperty("os.name"),
                            System.getProperty("java.io.tmpdir"), Path.of(System.getProperty("user.home")));
                    root = r = createdIfMissing(r);
                }
            }
        }
        return r;
    }

    /**
     * The scratch directory of this process, deleted when the process exits. Created on first use.
     */
    public static Path sessionDir() {
        Session s = session;
        if (s == null) {
            synchronized (SiriusTempFiles.class) {
                s = session;
                if (s == null) {
                    try {
                        session = s = Session.open(root());
                    } catch (IOException e) {
                        throw new UncheckedIOException("Could not create the temporary directory in " + root(), e);
                    }
                    Session created = s;
                    Runtime.getRuntime().addShutdownHook(new Thread(created::close, "sirius-temp-session-cleanup"));
                    log.info("Temporary files of this process are stored in {}", created.dir());
                }
            }
        }
        return s.dir();
    }

    /**
     * The directory for temporary projects. Created if missing.
     */
    public static Path projectsDir() {
        return createdIfMissing(root().resolve(PROJECTS_DIR_NAME));
    }

    /**
     * Removes what crashed or killed SIRIUS processes left behind, as a background job, so that startup does not
     * wait for it.
     */
    public static TinyBackgroundJJob<Boolean> sweepInBackground() {
        return SiriusJobs.runInBackground(() -> {
            try {
                Session own = session;
                sweep(root(), Instant.now(), own == null ? null : own.dir());
            } catch (Exception e) {
                log.warn("Could not remove the temporary files of earlier SIRIUS runs.", e);
            }
        });
    }

    /**
     * The location of the temporary files, in this order:
     * <ol>
     *     <li>the configured location ({@value #LOCATION_PROPERTY})</li>
     *     <li>Linux: {@code $TMPDIR/sirius}, if set: Java ignores {@code $TMPDIR} on Linux</li>
     *     <li>Linux: {@code $XDG_CACHE_HOME/sirius/tmp}, by default {@code ~/.cache/sirius/tmp}: {@code /tmp} is a
     *     RAM disk on many distributions, and Linux has no per-user temp directory on disk</li>
     *     <li>otherwise {@code <java.io.tmpdir>/sirius}: the per-user temp directory of Windows and macOS, on disk</li>
     * </ol>
     */
    static Path resolveRoot(@Nullable String configured, @NotNull Map<String, String> env, @Nullable String osName,
                            @NotNull String javaTmpDir, @NotNull Path userHome) {
        if (Utils.notNullOrBlank(configured))
            return Path.of(configured.strip());
        if (osName != null && osName.startsWith("Linux")) {
            String tmpDir = env.get("TMPDIR");
            if (Utils.notNullOrBlank(tmpDir))
                return Path.of(tmpDir.strip(), "sirius");
            String xdgCache = env.get("XDG_CACHE_HOME");
            // the XDG Base Directory specification: a relative path is invalid and is ignored
            Path cache = Utils.notNullOrBlank(xdgCache) && Path.of(xdgCache.strip()).isAbsolute()
                    ? Path.of(xdgCache.strip()) : userHome.resolve(".cache");
            return cache.resolve("sirius").resolve("tmp");
        }
        return Path.of(javaTmpDir, "sirius");
    }

    /**
     * Deletes the session directories of processes that are gone and the temporary projects unused for a week.
     * Touches nothing else in the root.
     *
     * @param ownSession the session directory of this process, never deleted; null for none
     */
    static void sweep(@NotNull Path root, @NotNull Instant now, @Nullable Path ownSession) throws IOException {
        if (!Files.isDirectory(root))
            return;
        try (Stream<Path> entries = Files.list(root)) {
            for (Path lockFile : entries.filter(p -> SESSION_LOCK.matcher(p.getFileName().toString()).matches()).toList()) {
                String name = lockFile.getFileName().toString();
                Path dir = root.resolve(name.substring(0, name.length() - LOCK_SUFFIX.length()));
                if (dir.equals(ownSession) || isYoungerThan(lockFile, now, MIN_LOCK_AGE))
                    continue;
                sweepSession(lockFile, dir);
            }
        }
        Path projects = root.resolve(PROJECTS_DIR_NAME);
        if (Files.isDirectory(projects)) {
            try (Stream<Path> entries = Files.list(projects)) {
                for (Path project : entries.filter(p -> p.getFileName().toString().startsWith(TEMP_PROJECT_PREFIX)
                        && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
                    if (!isYoungerThan(project, now, TEMP_PROJECT_MAX_AGE))
                        deleteIfUnlocked(project);
                }
            }
        }
    }

    private static void sweepSession(Path lockFile, Path dir) {
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.WRITE)) {
            FileLock lock = tryLock(channel);
            if (lock == null)
                return; // its process still runs
            try {
                deleteRecursively(dir);
            } finally {
                lock.release();
            }
        } catch (IOException e) {
            log.debug("Could not remove the temporary files in {}", dir, e);
            return;
        }
        try {
            Files.deleteIfExists(lockFile);
        } catch (IOException e) {
            log.debug("Could not remove {}", lockFile, e);
        }
    }

    private static void deleteIfUnlocked(Path project) {
        try {
            try (FileChannel channel = FileChannel.open(project, StandardOpenOption.WRITE)) {
                FileLock lock = tryLock(channel);
                if (lock == null)
                    return; // open in a running process
                lock.release();
            }
            Files.deleteIfExists(project);
        } catch (IOException e) {
            log.debug("Could not remove the temporary project {}", project, e);
        }
    }

    /** @return the lock, or null if another process or this one already holds it */
    @Nullable
    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    private static boolean isYoungerThan(Path file, Instant now, Duration age) throws IOException {
        return Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(now.minus(age));
    }

    /** Deletes a directory tree without following symbolic links: a link is deleted, not its target. */
    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS))
            return;
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                if (exc != null)
                    throw exc;
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static Path createdIfMissing(Path dir) {
        try {
            return Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create the temporary directory " + dir, e);
        }
    }

    /**
     * The scratch directory of one process, with the lock that marks it as in use. The lock file lies next to the
     * directory and is locked before the directory is created, so the directory of a running process is never
     * mistaken for an abandoned one.
     */
    static final class Session implements Closeable {
        private final Path dir;
        private final Path lockFile;
        private final FileChannel channel;
        private final FileLock lock;

        private Session(Path dir, Path lockFile, FileChannel channel, FileLock lock) {
            this.dir = dir;
            this.lockFile = lockFile;
            this.channel = channel;
            this.lock = lock;
        }

        static Session open(@NotNull Path root) throws IOException {
            String name = SESSION_PREFIX + ProcessHandle.current().pid() + "-" + TSID.fast();
            Path lockFile = root.resolve(name + LOCK_SUFFIX);
            FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                FileLock lock = channel.lock();
                Path dir = Files.createDirectory(root.resolve(name));
                return new Session(dir, lockFile, channel, lock);
            } catch (IOException | RuntimeException e) {
                channel.close();
                Files.deleteIfExists(lockFile);
                throw e;
            }
        }

        Path dir() {
            return dir;
        }

        Path lockFile() {
            return lockFile;
        }

        /** Deletes the directory, then releases the lock. Files still open (on Windows) stay for the next sweep. */
        @Override
        public void close() {
            try {
                deleteRecursively(dir);
            } catch (IOException e) {
                log.debug("Could not remove all temporary files in {}; the next start removes them.", dir, e);
            }
            try {
                lock.release();
                channel.close();
                if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS))
                    Files.deleteIfExists(lockFile);
            } catch (IOException e) {
                log.debug("Could not remove {}", lockFile, e);
            }
        }
    }
}
