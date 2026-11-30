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

package de.unijena.bioinf.FragmentationTreeConstruction.computation.scoring;

import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PeriodicTable;
import de.unijena.bioinf.ChemistryBase.chem.TableSelection;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The common loss score also scores the loss with every H replaced by F. A loss of hydrogens only, whose table
 * selection does not contain F, lost its hydrogens in that substitution: an empty formula of mass 0, which the loss
 * size scorer scores NaN. The tree computation then stopped with "Loss H (...) was scored NaN (CommonLossEdgeScorer =
 * NaN)" (GitLab #1131).
 */
class CommonLossEdgeScorerFluorineSubstitutionTest {

    /**
     * a loss of the given hydrogens in a selection of the elements of a Mg fragment, which has no F
     */
    private static MolecularFormula hydrogensInSelectionWithoutFluorine(int hydrogens) {
        PeriodicTable table = PeriodicTable.getInstance();
        String[] symbols = {"H", "C", "N", "O", "Mg"};
        TableSelection selection = new TableSelection(table, Arrays.asList(table.getAllByName(symbols)), true);
        short[] buffer = new short[selection.size()];
        buffer[selection.indexOf(table.getByName("H"))] = (short) hydrogens;
        return MolecularFormula.fromCompomer(selection, buffer);
    }

    @Test
    void hydrogenLossScoresTheSameWhateverItsSelection() {
        CommonLossEdgeScorer scorer = new CommonLossEdgeScorer();
        scorer.setLossSizeScorer(new LossSizeScorer());

        for (String loss : new String[]{"H", "H2"}) {
            double expected = scorer.score(MolecularFormula.parseOrThrow(loss));
            double scored = scorer.score(hydrogensInSelectionWithoutFluorine(loss.equals("H") ? 1 : 2));
            assertEquals(expected, scored, 1e-9, "loss " + loss + " in a selection without F");
        }
    }
}
