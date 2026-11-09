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

import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.sirius.PeakAnnotation;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects the MS/MS isotope patterns while {@link Ms2IsotopePeakResolver} carries the per-scan verdicts over to
 * the merged peaks, and writes them as {@link ExtractedMs2IsotopePattern} peak annotations once preprocessing is
 * done.
 *
 * <p>It exists only between those two moments and never leaves the resolver. Its references to peak objects are
 * safe there because nothing clones the input in between; they would not be safe on the ProcessedInput, whose
 * clones copy every peak.
 *
 * <p>A member either still exists as a merged peak or was removed from the spectrum, and that distinction routes
 * it through the fragmentation graph:
 * <ul>
 *   <li>a REMOVED member has no peak and hence no colour in the graph, so its score is credited directly to the
 *       monoisotopic fragment without adding a node - there is nothing left to explain.</li>
 *   <li>a RETAINED member was judged ambiguous. It keeps its merged peak and its colour, so the graph gets a
 *       fragment vertex and an isotope node sharing that colour, and the tree search picks one of them.</li>
 * </ul>
 */
final class Ms2IsotopePatternCollector {

    /** One peak of a pattern, above the monoisotopic one. */
    static final class Member {
        final double mass;
        final double intensity;
        final int offset;
        /** the merged peak this member still occupies, or null when it was removed as a definite isotope peak */
        final ProcessedPeak retainedPeak;

        Member(double mass, double intensity, int offset, ProcessedPeak retainedPeak) {
            this.mass = mass;
            this.intensity = intensity;
            this.offset = offset;
            this.retainedPeak = retainedPeak;
        }

        boolean isAmbiguous() {
            return retainedPeak != null;
        }
    }

    private final Map<ProcessedPeak, List<Member>> patterns = new IdentityHashMap<>();
    /** each monoisotopic peak's intensity on the same scale as its members, i.e. before renormalisation */
    private final Map<ProcessedPeak, Double> monoisotopicIntensities = new IdentityHashMap<>();

    /**
     * @param monoisotopicIntensity the partner's intensity at the time the members were read, so that partner and
     *                              members share one scale; renormalisation rescales the peaks afterwards
     */
    void add(ProcessedPeak monoisotopicPeak, double monoisotopicIntensity, Member member) {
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
        // ascending mass order, which is the order of the annotated pattern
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

    /** The members above this peak, in ascending mass order. */
    List<Member> membersOf(ProcessedPeak monoisotopicPeak) {
        final List<Member> members = patterns.get(monoisotopicPeak);
        return members == null ? Collections.emptyList() : Collections.unmodifiableList(members);
    }

    boolean isEmpty() {
        return patterns.isEmpty();
    }

    /**
     * Writes every pattern as an {@link ExtractedMs2IsotopePattern} onto its monoisotopic peak. Must run after the
     * last step that removes or re-indexes peaks, since the annotation refers to peaks by index.
     *
     * <p>Peaks the noise filter removed after the resolver ran are handled here: a pattern whose monoisotopic peak
     * is gone has no fragment to belong to and is dropped, and an ambiguous member whose peak is gone has no
     * colour left to compete for, so it is written like a removed one (peak id -1).
     *
     * <p>Peaks without a pattern get no annotation at all, not a one-peak pattern: the graph stage reads a
     * missing annotation as "nothing measured here", while a one-peak pattern on the precursor would send every
     * fragment down the measured-root branch with a pattern of length one and switch the mechanism off.
     */
    void annotate(ProcessedInput input) {
        if (patterns.isEmpty()) return;
        final Set<ProcessedPeak> inSpectrum = Collections.newSetFromMap(new IdentityHashMap<>());
        inSpectrum.addAll(input.getMergedPeaks());
        final PeakAnnotation<ExtractedMs2IsotopePattern> annotation =
                input.getOrCreatePeakAnnotation(ExtractedMs2IsotopePattern.class);
        for (Map.Entry<ProcessedPeak, List<Member>> entry : patterns.entrySet()) {
            final ProcessedPeak monoisotopic = entry.getKey();
            final List<Member> members = entry.getValue();
            if (!inSpectrum.contains(monoisotopic) || members.isEmpty()) continue;
            final double[] masses = new double[members.size() + 1];
            final double[] intensities = new double[members.size() + 1];
            final int[] peakIds = new int[members.size() + 1];
            masses[0] = monoisotopic.getMass();
            intensities[0] = monoisotopicIntensities.get(monoisotopic);
            peakIds[0] = monoisotopic.getIndex();
            for (int k = 0; k < members.size(); ++k) {
                final Member member = members.get(k);
                masses[k + 1] = member.mass;
                intensities[k + 1] = member.intensity;
                peakIds[k + 1] = member.isAmbiguous() && inSpectrum.contains(member.retainedPeak)
                        ? member.retainedPeak.getIndex() : -1;
            }
            annotation.set(monoisotopic, new ExtractedMs2IsotopePattern(new SimpleSpectrum(masses, intensities), peakIds));
        }
    }
}
