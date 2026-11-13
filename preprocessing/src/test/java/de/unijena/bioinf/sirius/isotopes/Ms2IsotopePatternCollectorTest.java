package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.sirius.ProcessedPeak;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How the collector assembles one pattern from members arriving in any order. */
public class Ms2IsotopePatternCollectorTest {

    private static ProcessedPeak peakAt(double mass, double intensity) {
        ProcessedPeak peak = new ProcessedPeak();
        peak.setMass(mass);
        peak.setRelativeIntensity(intensity);
        return peak;
    }

    @Test
    public void theStoredOrderIsAscendingInMassWhateverOrderMembersArrive() {
        Ms2IsotopePatternCollector collector = new Ms2IsotopePatternCollector();
        ProcessedPeak mono = peakAt(300.0, 1.0);
        // deliberately not ascending, since extraction order is not guaranteed to be
        collector.add(mono, 1.0, new Ms2IsotopePatternCollector.Member(302.007, 0.02, 2, peakAt(302.007, 0.02)));
        collector.add(mono, 1.0, new Ms2IsotopePatternCollector.Member(301.003, 0.18, 1, peakAt(301.003, 0.18)));
        collector.add(mono, 1.0, new Ms2IsotopePatternCollector.Member(303.010, 0.01, 3, peakAt(303.010, 0.01)));
        List<Ms2IsotopePatternCollector.Member> members = collector.membersOf(mono);
        assertEquals(3, members.size());
        for (int k = 1; k < members.size(); ++k)
            assertTrue(members.get(k - 1).mass < members.get(k).mass,
                    "members must be in ascending mass order; the annotated pattern pairs them with their peak ids "
                            + "by position");
    }

    /**
     * A monoisotopic peak has exactly one +1 isotopologue. Two peaks claiming the same offset - a 13C peak and a
     * fragment one hydrogen up, which a tight MS2 tolerance keeps apart - cannot both be it.
     */
    @Test
    public void aCertainMemberDisplacesAnAmbiguousOneAtTheSameOffset() {
        for (boolean certainFirst : new boolean[]{true, false}) {
            Ms2IsotopePatternCollector collector = new Ms2IsotopePatternCollector();
            ProcessedPeak mono = peakAt(600.30, 1.0);
            Ms2IsotopePatternCollector.Member certain =
                    new Ms2IsotopePatternCollector.Member(601.30335, 0.08, 1, null);
            Ms2IsotopePatternCollector.Member ambiguous =
                    new Ms2IsotopePatternCollector.Member(601.30783, 0.06, 1, peakAt(601.30783, 0.06));
            collector.add(mono, 1.0, certainFirst ? certain : ambiguous);
            collector.add(mono, 1.0, certainFirst ? ambiguous : certain);
            List<Ms2IsotopePatternCollector.Member> members = collector.membersOf(mono);
            assertEquals(1, members.size(), "one member per offset, whatever the order they arrive in");
            assertSame(certain, members.get(0));
        }
    }

    @Test
    public void ofTwoEquallyCertainMembersTheOneNearerTheStepStays() {
        for (boolean nearFirst : new boolean[]{true, false}) {
            Ms2IsotopePatternCollector collector = new Ms2IsotopePatternCollector();
            ProcessedPeak mono = peakAt(600.30, 1.0);
            Ms2IsotopePatternCollector.Member near =
                    new Ms2IsotopePatternCollector.Member(600.30 + 1.0033548 + 0.0002, 0.02, 1, peakAt(601.3036, 0.02));
            Ms2IsotopePatternCollector.Member far =
                    new Ms2IsotopePatternCollector.Member(600.30 + 1.0033548 + 0.0040, 0.08, 1, peakAt(601.3074, 0.08));
            collector.add(mono, 1.0, nearFirst ? near : far);
            collector.add(mono, 1.0, nearFirst ? far : near);
            List<Ms2IsotopePatternCollector.Member> members = collector.membersOf(mono);
            assertEquals(1, members.size());
            assertSame(near, members.get(0), "the mass step decides, not the intensity");
        }
    }
}
