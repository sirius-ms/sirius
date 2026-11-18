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

package de.unijena.bioinf.FragmentationTreeConstruction.computation.scoring;

import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A {@link CommonFragmentsScore.LossCombinator} extends the common fragments by fragment + loss; it must not
 * replace them. The combinator returns only the combinations, so the scorer has to keep the common fragments
 * themselves, as {@link CommonLossEdgeScorer} does for its common losses.
 */
class CommonFragmentsScoreRecombinationTest {

    private static final double PENALTY = -2d;

    @Test
    void commonFragmentsKeepTheirOwnScoreWithALossCombinator() {
        CommonFragmentsScore scorer = withCombinator(Map.of("C3H9Si", 5.5, "C4H9", 1.5), 0d);
        assertEquals(5.5, score(scorer, "C3H9Si"), 0d);
        assertEquals(1.5, score(scorer, "C4H9"), 0d, "scores below the penalty have no combination, but still count themselves");
    }

    @Test
    void combinatorStillAddsFragmentPlusLoss() {
        CommonFragmentsScore scorer = withCombinator(Map.of("C3H9Si", 5.5, "C4H9", 1.5), 0d);
        assertEquals(5.5 + PENALTY, score(scorer, "C4H11Si"), 1e-12, "C3H9Si + CH2");
        assertEquals(0d, score(scorer, "C5H11"), 0d, "C4H9 + CH2 would score below zero and is not added");
        assertEquals(0d, score(scorer, "C6H6"), 0d, "in neither list");
    }

    @Test
    void aCombinationWinsOnlyWhereItScoresHigherThanTheCommonFragment() {
        // C4H11Si is a common fragment and also C3H9Si + CH2, which scores 5.5 - 2 = 3.5
        assertEquals(3.5, score(withCombinator(Map.of("C3H9Si", 5.5, "C4H11Si", 1.0), 0d), "C4H11Si"), 1e-12);
        assertEquals(4.0, score(withCombinator(Map.of("C3H9Si", 5.5, "C4H11Si", 4.0), 0d), "C4H11Si"), 0d);
    }

    @Test
    void fragmentsAddedAfterTheCombinationWasComputedApply() {
        // the plugins add common fragments to a scorer whose combinations may already be cached
        CommonFragmentsScore scorer = withCombinator(Map.of("C3H9Si", 5.5), 0.25d);
        score(scorer, "C3H9Si");
        scorer.addCommonFragment(MolecularFormula.parseOrThrow("C5H11N"), 1.0);
        assertEquals(1.0, score(scorer, "C5H11N"), 0d);
        assertEquals(5.5, score(scorer, "C3H9Si"), 0d);
        assertEquals(1.0 - 0.25, scorer.score(MolecularFormula.parseOrThrow("C5H11N")), 1e-12,
                "the formula scorer path subtracts the normalization");
    }

    private static CommonFragmentsScore withCombinator(Map<String, Double> commonFragments, double normalization) {
        HashMap<MolecularFormula, Double> map = new HashMap<>();
        commonFragments.forEach((formula, score) -> map.put(MolecularFormula.parseOrThrow(formula), score));
        CommonFragmentsScore scorer = new CommonFragmentsScore(map, normalization);
        scorer.setRecombinator(new CommonFragmentsScore.LossCombinator(PENALTY, List.of(MolecularFormula.parseOrThrow("CH2"))));
        return scorer;
    }

    private static double score(CommonFragmentsScore scorer, String formula) {
        return scorer.score(MolecularFormula.parseOrThrow(formula), null, null, null, null);
    }
}
