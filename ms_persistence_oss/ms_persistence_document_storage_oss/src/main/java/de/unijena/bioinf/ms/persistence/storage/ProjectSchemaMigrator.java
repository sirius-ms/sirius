/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2024 Bright Giant GmbH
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

package de.unijena.bioinf.ms.persistence.storage;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.jobs.SiriusJobs;
import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MS1MassDeviation;
import de.unijena.bioinf.chemdb.DBLink;
import de.unijena.bioinf.chemdb.FingerprintCandidate;
import de.unijena.bioinf.elgordo.LipidSpecies;
import de.unijena.bioinf.jjobs.BasicJJob;
import de.unijena.bioinf.jjobs.ParallelChunks;
import de.unijena.bioinf.jjobs.JobProgressEventListener;
import de.unijena.bioinf.ms.persistence.model.core.Compound;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import de.unijena.bioinf.ms.persistence.model.core.feature.CorrelatedIonPair;
import de.unijena.bioinf.ms.persistence.model.core.feature.Feature;
import de.unijena.bioinf.ms.persistence.model.core.run.LCMSRun;
import de.unijena.bioinf.ms.persistence.model.core.spectrum.MSData;
import de.unijena.bioinf.ms.persistence.model.core.statistics.FoldChange;
import de.unijena.bioinf.ms.persistence.model.core.tags.TagDefinitions;
import de.unijena.bioinf.ms.persistence.model.sirius.CsiStructureMatch;
import de.unijena.bioinf.ms.persistence.model.sirius.CsiStructureSearchResult;
import de.unijena.bioinf.ms.persistence.model.sirius.FTreeResult;
import de.unijena.bioinf.ms.persistence.model.properties.ProjectMaximumIntensities;
import de.unijena.bioinf.ms.persistence.model.sirius.FormulaCandidate;
import de.unijena.bioinf.ms.properties.PropertyManager;
import de.unijena.bioinf.storage.db.nosql.Database;
import de.unijena.bioinf.storage.db.nosql.Filter;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * One-time, in-place conversion of older ("pre-index") SIRIUS projects to the current project-data schema.
 * <p>
 * Newer SIRIUS versions rely on fields that older projects do not carry (they were introduced together with the
 * Lucene search index). Since the GUI feature list is served exclusively from the index, and the index is built
 * from these fields, an old project must be upgraded <b>before</b> the index is (re)built or the default filter
 * hides everything until a manual filter reset.
 * <p>
 * Either a project is up to date and nothing happens, or every conversion it is missing runs - there is no
 * half-converted state to reason about. Which conversions those are, is answered by {@code neededPasses} from
 * the recorded version, which costs one property read, so opening a healthy project is unaffected however large
 * it is. The version says which conversions have run rather than merely that some have, so a project that is
 * only missing the newest one is not walked feature by feature for it.
 * <p>
 * Converting twice is harmless: every record is filled in only where it is actually missing something, and the
 * version is stamped once every pass has returned, so an interrupted conversion is simply redone on the next
 * open.
 */
@Slf4j
public class ProjectSchemaMigrator {

    /**
     * The project-data schema version this migrator brings a project up to.
     * <p>
     * Declared here rather than taken from
     * {@link SiriusProjectDocumentDatabase#CURRENT_PROJECT_SCHEMA_VERSION} on purpose: the schema says what a
     * project written now looks like, this says what an older one can be converted into, and they are only the
     * same number while someone keeps them so. Taking the schema's number would make a forgotten conversion
     * invisible - every project would claim to be current whether or not anything had filled it in.
     */
    public static final ProjectSchemaVersion MIGRATES_TO_SCHEMA_VERSION = new ProjectSchemaVersion(0, 4);

    /** How many records gather before they are written, which is what bounds what a conversion holds. */
    private static final int BUFFER = 10_000;

    /**
     * Where the databases of a matched candidate come from.
     * <p>
     * All three answer identically and differ only in when the candidate is read, so what separates them is
     * how many stored records they touch. A project holds the candidates of the database it was searched
     * against, which is unrelated to how many of them its matches name: on one measured project 9,960,549
     * matches name 5,905,836 stored candidates, on another 130,095 matches sit beside 1,479,667 stored
     * candidates - almost all orphaned by deleted features. So which of these is cheapest is a property of
     * the project, not of the code.
     */
    public enum CandidateCache {
        /** Read every stored candidate before the feature pass; the pass then reads none. */
        PREFETCH,
        /** Read a candidate the first time a match names it, and remember it for the rest. */
        ON_DEMAND,
        /** Read a candidate every time a match names it, and remember nothing. */
        NONE
    }

    /** Passed as the cache limit to remember every candidate that is asked for, however many that becomes. */
    public static final int UNLIMITED_CANDIDATE_CACHE = 0;

    /**
     * How the conversion gets the databases of a matched candidate unless the caller says otherwise.
     * <p>
     * Reading each candidate the first time a match names it, and remembering a bounded number of them. Reading
     * them all up front is faster on a project whose stored candidates are mostly matched and several times
     * slower on one where they are not, and which of those a project is cannot be told cheaply - so the default
     * is the one whose worst case is close to its best.
     */
    public static final CandidateCache DEFAULT_CANDIDATE_CACHE = CandidateCache.ON_DEMAND;

    /** How many candidates the on-demand cache remembers by default. */
    public static final int DEFAULT_CANDIDATE_CACHE_LIMIT = 100_000;

    private static final String[] EMPTY_DATABASES = new String[0];

    private ProjectSchemaMigrator() {
    }

    public static boolean computeHasMs1(@Nullable MSData msData) {
        return msData != null && msData.getMergedMs1Spectrum() != null;
    }

    public static boolean computeHasMsMs(@Nullable MSData msData) {
        return msData != null && ((msData.getMsnSpectra() != null && !msData.getMsnSpectra().isEmpty())
                || msData.getMergedMSnSpectrum() != null);
    }

    /**
     * Upgrades the given project to {@link #MIGRATES_TO_SCHEMA_VERSION} if needed. Safe to call on every open.
     *
     * @return {@code true} if anything the search index is built from was rewritten, so the caller should
     * (re)build the index from scratch; {@code false} if nothing index-relevant changed.
     */
    public static boolean migrateIfNeeded(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project)
            throws IOException {
        return migrateIfNeeded(project, DEFAULT_CANDIDATE_CACHE, DEFAULT_CANDIDATE_CACHE_LIMIT);
    }

    /**
     * Upgrades the given project, choosing how the conversion gets the databases of a matched candidate.
     *
     * @param candidateCache      where those come from; see {@link CandidateCache}
     * @param candidateCacheLimit how many candidates {@link CandidateCache#ON_DEMAND} remembers,
     *                            or {@link #UNLIMITED_CANDIDATE_CACHE} to remember all of them
     */
    public static boolean migrateIfNeeded(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                                          @NotNull CandidateCache candidateCache,
                                          int candidateCacheLimit) throws IOException {
        return migrateIfNeeded(project, candidateCache, candidateCacheLimit, null);
    }

    /**
     * Upgrades the given project, reporting how far it has come to {@code onProgress}.
     * <p>
     * Converting a large project takes minutes, so whoever asked for it has to be able to say so rather than
     * appear to have stopped responding. The listener is attached before the conversion starts, so nothing that
     * happens is missed.
     */
    public static boolean migrateIfNeeded(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                                          @NotNull CandidateCache candidateCache, int candidateCacheLimit,
                                          @Nullable JobProgressEventListener onProgress) throws IOException {
        EnumSet<ConversionJob.Pass> needed = neededPasses(project, project.getStorage());
        if (needed.isEmpty()) {
            // Nothing to convert can still mean an older version: an LC-MS project needs nothing version 0.4 does.
            // Stamped, so it reads as what it is - up to date.
            if (recordedVersion(project).isOlderThan(MIGRATES_TO_SCHEMA_VERSION))
                project.upsertProjectSchemaVersion(MIGRATES_TO_SCHEMA_VERSION);
            return false;
        }
        // What the caller does with this is rebuild the index from scratch, so it answers what was rewritten
        // rather than what was run: a project brought up to date by a conversion that corrected nothing keeps
        // the index it already had.
        return convert(project, needed, candidateCache, candidateCacheLimit, onProgress, true).rewroteAnything();
    }

    /**
     * Whether converting the given project would do anything, without doing it.
     * <p>
     * Costs one property read on a healthy project, so it can be asked before opening one in order to warn that
     * it is about to take a while.
     */
    public static boolean isConversionNeeded(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project)
            throws IOException {
        return !neededPasses(project, project.getStorage()).isEmpty();
    }

    /**
     * Runs the conversion as a job, so it can report where it is and be cancelled, and its walks use the job
     * manager's threads rather than a pool of its own.
     */
    static ConversionJob convert(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                                 @NotNull EnumSet<ConversionJob.Pass> passes) throws IOException {
        return convert(project, passes, DEFAULT_CANDIDATE_CACHE, DEFAULT_CANDIDATE_CACHE_LIMIT);
    }

    static ConversionJob convert(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                                 @NotNull EnumSet<ConversionJob.Pass> passes,
                                 @NotNull CandidateCache candidateCache,
                                 int candidateCacheLimit) throws IOException {
        return convert(project, passes, candidateCache, candidateCacheLimit, null, false);
    }

    /**
     * @param stampVersion whether to record the schema version once every pass has returned. Only a conversion
     *                     that ran the passes the project needed may - one asked for a subset of them on purpose
     *                     would otherwise stamp a project it did not finish converting.
     */
    static ConversionJob convert(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                                 @NotNull EnumSet<ConversionJob.Pass> passes,
                                 @NotNull CandidateCache candidateCache, int candidateCacheLimit,
                                 @Nullable JobProgressEventListener onProgress,
                                 boolean stampVersion) throws IOException {
        ConversionJob job = new ConversionJob(project, passes, candidateCache, candidateCacheLimit, stampVersion);
        if (onProgress != null)
            job.addJobProgressListener(onProgress);
        try {
            // On the calling thread rather than submitted: a submitted job would wait behind every computation
            // queued before it, and opening a project waits for this. Its walks take every CPU thread that is
            // free besides, see overPrimaryKeysOf.
            job.call();
            return job;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            if (cause instanceof IOException io)
                throw io;
            throw new IOException("Could not convert project '" + project.getStorage().location() + "'.", cause);
        }
    }

    /** The version a project records, {@code 0.0} for one written before projects recorded any. */
    private static ProjectSchemaVersion recordedVersion(
            @NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project) {
        return project.findProjectSchemaVersion().orElse(new ProjectSchemaVersion(0, 0));
    }

    /**
     * The passes that would do anything to the given project - empty if it is up to date.
     * <p>
     * Answered from the recorded version, in the time it takes to read one property. Which passes that is
     * matters: a project already at the schema the flag backfill produced does not have to be walked feature by
     * feature again to be brought to a schema that only changes something else, and every pass here is
     * proportional to a collection. So a version says which conversions have run, not merely that some have.
     * <p>
     * The field probe beside it is a convenience for projects that a development build stamped with a version
     * whose conversion it did not fully perform: it asks a single document whether it carries a field that any
     * current build writes, so it costs the same on a project of ten features and one of ten thousand, and an
     * empty repository has nothing missing. It failing means the same as a version older than the backfill.
     */
    static EnumSet<ConversionJob.Pass> neededPasses(
            @NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
            @NotNull Database<?> storage) throws IOException {
        // A project of a newer major version is not to be read at all, let alone converted. Opening one refuses it
        // before this is asked; asked directly, the answer is the same.
        project.requireReadableSchema();
        ProjectSchemaVersion version = recordedVersion(project);
        if (MIGRATES_TO_SCHEMA_VERSION.isOlderThan(version)) {
            // A newer minor version of the same major version: readable, but converting would mean writing what
            // this build believes the newer schema is, which is exactly what it does not know - so say so and
            // change nothing.
            log.warn("Project '{}' records schema version {}, which is newer than the {} this version converts "
                            + "to. It can be read, but is left as it is.",
                    storage.location(), version, MIGRATES_TO_SCHEMA_VERSION);
            return EnumSet.noneOf(ConversionJob.Pass.class);
        }

        EnumSet<ConversionJob.Pass> needed = EnumSet.noneOf(ConversionJob.Pass.class);
        // Everything the pre-index schema (version 0.2) filled in. The probe stands in for the version, so a
        // project stamped 0.2 without having been filled in is treated as one that was never stamped.
        if (version.isOlderThan(new ProjectSchemaVersion(0, 2)) || !storage.isFieldPresent("hasMsMs", AlignedFeatures.class)) {
            needed.add(ConversionJob.Pass.FEATURES);
            needed.add(ConversionJob.Pass.FORMULA_CANDIDATES);
        }
        // Version 0.3 drops the blank removal fold changes, for the user to recompute. Nothing to probe for: a
        // project with none needs no repair, and the pass over an empty collection is free.
        if (version.isOlderThan(new ProjectSchemaVersion(0, 3)))
            needed.add(ConversionJob.Pass.BLANK_REMOVAL_REPAIR);
        // Version 0.4 gives features imported without an LC-MS trace their MS1 intensity. A project with LC-MS runs
        // has none of those - peak lists and API imports never go into one - and its features have carried the
        // intensity of their traces all along, so it is not walked feature by feature to find that out.
        if (version.isOlderThan(new ProjectSchemaVersion(0, 4)) && storage.countAll(LCMSRun.class) == 0)
            needed.add(ConversionJob.Pass.FEATURE_INTENSITIES);
        // There is no legitimate reason for a feature to carry a null compoundId, or for a project to hold
        // more compounds than features - every real compound has at least one, so either means this project
        // carries the LC/MS-align bug's zombies. Checked every open, not gated by version: a version bump
        // only catches a project the first time it's opened after the fix ships, not a recurrence of either
        // condition from some other cause. Both checks are cheap - the counts are each a collection size, and
        // the null-compoundId lookup takes the same indexed path a non-null eq would, Nitrite's EqualsFilter
        // mapping a null value onto the index's own null sentinel rather than falling back to a scan.
        if (storage.countAll(Compound.class) > storage.countAll(AlignedFeatures.class)
                || storage.count(Filter.where("compoundId").eq(null), AlignedFeatures.class) > 0)
            needed.add(ConversionJob.Pass.COMPOUND_LINKING);
        return needed;
    }

    /**
     * The conversion.
     * <p>
     * Each pass takes the primary keys of one collection, hands them to workers, and lets each worker do
     * everything one key needs - fetch the record, fetch what hangs off it, fill it in, hand it to the write
     * buffer. Keys rather than a cursor, because reading a collection's keys off its primary-key index costs a
     * few microseconds each against about fifty to walk the documents, and because a key is a unit of work that
     * any worker can take: the walk is no longer a single thread that every worker waits behind.
     * <p>
     * Collections that share a key share a pass. A structure-search result is stored under the id of the feature
     * it belongs to, so one pass over the feature keys fills in both; a fragmentation tree is stored under the
     * id of its formula candidate, so one pass over the formula keys fills in those. And passes over the same
     * keys share one walk: every pass over the features works on the same read of a feature, its spectra and its
     * run features, and writes it once - so each record is read once, however many passes a project needs.
     */
    static class ConversionJob extends BasicJJob<Boolean> {

        enum Pass {
            /** Over the feature keys: MS flags, detected adducts, and structure-search database links. */
            FEATURES,
            /** Over the formula-candidate keys: lipid annotations, off each candidate's fragmentation tree. */
            FORMULA_CANDIDATES,
            /** Over the fold changes: the blank removal ones are dropped, to be recomputed from the tags. */
            BLANK_REMOVAL_REPAIR,
            /**
             * Over the feature keys: links every feature the LC/MS-align bug left unlinked into a fresh singleton
             * compound, exactly as a current import would, and notes the compounds the others reference. Then
             * removes every compound no feature references - every zombie the bug left behind, since none of
             * them was ever referenced to begin with.
             */
            COMPOUND_LINKING,
            /**
             * Over the feature keys: the MS1 intensity of features imported without an LC-MS trace - from a peak
             * list or through the API - which an import before version 4 did not record.
             */
            FEATURE_INTENSITIES
        }

        /** How many workers a pass uses. Overridable so a benchmark can ask what the right number is. */
        static int workerCount = 0;

        /** How many keys between two progress reports, so a slow project is not a silent one. Overridable for tests. */
        static int progressEvery = 500;

        /**
         * How many fold changes are deleted per write, so the store is not held for the whole of a large
         * project's worth of them. Overridable so a test can cross the boundary without ten thousand records.
         */
        static int deleteBatch = BUFFER;

        /**
         * How much time may pass between two progress reports, whatever the count cadence says. The work behind
         * a key varies enormously - one feature can carry thousands of structure matches - so a count between
         * reports bounds nothing a watcher can see; the clock is what keeps the bar moving through the
         * expensive stretches. Overridable for tests.
         */
        static long reportAtLeastEveryMillis = 5_000;

        private static int workers() {
            return workerCount > 0 ? workerCount : SiriusJobs.getGlobalJobManager().getCPUThreads();
        }

        private final SiriusProjectDocumentDatabase<? extends Database<?>> project;
        private final Database<?> storage;
        private final EnumSet<Pass> passes;

        /** How many records of each kind were rewritten, readable once the job is done. */
        @Getter
        private final AtomicInteger featuresFilled = new AtomicInteger();
        @Getter
        private final AtomicInteger structureResultsFilled = new AtomicInteger();
        @Getter
        private final AtomicInteger formulaCandidatesFilled = new AtomicInteger();
        @Getter
        private final AtomicInteger blankRemovalFoldChangesDropped = new AtomicInteger();
        @Getter
        private final AtomicInteger compoundsLinked = new AtomicInteger();
        @Getter
        private final AtomicInteger orphanedCompoundsDeleted = new AtomicInteger();
        @Getter
        private final AtomicInteger intensitiesFilled = new AtomicInteger();

        /**
         * The maxima of the run features whose intensity the backfill wrote, gathered as it goes - one entry per
         * run, however many features there are - for the project to fold into its own once the pass is done. A
         * feature the backfill creates is folded in as it is imported. Guarded by itself.
         */
        private final ProjectMaximumIntensities backfilledMaxima = new ProjectMaximumIntensities();

        /** The window around the precursor mass its MS1 peak is looked for in - the default an import uses. */
        private static final Deviation PRECURSOR_PEAK_DEVIATION =
                PropertyManager.DEFAULTS.createInstanceWithDefaults(MS1MassDeviation.class).allowedMassDeviation;

        /**
         * Progress is one count over the whole conversion - a unit of work is one primary key handled, and the
         * total spans every pass - so whoever watches sees one bar filling once rather than one per pass
         * restarting. Reported on this job, the one the listeners are attached to: progress fired on the worker
         * subjobs reaches nobody, because a master does not forward what its subjobs say.
         */
        private long totalWork;
        private final AtomicInteger workDone = new AtomicInteger();
        /** The last count reported, so workers finishing out of order never move the bar backwards. */
        private long reportedWork = -1;
        /** When the last report went out, read by every worker to see whether the clock says it is time again. */
        private volatile long lastReportNanos;

        private synchronized void report(long done, String message) {
            if (done < reportedWork)
                return;
            reportedWork = done;
            lastReportNanos = System.nanoTime();
            updateProgress(0, totalWork, done, message);
        }

        private void oneKeyDone(String message) {
            int done = workDone.incrementAndGet();
            if (done % progressEvery == 0 || done == totalWork
                    || System.nanoTime() - lastReportNanos >= TimeUnit.MILLISECONDS.toNanos(reportAtLeastEveryMillis))
                report(done, message);
        }

        /** How many keys the enabled passes will walk, counted off the collections before anything starts. */
        private long plannedWork() throws IOException {
            long work = 0;
            if (passes.contains(Pass.FEATURES) && candidateCache == CandidateCache.PREFETCH)
                work += storage.countAll(FingerprintCandidate.class);
            // one walk over the features, whichever of the passes over them it does
            if (overFeatures())
                work += storage.countAll(AlignedFeatures.class);
            if (passes.contains(Pass.FORMULA_CANDIDATES))
                work += storage.countAll(FormulaCandidate.class);
            // The blank removal repair and the removal of orphaned compounds are not counted: neither walks keys
            // one at a time, so neither has per-key progress to contribute.
            return work;
        }

        ConversionJob(@NotNull SiriusProjectDocumentDatabase<? extends Database<?>> project,
                      @NotNull EnumSet<Pass> passes, @NotNull CandidateCache candidateCache,
                      int candidateCacheLimit, boolean stampVersion) {
            super(JobType.CPU);
            this.project = project;
            this.storage = project.getStorage();
            this.passes = passes;
            this.stampVersion = stampVersion;
            this.candidateCache = candidateCache;
            this.inchi2Candidate = newCandidateCache(candidateCache, candidateCacheLimit);
        }

        /** Whether this conversion is the one that brings the project up to date, and may record that. */
        private final boolean stampVersion;

        private static Map<String, String[]> newCandidateCache(CandidateCache candidateCache, int limit) {
            // NONE never reads or writes it, but it is still cleared with the others when the pass is done.
            if (candidateCache == CandidateCache.NONE || candidateCache == CandidateCache.PREFETCH
                    || limit <= UNLIMITED_CANDIDATE_CACHE)
                return new ConcurrentHashMap<>();

            return Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String[]> eldest) {
                    return size() > limit;
                }
            });
        }

        @Override
        protected Boolean compute() throws Exception {
            long start = System.nanoTime();
            log.info("Converting project '{}' to schema version {} with {} workers, candidate cache {}...",
                    storage.location(), MIGRATES_TO_SCHEMA_VERSION, workers(), candidateCache);

            // At least 1, so an empty but outdated project still reports a range a bar can be drawn over.
            totalWork = Math.max(1, plannedWork());
            report(0, "Updating project schema...");

            // Nothing is written here, so nothing has its indices dropped.
            if (passes.contains(Pass.FEATURES) && candidateCache == CandidateCache.PREFETCH)
                overPrimaryKeysOf(FingerprintCandidate.class, "Migration: Reading structure candidates...",
                        List.of(), this::addCandidateAndCache);

            // Read before the walk over the features inserts the compounds it links, so every compound in it is
            // one that existed before - and is an orphan unless some feature turns out to reference it.
            List<Object> compoundsBefore = passes.contains(Pass.COMPOUND_LINKING)
                    ? storage.primaryKeys(Compound.class) : List.of();

            if (overFeatures()) {
                // The run features the intensity backfill looks up by their aligned feature keep their indices.
                List<Class<?>> rewritten = new ArrayList<>();
                if (passes.contains(Pass.FEATURES) || passes.contains(Pass.COMPOUND_LINKING))
                    rewritten.add(AlignedFeatures.class);
                if (passes.contains(Pass.FEATURES))
                    rewritten.add(CsiStructureSearchResult.class);
                overPrimaryKeysOf(AlignedFeatures.class, "Updating features...", rewritten, this::convertAlignedFeature,
                        buffer -> linkPending(takePendingLinks(0), buffer));
                // Once, at the end of the walk that collected them, rather than per feature: this is a single
                // project-level record that every feature would otherwise rewrite.
                if (!detectedAdducts.isEmpty())
                    project.addToDetectedAdducts(new HashSet<>(detectedAdducts));
                inchi2Candidate.clear();
                // The run features were written through the buffer, past the import that folds them into the
                // project's maxima - so fold what they hold here, once, rather than per feature.
                project.foldIntoMaximumIntensities(backfilledMaxima);
            }

            if (passes.contains(Pass.FORMULA_CANDIDATES))
                overPrimaryKeysOf(FormulaCandidate.class, "Updating formula candidates",
                        List.of(FormulaCandidate.class), this::convertFormulaCandidate);

            if (passes.contains(Pass.BLANK_REMOVAL_REPAIR)) {
                report(workDone.get(), "Clearing blank removal fold changes...");
                dropBlankRemovalFoldChanges();
            }

            if (passes.contains(Pass.COMPOUND_LINKING)) {
                report(workDone.get(), "Removing orphaned compounds...");
                deleteOrphanedCompounds(compoundsBefore);
            }

            // Stamped last: a pass that threw leaves the version behind, so the next open converts again.
            if (stampVersion)
                project.upsertProjectSchemaVersion(MIGRATES_TO_SCHEMA_VERSION);

            report(totalWork, "Project schema updated!");

            log.info("Converted project '{}' to schema version {} in {} ms ({} features, {} structure-search "
                            + "results, {} formula candidates, {} blank removal fold changes dropped for "
                            + "recomputation, {} feature intensities recorded, {} compounds linked, {} orphaned compounds removed).",
                    storage.location(), MIGRATES_TO_SCHEMA_VERSION, millisSince(start), featuresFilled.get(),
                    structureResultsFilled.get(), formulaCandidatesFilled.get(),
                    blankRemovalFoldChangesDropped.get(), intensitiesFilled.get(), compoundsLinked.get(), orphanedCompoundsDeleted.get());
            return rewroteAnything();
        }

        /**
         * Whether this conversion actually changed a record the search index is built from.
         * <p>
         * Not the same as having run: a pass whose collection holds nothing to correct walks it and rewrites
         * nothing, and a project that is only missing that conversion has an index that is still right. Saying
         * otherwise would rebuild every project's index from scratch on the open that brings it up to date -
         * the most expensive thing an open can do - for a conversion that touched nothing.
         */
        boolean rewroteAnything() {
            return featuresFilled.get() > 0 || structureResultsFilled.get() > 0
                    || formulaCandidatesFilled.get() > 0 || blankRemovalFoldChangesDropped.get() > 0
                    || intensitiesFilled.get() > 0
                    || compoundsLinked.get() > 0 || orphanedCompoundsDeleted.get() > 0;
        }



        private final CandidateCache candidateCache;

        /**
         * The databases of a candidate, by InChI key. Shared by {@link CandidateCache#PREFETCH} and
         * {@link CandidateCache#ON_DEMAND} so the two differ only in what fills it, and unused by
         * {@link CandidateCache#NONE}.
         * <p>
         * Bounded for {@link CandidateCache#ON_DEMAND}, which would otherwise grow with the number of distinct
         * candidates a project's matches name - a number set by the project, not by anything this holds in
         * hand. The bounded one drops whichever candidate was asked for longest ago, and because it keeps that
         * order it has to be locked for reading as well as writing. {@link CandidateCache#PREFETCH} is
         * deliberately not bounded: it holds every stored candidate by definition, and a limit would only make
         * it read them all and then answer from a fraction of them.
         */
        private final Map<String, String[]> inchi2Candidate;

        private String[] databasesOf(@NotNull String inchiKey) throws IOException {
            // A candidate with no links is not in the table, and neither is one the search names but the project
            // no longer holds - both mean "in no database" rather than "look it up", so neither may come back as
            // null into a loop.
            if (candidateCache == CandidateCache.PREFETCH)
                return inchi2Candidate.getOrDefault(inchiKey, EMPTY_DATABASES);
            if (candidateCache == CandidateCache.NONE)
                return readDatabasesOf(inchiKey);

            String[] known = inchi2Candidate.get(inchiKey);
            if (known != null)
                return known;
            String[] read = readDatabasesOf(inchiKey);
            // Remembered even when it is empty, so a candidate that is in no database is not read again either.
            inchi2Candidate.put(inchiKey, read);
            return read;
        }

        /** The databases a candidate is in, read where it is asked for. */
        private String[] readDatabasesOf(@NotNull String inchiKey) throws IOException {
            FingerprintCandidate candidate = storage.getByPrimaryKey(inchiKey, FingerprintCandidate.class)
                    .orElse(null);
            if (candidate == null || candidate.getLinks() == null)
                return EMPTY_DATABASES;
            return candidate.getLinks().stream().map(DBLink::getName).distinct().toArray(String[]::new);
        }

        private void addCandidateAndCache(Object inchikey, WriteBuffer buffer) throws Exception {
            FingerprintCandidate candidate = storage.getByPrimaryKey(inchikey, FingerprintCandidate.class).orElse(null);
            if (candidate != null) {
                String[] names = candidate.getLinks() == null ? null
                        : candidate.getLinks().stream().map(DBLink::getName).distinct().toArray(String[]::new);
//
                if (names != null)
                    inchi2Candidate.put((String) inchikey, names);
            }

        }

        /** What a worker does with one primary key. */
        @FunctionalInterface
        private interface KeyTask {
            void accept(Object primaryKey, WriteBuffer buffer) throws Exception;
        }

        /**
         * Runs {@code task} for every primary key of {@code keyOwner}, spread over workers that each take the
         * next key themselves - the calling thread and every CPU thread that is free, see {@link ParallelChunks}.
         * <p>
         * Taking one key at a time is what keeps them even: the work behind a key varies enormously - one
         * feature in a real project has 17,434 structure matches against a median of 94 - and handing out equal
         * shares up front would leave most workers finished while one carried the tail.
         *
         * @param message   what this pass is doing, worded for the progress bar it ends up on - so short
         * @param rewritten the collections the pass writes to, whose indices are dropped around it
         */
        private void overPrimaryKeysOf(Class<?> keyOwner, String message, List<Class<?>> rewritten, KeyTask task)
                throws Exception {
            overPrimaryKeysOf(keyOwner, message, rewritten, task, buffer -> {});
        }

        /** What a pass does once every key is done, before what is left in the buffer is written. */
        @FunctionalInterface
        private interface AfterLastKey {
            void accept(WriteBuffer buffer) throws Exception;
        }

        /** @param afterLastKey hands over whatever the task held back for a batch of its own */
        private void overPrimaryKeysOf(Class<?> keyOwner, String message, List<Class<?>> rewritten, KeyTask task,
                                       AfterLastKey afterLastKey) throws Exception {
            // Announced before the keys are read: on millions of records that read alone takes seconds, and
            // until it is done the bar would still be naming whatever came before it.
            report(workDone.get(), message);

            List<Object> keys = storage.primaryKeys(keyOwner);
            int length = keys.size();
            if (length == 0)
                return;

            WriteBuffer buffer = new WriteBuffer();
            try {
                for (Class<?> collection : rewritten)
                    storage.disableIndices(collection);

                // the calling thread walks keys itself, and every CPU thread that is free joins in
                ParallelChunks.run(SiriusJobs.getGlobalJobManager(), length, 1, workers(), () -> Boolean.TRUE,
                        (none, from, to) -> {
                            for (int at = from; at < to; at++) {
                                task.accept(keys.get(at), buffer);
                                oneKeyDone(message);
                            }
                        },
                        this::checkForInterruption);
                afterLastKey.accept(buffer);
                buffer.flush();
            } finally {
                for (Class<?> collection : rewritten)
                    storage.enableIndices(collection);
            }
        }

        /** Whether any pass walks the features - they all share one walk. */
        private boolean overFeatures() {
            return passes.contains(Pass.FEATURES) || passes.contains(Pass.FEATURE_INTENSITIES)
                    || passes.contains(Pass.COMPOUND_LINKING);
        }

        /**
         * Everything the enabled passes do to one feature, on one read of it and at most one write: the passes
         * over the features share this walk, so a feature, its spectra and its run features are read once
         * whatever number of them a project needs.
         */
        private void convertAlignedFeature(Object alignedFeatureId, WriteBuffer buffer) throws Exception {
            AlignedFeatures feature = storage.getByPrimaryKey(alignedFeatureId, AlignedFeatures.class).orElse(null);
            if (feature != null) {
                MSData msData = null;
                if (passes.contains(Pass.FEATURES))
                    msData = fillFlagsAndAdducts(feature);
                if (passes.contains(Pass.FEATURE_INTENSITIES))
                    backfillIntensity(feature, msData, passes.contains(Pass.FEATURES), buffer);

                if (passes.contains(Pass.COMPOUND_LINKING) && feature.getCompoundId() == null)
                    linkToFreshCompound(feature, buffer); // written once it has its compound
                else {
                    if (passes.contains(Pass.COMPOUND_LINKING))
                        referencedCompounds.add(feature.getCompoundId().longValue());
                    if (passes.contains(Pass.FEATURES))
                        buffer.add(feature);
                }
            }
            if (passes.contains(Pass.FEATURES))
                fillMatchedDatabases(alignedFeatureId, buffer);
        }

        /**
         * A feature's MS availability flags and the adducts it contributes to the project. The flags drive the
         * default feature filter and the adducts the adduct filter, and both are derived - the flags from the
         * feature's spectra, the adducts from the union of what its features carry.
         *
         * @return the feature's spectra, for the intensity backfill to take its MS1 from rather than read again
         */
        private @Nullable MSData fillFlagsAndAdducts(@NotNull AlignedFeatures feature) throws IOException {
            // Mirrors what an import records via addToDetectedAdducts. Features without detected adducts
            // contribute nothing - they are exposed with the unknown-adduct fallback, exactly as in a freshly
            // imported project - so an old project ends up consistent with a new one.
            if (feature.getDetectedAdducts() != null)
                detectedAdducts.addAll(feature.getDetectedAdducts().getAllAdducts());

            project.fetchMsData(feature);
            MSData msData = feature.getMSData().orElse(null);
            feature.setHasMs1(computeHasMs1(msData));
            feature.setHasMsMs(computeHasMsMs(msData));
            // Let the spectra go before the buffer takes the feature. They are what this reads and the
            // largest thing in the project; keeping them would make the buffer's size mean megabytes.
            feature.setMsData(null);

            featuresFilled.incrementAndGet();
            return msData;
        }

        /**
         * The database links of a feature's structure-search result, recomputed from exactly what the search
         * itself uses, the rank of each structure match and the links of its candidate, so a migrated project
         * holds what a freshly computed one would.
         */
        private void fillMatchedDatabases(Object alignedFeatureId, WriteBuffer buffer) throws IOException {
            // Stored under the id of the feature it belongs to, so the same key finds it.
            CsiStructureSearchResult searchResult = project
                    .findCsiStructureSearchResult((Long) alignedFeatureId, true).orElse(null);
            if (searchResult == null || searchResult.getMatchedDatabases() != null)
                return;

            Object2IntMap<String> dbToBestRank = new Object2IntOpenHashMap<>();
            // A result that was computed but matched nothing carries no list at all, rather than an empty one.
            for (CsiStructureMatch match : searchResult.getMatches() == null ? List.<CsiStructureMatch>of()
                    : searchResult.getMatches()) {
                if (match.getStructureRank() == null || match.getCandidateInChiKey() == null)
                    continue;
                for (String database : databasesOf(match.getCandidateInChiKey()))
                    dbToBestRank.mergeInt(database, match.getStructureRank(), Math::min);
            }

            // An empty map is the honest answer for a feature whose matches carry no links, and it is also what
            // says "this has been filled in" - leaving it null would make the next open try again.
            searchResult.setMatchedDatabases(dbToBestRank);
            structureResultsFilled.incrementAndGet();
            buffer.add(searchResult);
        }

        /**
         * Drops every blank removal fold change the project holds, in either direction.
         * <p>
         * Deletion rather than correction, because what a project holds here cannot be inferred from what it
         * ought to hold. The records were written by a build with two bugs in this area - one that stated the
         * comparison the wrong way round, one whose cleanup deleted nothing so a rerun piled a second set on top
         * - so reversed and correct records can sit side by side, either can be duplicated, and one old enough
         * carries no abundances to reason with at all. Any rule for turning them is a guess about a history
         * nobody can enumerate; removing them is not.
         * <p>
         * Nothing is computed in their place. Recomputing needs the fold change job, which lives in a module
         * this one is a dependency of, and going after it would mean carrying the request across an open in
         * something persistent - a lot of machinery for a feature that has never been released. A project simply
         * ends up without blank removal fold changes, which is a state that explains itself: the blank filter
         * greys itself out, and assigning the run types again computes them. That is a worse afternoon for the
         * few affected projects than an automatic repair, and a much smaller thing to get wrong.
         * <p>
         * Only the pair the blank removal job submits. A comparison between groups a user defined is theirs, and
         * nothing here knows better than they do what it should say.
         */
        private void dropBlankRemovalFoldChanges() throws IOException {
            // Only the ids of the records that go, never the records: this collection holds one document per
            // feature per comparison, so keeping them all to look at their group names would hold the largest
            // part of it in memory to delete a part of it. Reading each one is unavoidable - the group names are
            // not indexed, so there is no filter that could answer this without looking.
            List<Object> doomed = new ArrayList<>();
            try (Stream<FoldChange.AlignedFeaturesFoldChange> foldChanges =
                         storage.findAllStr(FoldChange.AlignedFeaturesFoldChange.class)) {
                foldChanges.filter(ConversionJob::isBlankRemoval)
                        .map(FoldChange.AlignedFeaturesFoldChange::getId)
                        .forEach(doomed::add);
            }
            if (doomed.isEmpty())
                return;

            // In batches, so the store is not held under one write lock for as long as it takes to delete every
            // fold change of a large project. Each batch is a point delete per id; a filter over the ids would
            // scan the collection again instead of using the id map.
            for (int from = 0; from < doomed.size(); from += deleteBatch) {
                List<Object> batch = doomed.subList(from, Math.min(from + deleteBatch, doomed.size()));
                storage.write(() -> storage.removeAllByPrimaryKey(batch,
                        FoldChange.AlignedFeaturesFoldChange.class));
                blankRemovalFoldChangesDropped.addAndGet(batch.size());
                oneKeyDone("Clearing blank removal fold changes...");
            }

            log.info("Dropped {} blank removal fold change(s) of project '{}'. They are not recomputed; "
                            + "assigning the run types again computes them.",
                    blankRemovalFoldChangesDropped.get(), storage.location());
        }

        /** Whether this fold change is a blank removal comparison, stated either way round. */
        private static boolean isBlankRemoval(@NotNull FoldChange foldChange) {
            return (TagDefinitions.SAMPLE_TYPE_SAMPLE.equals(foldChange.getLeftGroup())
                    && TagDefinitions.SAMPLE_TYPE_BLANK.equals(foldChange.getRightGroup()))
                    || (TagDefinitions.SAMPLE_TYPE_BLANK.equals(foldChange.getLeftGroup())
                    && TagDefinitions.SAMPLE_TYPE_SAMPLE.equals(foldChange.getRightGroup()));
        }

        /**
         * The features {@link #linkToFreshCompound} found unlinked, waiting for their compounds. A compound
         * gets its id when it is inserted and the feature needs that id, so linking one feature at a time would
         * insert one compound at a time - one write lock each. Collecting them inserts the compounds
         * {@link #BUFFER} at a time instead, which measured clearly faster.
         */
        private final List<AlignedFeatures> pendingLinks = new ArrayList<>();

        /** Takes the pending features once at least {@code atLeast} have gathered, else nothing. */
        private List<AlignedFeatures> takePendingLinks(int atLeast) {
            synchronized (pendingLinks) {
                if (pendingLinks.isEmpty() || pendingLinks.size() < atLeast)
                    return List.of();
                List<AlignedFeatures> taken = new ArrayList<>(pendingLinks);
                pendingLinks.clear();
                return taken;
            }
        }

        /** Gives each feature a compound of its own, as a current import would, and hands it to the buffer. */
        private void linkPending(List<AlignedFeatures> features, WriteBuffer buffer) throws IOException {
            if (features.isEmpty())
                return;
            List<Compound> compounds = features.stream().map(Compound::singleton).toList();
            storage.insertAll(compounds); // assigns their ids
            for (int i = 0; i < features.size(); i++) {
                features.get(i).setCompoundId(compounds.get(i).getCompoundId());
                buffer.add(features.get(i));
            }
            compoundsLinked.addAndGet(features.size());
        }

        /**
         * Gives a feature the LC/MS-align bug left without a compound a fresh one of its own - collected, see
         * {@link #pendingLinks}, and linked once enough have gathered.
         * <p>
         * A null compoundId never means "not yet linked" for any other reason: every correct import path sets
         * it before the feature is ever stored (see MsProjectDocumentDatabase#importAlignedFeatures). What
         * this creates is field-for-field what the bug's own Compound.singleton call would have created at
         * import time - the old zombie it bypassed never carried anything else, Compound#adductFeatures being
         * the only other thing on it and never persisted - so recreating it loses nothing.
         */
        private void linkToFreshCompound(@NotNull AlignedFeatures feature, WriteBuffer buffer) throws IOException {
            synchronized (pendingLinks) {
                pendingLinks.add(feature);
            }
            linkPending(takePendingLinks(BUFFER), buffer);
        }

        /** The compounds the features reference, collected on the walk over them. */
        private final LongSet referencedCompounds = LongSets.synchronize(new LongOpenHashSet());

        /**
         * Deletes every compound that existed before the walk over the features and that no feature references -
         * every zombie the LC/MS-align bug left, since none of them was ever referenced in the first place. The
         * compounds the walk created are not among {@code compoundsBefore}, so they are never considered.
         * <p>
         * Only AlignedFeatures.compoundId is checked. CorrelatedIonPair also carries a compoundId field; its
         * pairs for a deleted compound are removed too (a correlation has no meaning once its compound is gone),
         * but whether a stray one can exist at all currently depends on nothing live writing
         * CorrelatedIonPair.compoundId outside AdductNetwork#assign, which is dead code (commented out). If that
         * ever changes, this still removes them correctly - it just means the case stops being rare.
         */
        private void deleteOrphanedCompounds(@NotNull List<Object> compoundsBefore) throws IOException {
            List<Object> orphans = compoundsBefore.stream()
                    .filter(id -> !referencedCompounds.contains(((Number) id).longValue()))
                    .toList();
            if (orphans.isEmpty())
                return;
            boolean anyPairs = storage.countAll(CorrelatedIonPair.class) > 0;
            for (int from = 0; from < orphans.size(); from += deleteBatch) {
                List<Object> batch = orphans.subList(from, Math.min(from + deleteBatch, orphans.size()));
                if (anyPairs)
                    for (Object compoundId : batch)
                        storage.removeAll(Filter.where("compoundId").eq(compoundId), CorrelatedIonPair.class);
                storage.removeAllByPrimaryKey(batch, Compound.class);
                orphanedCompoundsDeleted.addAndGet(batch.size());
            }
        }

        /**
         * The lipid annotation of one formula candidate, taken off the candidate's own fragmentation tree.
         * <p>
         * The value was never lost, only undenormalized: the tree is where the computation reads it from too.
         * Every candidate is filled, not just the top-ranked one, because the computation stores it per
         * candidate - filling only the top one would leave a migrated project answering differently from a
         * freshly computed one as soon as anything looks past it.
         */
        private void convertFormulaCandidate(Object formulaId, WriteBuffer buffer) throws Exception {
            // The tree first, and the candidate only if the tree turned out to hold a lipid. Only a few formulas
            // are lipids - 119 of 110,467 on a real project - so reading the candidate first would read a hundred
            // thousand records to write a hundred. The tree has to be read either way, because it is the only
            // thing that knows.
            LipidSpecies lipid = storage.getByPrimaryKey(formulaId, FTreeResult.class)
                    .map(FTreeResult::getFTree)
                    .flatMap(tree -> tree.getAnnotation(LipidSpecies.class))
                    .orElse(null);
            // "No lipid" is already what a candidate without one says, and the version stamp is what stops it
            // being asked again, so there is nothing to write for the rest.
            if (lipid == null)
                return;

            FormulaCandidate candidate = storage.getByPrimaryKey(formulaId, FormulaCandidate.class).orElse(null);
            if (candidate == null || candidate.getLipidSpecies() != null)
                return;

            candidate.setLipidSpecies(lipid);
            formulaCandidatesFilled.incrementAndGet();
            buffer.add(candidate);
        }

        /** The adducts the features carry, which the project records as its own once the pass is done. */
        private final Set<PrecursorIonType> detectedAdducts = ConcurrentHashMap.newKeySet();
        /**
         * The MS1 intensity of one feature imported without an LC-MS trace: the height of its precursor peak in
         * its merged MS1, as the import records it now.
         * <p>
         * The checks run cheapest first, which is what makes the pass affordable. An LC-MS feature has a trace
         * and is skipped without reading anything else; a feature whose run features carry an intensity already
         * is skipped after one indexed lookup. Only what is left reads its MS1 spectrum - in a peak-list project
         * that is every feature, once.
         */
        private void backfillIntensity(@NotNull AlignedFeatures feature, @Nullable MSData msDataIfRead,
                                       boolean msDataWasRead, WriteBuffer buffer) throws Exception {
            if (feature.getTraceReference().isPresent())
                return;
            long alignedFeatureId = feature.getAlignedFeatureId();
            List<Feature> runFeatures = storage.findStr(Filter.where("alignedFeatureId").eq(alignedFeatureId), Feature.class).toList();
            if (runFeatures.stream().anyMatch(f -> f.getApexIntensity() != null || f.getRunId() != null))
                return;

            MSData msData = msDataWasRead ? msDataIfRead
                    : storage.findStr(Filter.where("alignedFeatureId").eq(alignedFeatureId), MSData.class)
                    .findFirst().orElse(null);
            Double intensity = StorageUtils.precursorIntensityOf(msData == null ? null : msData.getMergedMs1Spectrum(),
                    feature.getAverageMass(), PRECURSOR_PEAK_DEVIATION);
            if (intensity == null)
                return; // no MS1, or no precursor peak in it: there is nothing to record, as at an import

            if (runFeatures.isEmpty()) {
                // An API import before version 4 wrote no run feature at all. It gets the one an import writes now.
                project.importFeatures(List.of(Feature.builder()
                        .averageMass(feature.getAverageMass())
                        .charge(feature.getCharge())
                        .retentionTime(feature.getRetentionTime())
                        .apexIntensity(intensity)
                        .build()), feature.getAlignedFeatureId());
            } else {
                for (Feature runFeature : runFeatures) {
                    runFeature.setApexIntensity(intensity);
                    buffer.add(runFeature);
                }
                synchronized (backfilledMaxima) {
                    backfilledMaxima.fold(runFeatures);
                }
            }
            intensitiesFilled.incrementAndGet();
        }

        /**
         * Collects what the workers produce and writes it once {@link #BUFFER} records have gathered.
         * <p>
         * Records of different kinds gather together and are written together, because a pass fills in more than
         * one collection per key. Whichever worker fills the buffer writes it: the store takes one exclusive
         * lock per write call whatever thread asks, so a thread of its own would only add a hand-off. The
         * records are taken out under the buffer's lock, so the write itself does not hold it.
         */
        private final class WriteBuffer {
            private final Map<Class<?>, List<Object>> pending = new LinkedHashMap<>();
            private int held;

            void add(Object record) throws IOException {
                Map<Class<?>, List<Object>> full = null;
                synchronized (this) {
                    pending.computeIfAbsent(record.getClass(), ignored -> new ArrayList<>()).add(record);
                    if (++held >= BUFFER)
                        full = take();
                }
                write(full);
            }

            void flush() throws IOException {
                Map<Class<?>, List<Object>> rest;
                synchronized (this) {
                    rest = take();
                }
                write(rest);
            }

            private Map<Class<?>, List<Object>> take() {
                Map<Class<?>, List<Object>> taken = new LinkedHashMap<>(pending);
                pending.clear();
                held = 0;
                return taken;
            }

            private void write(@Nullable Map<Class<?>, List<Object>> records) throws IOException {
                if (records == null)
                    return;
                for (List<Object> ofOneKind : records.values())
                    if (!ofOneKind.isEmpty())
                        storage.upsertAll(ofOneKind);
            }
        }

    }

    /** Milliseconds since the given nanosecond mark, for logging. */
    private static long millisSince(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

}
