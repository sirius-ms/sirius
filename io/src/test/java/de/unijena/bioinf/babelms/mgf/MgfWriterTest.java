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

package de.unijena.bioinf.babelms.mgf;

import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.CollisionEnergy;
import de.unijena.bioinf.ChemistryBase.ms.Ms2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Spectrum;
import de.unijena.bioinf.ChemistryBase.ms.utils.SimpleSpectrum;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Other tools (GNPS/FBMN, mzmine) read the MGF that SIRIUS exports, so the CHARGE field has to use the common
 * {@code <number><sign>} notation: {@code 1-}, not {@code -1-} (GitHub #267).
 */
class MgfWriterTest {

    @Test
    void negativeChargeIsWrittenAsNumberAndSign() throws IOException {
        String mgf = write(experiment("[M-H]-", 178.0510));

        assertTrue(mgf.contains("CHARGE=1-"), mgf);
        assertFalse(mgf.contains("CHARGE=-"), mgf);
    }

    @Test
    void positiveChargeIsWrittenAsNumberAndSign() throws IOException {
        String mgf = write(experiment("[M+H]+", 180.0655));

        assertTrue(mgf.contains("CHARGE=1+"), mgf);
    }

    @Test
    void negativeChargeSurvivesAWriteAndReadCycle() throws IOException {
        String mgf = write(experiment("[M-H]-", 178.0510));

        Ms2Experiment parsed = new MgfParser().parse(new BufferedReader(new StringReader(mgf)), null);

        assertEquals(-1, parsed.getPrecursorIonType().getCharge());
    }

    private static String write(Ms2Experiment experiment) throws IOException {
        StringWriter out = new StringWriter();
        try (BufferedWriter writer = new BufferedWriter(out)) {
            new MgfWriter(true, false, false).write(writer, experiment, "1");
        }
        return out.toString();
    }

    /** Caffeic acid: MS1 with its 13C isotope peak at ~10% (9 carbons), MS/MS with two fragments. */
    private static MutableMs2Experiment experiment(String ionType, double precursorMz) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString(ionType));
        experiment.setIonMass(precursorMz);
        experiment.setName("caffeic acid");
        experiment.setMs1Spectra(List.of(new SimpleSpectrum(
                new double[]{precursorMz, precursorMz + 1.00336},
                new double[]{100000, 10100})));
        MutableMs2Spectrum ms2 = new MutableMs2Spectrum(new SimpleSpectrum(
                new double[]{precursorMz - 43.9898, precursorMz - 62.0004, precursorMz},
                new double[]{52000, 8100, 23000}), precursorMz, CollisionEnergy.none(), 2);
        experiment.setMs2Spectra(List.of(ms2));
        return experiment;
    }
}
