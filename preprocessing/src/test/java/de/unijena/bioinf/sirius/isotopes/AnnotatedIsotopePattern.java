package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.sirius.PeakAnnotation;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Reads the {@link ExtractedMs2IsotopePattern} on a monoisotopic peak as a list of members, for assertions. */
final class AnnotatedIsotopePattern {

    /** One peak of a pattern, above the monoisotopic one. */
    static final class Member {
        private final double mass;
        private final int offset;
        private final ProcessedPeak retainedPeak;

        private Member(double mass, int offset, ProcessedPeak retainedPeak) {
            this.mass = mass;
            this.offset = offset;
            this.retainedPeak = retainedPeak;
        }

        double getMass() {
            return mass;
        }

        /** nominal distance above the monoisotopic peak */
        int getOffset() {
            return offset;
        }

        /** the merged peak this member still occupies, or null when it is not in the spectrum */
        ProcessedPeak getRetainedPeak() {
            return retainedPeak;
        }

        boolean isAmbiguous() {
            return retainedPeak != null;
        }
    }

    private AnnotatedIsotopePattern() {
    }

    /** true when preprocessing annotated a pattern on any peak */
    static boolean anyAnnotated(ProcessedInput input) {
        PeakAnnotation<ExtractedMs2IsotopePattern> annotation =
                input.getPeakAnnotations().get(ExtractedMs2IsotopePattern.class);
        return annotation != null && input.getMergedPeaks().stream().anyMatch(peak -> annotation.get(peak) != null);
    }

    /** the members above this peak, in ascending mass order, or an empty list */
    static List<Member> on(ProcessedInput input, ProcessedPeak monoisotopicPeak) {
        PeakAnnotation<ExtractedMs2IsotopePattern> annotation =
                input.getPeakAnnotations().get(ExtractedMs2IsotopePattern.class);
        if (annotation == null || monoisotopicPeak == null) return Collections.emptyList();
        ExtractedMs2IsotopePattern pattern = annotation.get(monoisotopicPeak);
        if (pattern == null) return Collections.emptyList();
        List<Member> members = new ArrayList<>();
        double monoisotopicMass = pattern.getPattern().getMzAt(0);
        for (int k = 1; k < pattern.size(); ++k) {
            double mass = pattern.getPattern().getMzAt(k);
            int peakId = pattern.getPeakId(k);
            members.add(new Member(mass, (int) Math.round(mass - monoisotopicMass),
                    peakId < 0 ? null : input.getMergedPeaks().get(peakId)));
        }
        return members;
    }
}
