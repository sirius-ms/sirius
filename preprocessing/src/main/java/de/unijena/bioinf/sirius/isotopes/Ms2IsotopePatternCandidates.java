/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2013-2020 Kai Dührkop, Markus Fleischauer, Marcus Ludwig, Martin A. Hoffman and Sebastian Böcker,
 *  Chair of Bioinformatics, Friedrich-Schilller University.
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
 *  You should have received a copy of the GNU General Public License along with SIRIUS. If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.sirius.isotopes;

import de.unijena.bioinf.ms.annotations.DataAnnotation;
import de.unijena.bioinf.sirius.ProcessedPeak;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The isotope patterns found on the merged peaks, resolved from the per-scan verdicts of
 * {@link IsotopePatternInRawMs2Detector}.
 *
 * <p>Each entry maps a monoisotopic peak to the pattern above it. A member either still exists as a merged peak
 * or was removed from the spectrum, and that distinction is what routes it through the fragmentation graph:
 * <ul>
 *   <li>a REMOVED member was judged an isotope peak outright. It has no peak in the spectrum, hence no colour in
 *       the graph, so the graph builder can credit its score directly to the monoisotopic fragment without
 *       adding a node - which is what should happen, since there is nothing left to explain.</li>
 *   <li>a RETAINED member was judged ambiguous. It keeps its merged peak and therefore its colour, so the graph
 *       gets both readings as alternatives that share that colour - a fragment vertex and an isotope node - and
 *       the tree search picks exactly one of them. That is precisely the behaviour needed for a peak whose mass
 *       cannot distinguish an isotope from a fragment.</li>
 * </ul>
 *
 * <p>Keyed by peak object rather than by index: peaks are re-indexed after merging, so an index would go stale.
 */
public class Ms2IsotopePatternCandidates implements DataAnnotation {

    /** One peak of a pattern, above the monoisotopic one. */
    public static class Member {
        private final double mass;
        private final double intensity;
        private final int offset;
        private final ProcessedPeak retainedPeak;

        public Member(double mass, double intensity, int offset, ProcessedPeak retainedPeak) {
            this.mass = mass;
            this.intensity = intensity;
            this.offset = offset;
            this.retainedPeak = retainedPeak;
        }

        public double getMass() {
            return mass;
        }

        public double getIntensity() {
            return intensity;
        }

        /** nominal distance above the monoisotopic peak, 1 or 2 */
        public int getOffset() {
            return offset;
        }

        /** the merged peak this member still occupies, or null when it was removed as a definite isotope peak */
        public ProcessedPeak getRetainedPeak() {
            return retainedPeak;
        }

        public boolean isAmbiguous() {
            return retainedPeak != null;
        }
    }

    private final Map<ProcessedPeak, List<Member>> patterns = new IdentityHashMap<>();
    private final Map<ProcessedPeak, Double> monoisotopicIntensities = new IdentityHashMap<>();

    /**
     * @param monoisotopicIntensity the partner's intensity AT THE TIME THE MEMBERS WERE READ. It has to be stored
     *                              rather than read back from the peak later: removing isotope peaks changes the
     *                              base peak, so the renormalisation that follows rescales every intensity, and
     *                              mixing a pre-renormalisation member with a post-renormalisation partner
     *                              corrupts the ratio the isotope scoring depends on.
     */
    public void add(ProcessedPeak monoisotopicPeak, double monoisotopicIntensity, Member member) {
        // Kept in ascending mass order HERE rather than in getPattern, because this object is annotated onto the
        // ProcessedInput and getPattern is then called from every candidate's tree job in parallel. Sorting there
        // mutated a list shared across those threads, and two of them sorting it at once threw
        // ConcurrentModificationException out of ArrayList.sort - roughly 300 failed jobs per 3,000 compounds.
        // Adding is single-threaded (extraction happens once, before any tree job exists) and the lists hold a
        // handful of members, so an insertion sort here costs nothing and makes getPattern a pure read.
        final List<Member> members = patterns.computeIfAbsent(monoisotopicPeak, key -> new ArrayList<>());
        // A peak has one isotopologue per offset, so two members claiming the same offset cannot both be it. That
        // happens above m/z ~447 when the MS2 tolerance is below 5 ppm: the merge window no longer swallows a
        // fragment one hydrogen above a 13C peak, and the admission window takes both. Only membership is decided
        // here; the displaced peak keeps whatever the resolver decided about its place in the spectrum.
        for (int k = 0; k < members.size(); ++k) {
            final Member present = members.get(k);
            if (present.offset != member.offset) continue;
            if (!displaces(member, present, monoisotopicPeak.getMass())) return;
            members.remove(k);
            break;
        }
        int index = members.size();
        while (index > 0 && members.get(index - 1).mass > member.mass) --index;
        members.add(index, member);
        monoisotopicIntensities.putIfAbsent(monoisotopicPeak, monoisotopicIntensity);
    }

    /** A certain member beats an ambiguous one; between two of the same kind, the one nearer the isotope step. */
    private static boolean displaces(Member challenger, Member present, double monoisotopicMass) {
        if (challenger.isAmbiguous() != present.isAmbiguous()) return !challenger.isAmbiguous();
        return IsotopePatternInRawMs2Detector.distanceToIsotopeStep(challenger.mass - monoisotopicMass, challenger.offset)
                < IsotopePatternInRawMs2Detector.distanceToIsotopeStep(present.mass - monoisotopicMass, present.offset);
    }

    /** The monoisotopic peak's intensity on the same scale as its pattern members. */
    public double getMonoisotopicIntensity(ProcessedPeak monoisotopicPeak) {
        return monoisotopicIntensities.getOrDefault(monoisotopicPeak, monoisotopicPeak.getRelativeIntensity());
    }

    /**
     * The pattern above this peak, in ascending mass order, or an empty list.
     *
     * <p>Read-only and thread-safe by construction: the order is established in {@link #add}, so this never mutates
     * anything. It is called concurrently from one tree job per candidate formula, which is why that matters.
     */
    public List<Member> getPattern(ProcessedPeak monoisotopicPeak) {
        List<Member> members = patterns.get(monoisotopicPeak);
        return members == null ? Collections.emptyList() : Collections.unmodifiableList(members);
    }

    public Map<ProcessedPeak, List<Member>> getPatterns() {
        return patterns;
    }

    public boolean isEmpty() {
        return patterns.isEmpty();
    }
}
