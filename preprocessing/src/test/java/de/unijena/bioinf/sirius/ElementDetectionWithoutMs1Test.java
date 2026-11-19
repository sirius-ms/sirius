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

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.chem.*;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.DetectedElements;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.FormulaSettings;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import de.unijena.bioinf.sirius.elementdetection.DetectedFormulaConstraints;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Element detection on compounds without MS1: the isotope pattern detector contributes an empty detection, so the
 * formula constraints are made of the fallback and the enforced alphabet alone - even when the fallback is empty,
 * which the CLI and the API allow ({@code FormulaSettings.fallback = ,}).
 * <p>
 * Runs through {@link Ms2Preprocessor}, the preprocessor for MS/MS data; the plain {@link Ms1Preprocessor} rejects
 * input without MS1, although the element detection itself sits there.
 */
class ElementDetectionWithoutMs1Test {

    private static final double PRECURSOR_MZ = 195.08765; // caffeine, C8H10N4O2 [M+H]+

    /** An MS/MS-only caffeine compound: fragments, the precursor and a few noise peaks, no MS1 at all. */
    private static MutableMs2Experiment ms2OnlyCaffeine(FormulaConstraints fallback) {
        final SimpleSpectrum peaks = new SimpleSpectrum(
                new double[]{42.03383, 53.03862, 69.04472, 83.06037, 97.31122, 110.07127, 123.04271, 138.06619, 151.94420, 195.08765},
                new double[]{3.1, 0.4, 5.8, 9.6, 0.3, 21.4, 2.2, 100.0, 0.5, 38.7});
        final MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setName("caffeine-ms2-only");
        experiment.setIonMass(PRECURSOR_MZ);
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        experiment.setMs1Spectra(new ArrayList<>());
        experiment.setMs2Spectra(List.of(new MutableMs2Spectrum(peaks, PRECURSOR_MZ, new CollisionEnergy(20, 20), 2)));
        experiment.setAnnotation(FormulaSettings.class, new FormulaSettings(
                FormulaConstraints.fromString("CHNOP"), FormulaConstraints.fromString("SClBr").getChemicalAlphabet(), fallback, true));
        return experiment;
    }

    private static Set<Element> elements(String symbols) {
        return FormulaConstraints.fromString(symbols).getChemicalAlphabet().toSet();
    }

    private static void assertNoDetectionContributed(ProcessedInput pinput) {
        final DetectedElements detected = pinput.getAnnotationOrThrow(DetectedElements.class);
        assertEquals(0, detected.getDetections().get(DetectedElements.Source.ISOTOPE_PATTERN_DETECTION).length,
                "precondition: without MS1 the isotope pattern detection must be present but empty");
        final FormulaConstraints constraints = pinput.getAnnotationOrThrow(FormulaConstraints.class);
        assertFalse(((DetectedFormulaConstraints) constraints).detectionPerformed);
    }

    @Test
    void emptyFallbackWithoutMs1LeavesOnlyTheEnforcedElements() {
        final ProcessedInput pinput = new Ms2Preprocessor().preprocess(ms2OnlyCaffeine(FormulaConstraints.fromString(",")));

        assertNoDetectionContributed(pinput);
        assertEquals(elements("CHNOP"), pinput.getAnnotationOrThrow(FormulaConstraints.class).getChemicalAlphabet().toSet());
        assertFalse(pinput.getAnnotationOrThrow(ElementsDetectedAsAbsent.class).isElementForbidden(PeriodicTable.getInstance().getByName("S")));
    }

    @Test
    void fallbackWithoutMs1IsAddedToTheEnforcedElements() {
        final ProcessedInput pinput = new Ms2Preprocessor().preprocess(ms2OnlyCaffeine(FormulaConstraints.fromString("S")));

        assertNoDetectionContributed(pinput);
        assertEquals(elements("CHNOPS"), pinput.getAnnotationOrThrow(FormulaConstraints.class).getChemicalAlphabet().toSet());
    }
}
