/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Chair of Bioinformatics, Friedrich-Schilller University.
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
 *  You should have received a copy of the GNU Lesser General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.*;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.Timeout;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.FragmentationTreeConstruction.computation.tree.TreeBuilderFactory;
import de.unijena.bioinf.babelms.ms.JenaMsParser;
import de.unijena.bioinf.jjobs.JJob;
import de.unijena.bioinf.jjobs.JobManager;
import de.unijena.bioinf.ms.annotations.Ms2ExperimentAnnotation;
import de.unijena.bioinf.ms.properties.PropertyManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A formula search must stop soon after the {@link Timeout} of the instance expires or the job is cancelled, not
 * only once the running stage (peak decomposition, graph building, graph scoring) is done.
 * <p>
 * The two spectra are real LC-MS/MS features from the public MassIVE datasets MSV000078710 (precursor m/z 734.09)
 * and MSV000081357 (m/z 787.18), adduct unknown. In batch formula searches on busy machines they ran 249 s with a
 * 30 s limit and 283 s with a 180 s limit; most of that time went to peak decomposition, which did not check for
 * the timeout or a cancel.
 * <p>
 * The job state does not tell when the computation stopped: a cancelled job reports {@code CANCELED} at once while
 * its sub-jobs keep computing. So the tests wait until the threads of this JVM use no more CPU time, and on failure
 * report the stacks of the threads that were still busy.
 */
class TreeComputationStopIntegrationTest {
    private static final int TIMEOUT_SECONDS = 5;
    private static final long CANCEL_AFTER_MILLIS = 5000;
    /**
     * How long a stop may take: the work between two interruption checks, plus waiting for the threads to go idle,
     * with room for a slow or busy machine. Without the interruption checks these features compute for 35 s to
     * 50 s after the timeout or the cancel, so a generous slack still catches that.
     */
    private static final long STOP_SLACK_MILLIS = 10_000;

    private JobManager jobManager;

    @BeforeEach
    void startJobManager() {
        jobManager = new JobManager(2);
    }

    @AfterEach
    void stopJobManager() throws InterruptedException {
        jobManager.shutdownNow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MSV000078710_857807562535341882.ms", "MSV000081357_858302832027924058.ms"})
    void formulaSearchStopsAtItsTimeout(String feature) throws Exception {
        MutableMs2Experiment experiment = formulaSearch(feature);
        experiment.setAnnotation(Timeout.class, Timeout.newTimeout(TIMEOUT_SECONDS, TIMEOUT_SECONDS));
        JJob<List<IdentificationResult>> job = sirius().makeIdentificationJob(experiment);
        long start = System.currentTimeMillis();
        jobManager.submitJob(job);
        Stop stop = waitUntilIdle(start, TIMEOUT_SECONDS * 1000L + STOP_SLACK_MILLIS);
        System.out.println("TreeComputationStopIntegrationTest: " + feature + " with a " + TIMEOUT_SECONDS + " s timeout used CPU for "
                + stop.millis + " ms, state " + job.getState());
        assertThrows(Exception.class, job::awaitResult, "the search must not finish within its timeout");
        assertTrue(stop.inTime(), "a " + TIMEOUT_SECONDS + " s timeout stopped the search only after " + stop.millis
                + " ms. Threads still busy then:\n" + stop.busyThreads);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MSV000078710_857807562535341882.ms", "MSV000081357_858302832027924058.ms"})
    void formulaSearchStopsWhenCancelled(String feature) throws Exception {
        MutableMs2Experiment experiment = formulaSearch(feature);
        experiment.setAnnotation(Timeout.class, Timeout.NO_TIMEOUT);
        JJob<List<IdentificationResult>> job = sirius().makeIdentificationJob(experiment);
        jobManager.submitJob(job);
        Thread.sleep(CANCEL_AFTER_MILLIS);
        assertFalse(job.isFinished(), "the search must still run when it is cancelled");
        long start = System.currentTimeMillis();
        job.cancel(true);
        Stop stop = waitUntilIdle(start, STOP_SLACK_MILLIS);
        System.out.println("TreeComputationStopIntegrationTest: " + feature + " used CPU for " + stop.millis + " ms after cancel, state "
                + job.getState());
        assertEquals(JJob.JobState.CANCELED, job.getState());
        assertTrue(stop.inTime(), "the search stopped only " + stop.millis + " ms after cancel. Threads still busy then:\n"
                + stop.busyThreads);
    }

    /**
     * @param millis        milliseconds from the start until the JVM was idle
     * @param allowedMillis the time the computation had to stop in
     * @param busyThreads   the stacks of the threads that still used CPU when the allowed time was over
     */
    private record Stop(long millis, long allowedMillis, String busyThreads) {
        boolean inTime() {
            return millis <= allowedMillis;
        }
    }

    /**
     * Waits until all threads of this JVM together use less than a fifth of one core over a window of 250 ms, for
     * at most two minutes. If they are still busy {@code allowedMillis} after {@code start}, records the stacks of
     * the busy threads for the failure message.
     */
    private static Stop waitUntilIdle(long start, long allowedMillis) throws InterruptedException {
        final long window = 250;
        final long deadline = start + 120_000;
        final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        String busyThreads = "";
        Map<Long, Long> cpu = cpuNanosPerThread(threads);
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(window);
            final Map<Long, Long> now = cpuNanosPerThread(threads);
            long used = 0;
            final List<Long> busy = new ArrayList<>();
            for (Map.Entry<Long, Long> e : now.entrySet()) {
                final long delta = e.getValue() - cpu.getOrDefault(e.getKey(), 0L);
                used += delta;
                if (delta > window * 1_000_000L / 10) busy.add(e.getKey());
            }
            if (used < window * 1_000_000L / 5)
                return new Stop(System.currentTimeMillis() - window - start, allowedMillis, busyThreads);
            if (busyThreads.isEmpty() && System.currentTimeMillis() - start > allowedMillis)
                busyThreads = stacks(threads, busy);
            cpu = now;
        }
        return new Stop(System.currentTimeMillis() - start, allowedMillis, busyThreads);
    }

    private static Map<Long, Long> cpuNanosPerThread(ThreadMXBean threads) {
        final Map<Long, Long> cpu = new HashMap<>();
        for (long id : threads.getAllThreadIds()) cpu.put(id, Math.max(0, threads.getThreadCpuTime(id)));
        return cpu;
    }

    private static String stacks(ThreadMXBean threads, List<Long> ids) {
        final StringBuilder out = new StringBuilder();
        for (long id : ids) {
            final ThreadInfo info = threads.getThreadInfo(id, 30);
            if (info == null) continue;
            out.append(info.getThreadName()).append('\n');
            for (StackTraceElement frame : info.getStackTrace()) out.append("    at ").append(frame).append('\n');
        }
        return out.isEmpty() ? "(no single thread)" : out.toString();
    }

    private static Sirius sirius() {
        Sirius sirius = new Sirius("qtof");
        sirius.getMs2Analyzer().setTreeBuilder(TreeBuilderFactory.getInstance().getTreeBuilder("clp"));
        return sirius;
    }

    /** The feature as a formula search with the default configuration and an unknown adduct. */
    private MutableMs2Experiment formulaSearch(String feature) throws IOException, URISyntaxException {
        final URL resource = getClass().getResource("/tree_computation_stop/" + feature);
        final Ms2Experiment parsed;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.openStream()))) {
            parsed = new JenaMsParser().parse(reader, resource.toURI());
        }
        final MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.unknown(1));
        experiment.setIonMass(parsed.getIonMass());
        experiment.setAnnotationsFrom(PropertyManager.DEFAULTS, Ms2ExperimentAnnotation.class);
        final List<SimpleSpectrum> ms1 = new ArrayList<>();
        for (Spectrum<?> spectrum : parsed.getMs1Spectra()) ms1.add(new SimpleSpectrum(spectrum));
        experiment.setMs1Spectra(ms1);
        final List<MutableMs2Spectrum> ms2 = new ArrayList<>();
        for (Ms2Spectrum<?> spectrum : parsed.getMs2Spectra())
            ms2.add(new MutableMs2Spectrum(spectrum, parsed.getIonMass(), CollisionEnergy.none(), 2));
        experiment.setMs2Spectra(ms2);
        return experiment;
    }
}
