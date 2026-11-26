/*
 *
 *  This file is part of the SIRIUS libraries for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Bright Giant GmbH
 *
 *  This program is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Affero General Public License
 *  as published by the Free Software Foundation; either
 *  version 3 of the License, or (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Affero General Public License for more details.
 *
 *  You should have received a copy of the GNU Affero General Public License along with SIRIUS.  If not, see <https://www.gnu.org/licenses/agpl-3.0.txt>
 */

package de.unijena.bioinf.ms.frontend.subtools.summaries;

import de.unijena.bioinf.ChemistryBase.chem.InChI;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.chemdb.CompoundCandidate;
import de.unijena.bioinf.chemdb.DBLink;
import de.unijena.bioinf.chemdb.FingerprintCandidate;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import de.unijena.bioinf.ms.persistence.model.sirius.CsiStructureMatch;
import de.unijena.bioinf.ms.persistence.model.sirius.CsiStructureSearchResult;
import de.unijena.bioinf.ms.persistence.model.sirius.FormulaCandidate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The structure summary must report the Tanimoto similarity between the predicted fingerprint and the fingerprint of
 * each candidate, which the project stores and the GUI and the API show (GitHub #298).
 */
class NoSqlStructureSummaryWriterTest {

    @Test
    void structureSummaryHasTheTanimotoSimilarityOfEachCandidate() throws Exception {
        RecordingWriter out = new RecordingWriter();
        NoSqlStructureSummaryWriter summary = new NoSqlStructureSummaryWriter(out);
        summary.writeHeader();
        summary.writeStructureCandidate(feature(), caffeineFormula(), caffeineMatch(0.83), new CsiStructureSearchResult());

        int column = out.header.indexOf("TanimotoSimilarity");
        assertEquals(List.of("CSI:FingerIDScore", "TanimotoSimilarity"), out.header.subList(column - 1, column + 1));
        assertEquals(out.header.size(), out.rows.getFirst().size());
        assertEquals(0.83, out.rows.getFirst().get(column));
    }

    private static AlignedFeatures feature() {
        AlignedFeatures feature = new AlignedFeatures();
        feature.setAlignedFeatureId(1);
        feature.setCompoundId(2L);
        feature.setAverageMass(195.0877);
        feature.setExternalFeatureId("caffeine");
        return feature;
    }

    private static FormulaCandidate caffeineFormula() {
        return FormulaCandidate.builder()
                .formulaId(3)
                .formulaRank(1)
                .molecularFormula(MolecularFormula.parseOrThrow("C8H10N4O2"))
                .adduct(PrecursorIonType.fromString("[M+H]+"))
                .siriusScore(42.0)
                .build();
    }

    private static CsiStructureMatch caffeineMatch(double tanimotoSimilarity) {
        InChI inchi = new InChI("RYYVLZVUVIJVGH", "InChI=1S/C8H10N4O2/c1-10-4-9-6-5(10)7(13)12(3)8(14)11(6)2/h4H,1-3H3");
        CompoundCandidate compound = new CompoundCandidate(inchi, "caffeine", "CN1C=NC2=C1C(=O)N(C(=O)N2C)C",
                0, 0, -0.1, 0, new ArrayList<DBLink>(), null);
        CsiStructureMatch match = CsiStructureMatch.builder()
                .candidateInChiKey(inchi.key)
                .structureRank(1)
                .csiScore(-12.5)
                .tanimotoSimilarity(tanimotoSimilarity)
                .build();
        match.setCandidate(new FingerprintCandidate(compound, null));
        return match;
    }

    private static class RecordingWriter implements SummaryTableWriter {
        List<String> header;
        final List<List<Object>> rows = new ArrayList<>();

        @Override
        public void writeHeader(List<String> columns) {
            header = columns;
        }

        @Override
        public void writeRow(List<Object> row) {
            rows.add(row);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
