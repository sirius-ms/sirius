package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.sirius.ProcessedPeak;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This object is annotated onto the {@link de.unijena.bioinf.sirius.ProcessedInput} and then read concurrently by
 * one tree job per candidate formula, so reading it must not mutate it.
 *
 * <p>It did. {@code getPattern} used to sort the shared list on every call, and two threads sorting the same
 * ArrayList threw {@link java.util.ConcurrentModificationException} out of {@code ArrayList.sort} - about 300
 * failed tree jobs per 3,000 compounds, silently degrading every measurement taken while it was present.
 */
public class Ms2IsotopePatternCandidatesTest {

    private static ProcessedPeak peakAt(double mass, double intensity) {
        ProcessedPeak peak = new ProcessedPeak();
        peak.setMass(mass);
        peak.setRelativeIntensity(intensity);
        return peak;
    }

    private static Ms2IsotopePatternCandidates withMembersAddedOutOfOrder() {
        Ms2IsotopePatternCandidates candidates = new Ms2IsotopePatternCandidates();
        ProcessedPeak mono = peakAt(300.0, 1.0);
        // deliberately not ascending, since extraction order is not guaranteed to be
        candidates.add(mono, 1.0, new Ms2IsotopePatternCandidates.Member(302.007, 0.02, 2, peakAt(302.007, 0.02)));
        candidates.add(mono, 1.0, new Ms2IsotopePatternCandidates.Member(301.003, 0.18, 1, peakAt(301.003, 0.18)));
        candidates.add(mono, 1.0, new Ms2IsotopePatternCandidates.Member(303.010, 0.01, 3, peakAt(303.010, 0.01)));
        return candidates;
    }

    @Test
    public void theStoredOrderIsAscendingInMassWhateverOrderMembersArrive() {
        Ms2IsotopePatternCandidates candidates = withMembersAddedOutOfOrder();
        ProcessedPeak mono = candidates.getPatterns().keySet().iterator().next();
        List<Ms2IsotopePatternCandidates.Member> members = candidates.getPattern(mono);
        assertEquals(3, members.size());
        for (int k = 1; k < members.size(); ++k)
            assertTrue(members.get(k - 1).getMass() < members.get(k).getMass(),
                    "members must be in ascending mass order; the isotope scoring reads them positionally");
    }

    /**
     * A monoisotopic peak has exactly one +1 isotopologue. Two peaks claiming the same offset - a 13C peak and a
     * fragment one hydrogen up, which a tight MS2 tolerance keeps apart - cannot both be it.
     */
    @Test
    public void aCertainMemberDisplacesAnAmbiguousOneAtTheSameOffset() {
        for (boolean certainFirst : new boolean[]{true, false}) {
            Ms2IsotopePatternCandidates candidates = new Ms2IsotopePatternCandidates();
            ProcessedPeak mono = peakAt(600.30, 1.0);
            Ms2IsotopePatternCandidates.Member certain =
                    new Ms2IsotopePatternCandidates.Member(601.30335, 0.08, 1, null);
            Ms2IsotopePatternCandidates.Member ambiguous =
                    new Ms2IsotopePatternCandidates.Member(601.30783, 0.06, 1, peakAt(601.30783, 0.06));
            candidates.add(mono, 1.0, certainFirst ? certain : ambiguous);
            candidates.add(mono, 1.0, certainFirst ? ambiguous : certain);
            List<Ms2IsotopePatternCandidates.Member> members = candidates.getPattern(mono);
            assertEquals(1, members.size(), "one member per offset, whatever the order they arrive in");
            assertSame(certain, members.get(0));
        }
    }

    @Test
    public void ofTwoEquallyCertainMembersTheOneNearerTheStepStays() {
        for (boolean nearFirst : new boolean[]{true, false}) {
            Ms2IsotopePatternCandidates candidates = new Ms2IsotopePatternCandidates();
            ProcessedPeak mono = peakAt(600.30, 1.0);
            Ms2IsotopePatternCandidates.Member near =
                    new Ms2IsotopePatternCandidates.Member(600.30 + 1.0033548 + 0.0002, 0.02, 1, peakAt(601.3036, 0.02));
            Ms2IsotopePatternCandidates.Member far =
                    new Ms2IsotopePatternCandidates.Member(600.30 + 1.0033548 + 0.0040, 0.08, 1, peakAt(601.3074, 0.08));
            candidates.add(mono, 1.0, nearFirst ? near : far);
            candidates.add(mono, 1.0, nearFirst ? far : near);
            List<Ms2IsotopePatternCandidates.Member> members = candidates.getPattern(mono);
            assertEquals(1, members.size());
            assertSame(near, members.get(0), "the mass step decides, not the intensity");
        }
    }

    @Test
    public void readingThePatternCannotMutateIt() {
        Ms2IsotopePatternCandidates candidates = withMembersAddedOutOfOrder();
        ProcessedPeak mono = candidates.getPatterns().keySet().iterator().next();
        assertThrows(UnsupportedOperationException.class, () -> candidates.getPattern(mono).clear(),
                "the returned list is shared across candidate tree jobs and must not be writable");
    }

    @Test
    public void concurrentReadersDoNotTripOverEachOther() throws Exception {
        // the actual regression: many candidate formulas read the same annotation at once
        Ms2IsotopePatternCandidates candidates = new Ms2IsotopePatternCandidates();
        List<ProcessedPeak> monos = new ArrayList<>();
        for (int p = 0; p < 40; ++p) {
            ProcessedPeak mono = peakAt(100.0 + p, 1.0);
            monos.add(mono);
            for (int k = 3; k >= 1; --k)   // added in descending order, so a sort is genuinely needed
                candidates.add(mono, 1.0, new Ms2IsotopePatternCandidates.Member(
                        100.0 + p + 1.00336 * k, 0.1 / k, k, peakAt(100.0 + p + 1.00336 * k, 0.1 / k)));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> readers = new ArrayList<>();
            for (int t = 0; t < 64; ++t) {
                readers.add(() -> {
                    int seen = 0;
                    for (int repeat = 0; repeat < 50; ++repeat)
                        for (ProcessedPeak mono : monos) seen += candidates.getPattern(mono).size();
                    return seen;
                });
            }
            for (Future<Integer> future : pool.invokeAll(readers))
                assertEquals(40 * 3 * 50, future.get(), "a concurrent reader saw a different pattern");
        } finally {
            pool.shutdownNow();
        }
    }
}
