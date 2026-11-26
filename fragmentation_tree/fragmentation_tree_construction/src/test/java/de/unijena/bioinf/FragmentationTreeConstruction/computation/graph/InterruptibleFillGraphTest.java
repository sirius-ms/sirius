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

package de.unijena.bioinf.FragmentationTreeConstruction.computation.graph;

import de.unijena.bioinf.ChemistryBase.chem.*;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.ft.FGraph;
import de.unijena.bioinf.ChemistryBase.ms.ft.Fragment;
import de.unijena.bioinf.ChemistryBase.ms.ft.Loss;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.Decomposition;
import de.unijena.bioinf.MassDecomposer.Chemistry.MassToFormulaDecomposer;
import de.unijena.bioinf.jjobs.InterruptionCheck;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import de.unijena.bioinf.sirius.annotations.DecompositionList;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Building a fragmentation graph must call the interruption check while it runs, so that a cancelled or timed-out
 * job stops before the graph is complete, and must build the same graph as without a check.
 */
class InterruptibleFillGraphTest {
    private static final Ionization PROTONATION = PrecursorIonType.fromString("[M+H]+").getIonization();
    // fragments of reserpine, C33H40N2O9, [M+H]+ 609.2807
    private static final MolecularFormula PRECURSOR = MolecularFormula.parseOrThrow("C33H40N2O9");
    private static final String[] FRAGMENTS = {"C23H30N2O5", "C22H26N2O3", "C13H14N2O", "C12H10N2", "C10H10O4", "C10H10O3", "C9H8O3", "C8H8O"};

    @Test
    void buildsTheSameGraphAsWithoutCheck() throws InterruptedException {
        ProcessedInput input = input();
        AtomicInteger checks = new AtomicInteger();
        List<String> withCheck = edges(build(input, checks::incrementAndGet));
        List<String> withoutCheck = edges(new SubFormulaGraphBuilder(true).fillGraph(input, root(input), Set.of(PROTONATION), (in, g, parent, child) -> false));
        assertTrue(withoutCheck.size() > 100, "the graph needs many edges, has " + withoutCheck.size());
        assertEquals(withoutCheck, withCheck);
        assertTrue(checks.get() > 10, "the check must run while the graph is built, ran " + checks.get() + " times");
    }

    @Test
    void stopsWhenTheCheckThrows() {
        ProcessedInput input = input();
        AtomicInteger checks = new AtomicInteger();
        assertThrows(InterruptedException.class, () -> build(input, () -> {
            if (checks.incrementAndGet() == 5) throw new InterruptedException();
        }));
        assertEquals(5, checks.get());
    }

    private static FGraph build(ProcessedInput input, InterruptionCheck check) throws InterruptedException {
        return new SubFormulaGraphBuilder(true).fillGraph(input, root(input), Set.of(PROTONATION), (in, g, parent, child) -> false, check);
    }

    private static FGraph root(ProcessedInput input) {
        SubFormulaGraphBuilder builder = new SubFormulaGraphBuilder(true);
        return builder.addRoot(builder.initializeEmptyGraph(input), input.getParentPeak(),
                List.of(new Decomposition(PRECURSOR, PROTONATION, 0d)));
    }

    private static List<String> edges(FGraph graph) {
        List<String> edges = new ArrayList<>();
        for (Fragment f : graph)
            for (Loss loss : f.getOutgoingEdges())
                edges.add(f.getVertexId() + " " + f.getFormula() + " > " + loss.getTarget().getVertexId() + " " + loss.getTarget().getFormula());
        return edges;
    }

    /** Peaks of reserpine fragments, each decomposed over CHNOPS, so every peak has many candidate formulas. */
    private static ProcessedInput input() {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        ProcessedInput input = new ProcessedInput(experiment, experiment);
        MassToFormulaDecomposer decomposer = new MassToFormulaDecomposer(new ChemicalAlphabet(PeriodicTable.getInstance().getAllByName("C", "H", "N", "O", "P", "S")));
        FormulaConstraints constraints = new FormulaConstraints("CHNOPS");
        List<Double> masses = new ArrayList<>();
        for (String fragment : FRAGMENTS) masses.add(PROTONATION.addToMass(MolecularFormula.parseOrThrow(fragment).getMass()));
        masses.sort(Double::compare);
        masses.add(PROTONATION.addToMass(PRECURSOR.getMass()));
        List<ProcessedPeak> peaks = new ArrayList<>();
        var decompositionLists = input.addPeakAnnotation(DecompositionList.class);
        for (int i = 0; i < masses.size(); ++i) {
            ProcessedPeak peak = new ProcessedPeak();
            peak.setIndex(i);
            peak.setMass(masses.get(i));
            peak.setRelativeIntensity(1d / (1 + i % 4));
            peaks.add(peak);
            List<Decomposition> decompositions = new ArrayList<>();
            for (MolecularFormula formula : decomposer.decomposeToFormulas(masses.get(i), PROTONATION, 0.01, constraints))
                decompositions.add(new Decomposition(formula, PROTONATION, 0d));
            decompositionLists.set(peak, new DecompositionList(decompositions));
        }
        input.setMergedPeaks(peaks);
        input.setParentPeak(peaks.getLast());
        return input;
    }
}
