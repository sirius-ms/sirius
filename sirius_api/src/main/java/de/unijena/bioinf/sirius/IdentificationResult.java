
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

package de.unijena.bioinf.sirius;

import de.unijena.bioinf.ChemistryBase.algorithm.scoring.FormulaScore;
import de.unijena.bioinf.ChemistryBase.algorithm.scoring.SScored;
import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.PrecursorIonType;
import de.unijena.bioinf.ChemistryBase.ms.ft.FTree;

import java.util.Comparator;

//this is basically just a scored tree
public final class IdentificationResult extends SScored<FTree, FormulaScore> implements Cloneable {

    /**
     * Best result first. Results with exactly the same score, e.g. the adducts resolved from one tree, are ordered
     * by the simpler ion type first ({@link PrecursorIonType#ionTypeComparator}) and then by formula, so that the
     * order does not depend on the order in which the results were produced.
     */
    public static final Comparator<IdentificationResult> RANKING =
            Comparator.comparingDouble(IdentificationResult::getScore).reversed()
                    .thenComparing(IdentificationResult::getPrecursorIonType)
                    .thenComparing(r -> r.getMolecularFormula().toString());
    /*
    normalized SIRIUS score. This is stored in the IdentificationResult after tree computations to assign it to the FormulaCandidate
     */
    private double normalizedScore = Double.NaN;

    public IdentificationResult(IdentificationResult ir) {
        this(ir.getCandidate(), ir.getScoreObject());
    }

    public IdentificationResult(FTree tree, FormulaScore score) {
        super(tree, score);
    }

    void setNormalizedScore(double normalizedScore) {
        this.normalizedScore = normalizedScore;
    }

    public double getNormalizedScore() {
        return normalizedScore;
    }

    public MolecularFormula getMolecularFormula() {
        return getTree().getRoot().getFormula();
    }

    public PrecursorIonType getPrecursorIonType() {
        return getResolvedTree().getAnnotationOrThrow(PrecursorIonType.class);
    }

    public FTree getTree() {
        return getCandidate();
    }

    @Deprecated
    public FTree getRawTree() {
        return getTree();
    }

    //this is also called neutralizedTree
    @Deprecated
    public FTree getResolvedTree() {
        return getTree();
    }

    @Deprecated
    public FTree getStandardTree() {
        return getTree();
    }

    @Deprecated
    public FTree getBeautifulTree() {
        return getTree();
    }

    /**
     * true if a beautiful (bigger, better explaining spectrum) tree is available
     */
    @Deprecated
    public boolean isBeautiful() {
        return true;
    }

    public IdentificationResult clone() {
        return new IdentificationResult(new FTree(getTree()), getScoreObject());
    }

    public String toString() {
        return getMolecularFormula() + " with score " + getScore();
    }

    public FTreeMetricsHelper newMetricsHelper() {
        return new FTreeMetricsHelper(getTree());
    }
}
