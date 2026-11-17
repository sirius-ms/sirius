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

package de.unijena.bioinf.FragmentationTreeConstruction.computation.graph;

import de.unijena.bioinf.ChemistryBase.chem.*;
import de.unijena.bioinf.ChemistryBase.ms.Deviation;
import de.unijena.bioinf.ChemistryBase.ms.MutableMs2Experiment;
import de.unijena.bioinf.ChemistryBase.ms.Peak;
import de.unijena.bioinf.ChemistryBase.ms.ft.FGraph;
import de.unijena.bioinf.ChemistryBase.ms.ft.Fragment;
import de.unijena.bioinf.ChemistryBase.ms.ft.Loss;
import de.unijena.bioinf.ChemistryBase.ms.ft.model.Decomposition;
import de.unijena.bioinf.MassDecomposer.Chemistry.MassToFormulaDecomposer;
import de.unijena.bioinf.sirius.ProcessedInput;
import de.unijena.bioinf.sirius.ProcessedPeak;
import de.unijena.bioinf.sirius.annotations.DecompositionList;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Skipping the decompositions of the parent peak must not change the graph: the same vertices and edges in the
 * same order, the same annotations, and the same calls of the loss validator.
 */
class SubFormulaGraphBuilderParentPeakTest {
    private static final Ionization PROTONATION = PrecursorIonType.fromString("[M+H]+").getIonization();
    private static final Deviation DEVIATION = new Deviation(10);
    // fragments of reserpine, C33H40N2O9, [M+H]+ 609.2807
    private static final String PRECURSOR = "C33H40N2O9";
    private static final String[] FRAGMENTS = {"C23H30N2O5", "C22H26N2O3", "C13H14N2O", "C12H10N2", "C10H10O4", "C10H10O3", "C9H8O3", "C8H8O"};

    @Test
    void shortcutBuildsTheSameGraphsForAllParentCandidates() {
        ProcessedInput input = input(false);
        List<Decomposition> parentCandidates = input.getPeakAnnotationOrThrow(DecompositionList.class).get(input.getParentPeak()).getDecompositions();
        assertTrue(parentCandidates.size() > 10, "parent peak needs many decompositions, has " + parentCandidates.size());
        int edges = 0;
        for (Decomposition root : parentCandidates) {
            List<String> legacy = build(new SubFormulaGraphBuilder(false), input, List.of(root), null);
            assertEquals(legacy, build(new SubFormulaGraphBuilder(true), input, List.of(root), null), root.toString());
            edges += legacy.stream().filter(s -> s.startsWith("E ")).count();
        }
        assertTrue(edges > 0, "the graphs must have edges, otherwise nothing was compared");
    }

    @Test
    void shortcutIsNotTakenWhenTheGraphAlreadyHasVerticesOfOtherPeaks() {
        // Parent decompositions only get vertices if they are lighter than the union of the roots and lie below a
        // non-root vertex of another peak. Starting from addRoot that never happens, so the shortcut always applies
        // there; this graph is prepared with several roots and a connected vertex above the parent peak.
        ProcessedInput input = input(true);
        List<Decomposition> parentCandidates = input.getPeakAnnotationOrThrow(DecompositionList.class).get(input.getParentPeak()).getDecompositions();
        List<Decomposition> roots = parentCandidates.subList(0, 4);
        MolecularFormula heavierFormula = MolecularFormula.parseOrThrow("C60H90N8O20P2S2");
        List<String> legacy = build(new SubFormulaGraphBuilder(false), input, roots, heavierFormula);
        long parentVerticesBelowHeavier = legacy.stream().filter(s -> s.startsWith("E heavier > color=" + input.getParentPeak().getIndex())).count();
        assertTrue(parentVerticesBelowHeavier > 0, "parent-peak decompositions must be added below the heavier vertex");
        assertEquals(legacy, build(new SubFormulaGraphBuilder(true), input, roots, heavierFormula));
    }

    /**
     * Pins the graphs fillGraph builds, including the order of every vertex's incoming and outgoing edges, so that changes to how edges are added cannot change the graph.
     */
    @Test
    void fillGraphBuildsThePinnedGraphs() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        int edges = 0;
        for (boolean withHeavierPeak : new boolean[]{false, true}) {
            ProcessedInput input = input(withHeavierPeak);
            List<Decomposition> parentCandidates = input.getPeakAnnotationOrThrow(DecompositionList.class).get(input.getParentPeak()).getDecompositions();
            List<List<Decomposition>> rootSets = new ArrayList<>();
            if (withHeavierPeak) rootSets.add(parentCandidates.subList(0, 4));
            else for (Decomposition root : parentCandidates) rootSets.add(List.of(root));
            for (List<Decomposition> roots : rootSets) {
                for (String line : build(new SubFormulaGraphBuilder(true), input, roots,
                        withHeavierPeak ? MolecularFormula.parseOrThrow("C60H90N8O20P2S2") : null, true)) {
                    if (line.startsWith("E ")) ++edges;
                    digest.update((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        }
        assertTrue(edges > 1000, "the graphs must have many edges, otherwise nothing was pinned: " + edges);
        assertEquals(PINNED_GRAPHS_SHA256, HexFormat.of().formatHex(digest.digest()));
    }

    private static final String PINNED_GRAPHS_SHA256 = "a2d7198f498ce25af03c5e3ce59a3cad55e29a96c7717a70827605d9fe257d96";

    private static List<String> build(SubFormulaGraphBuilder builder, ProcessedInput input, List<Decomposition> roots, MolecularFormula heavierVertex) {
        return build(builder, input, roots, heavierVertex, false);
    }

    private static List<String> build(SubFormulaGraphBuilder builder, ProcessedInput input, List<Decomposition> roots, MolecularFormula heavierVertex, boolean withIncomingEdges) {
        List<String> trace = new ArrayList<>();
        FGraph graph = builder.addRoot(builder.initializeEmptyGraph(input), input.getParentPeak(), roots);
        if (heavierVertex != null) {
            ProcessedPeak heavier = input.getMergedPeaks().getLast();
            Fragment vertex = graph.addFragment(heavierVertex, PROTONATION);
            vertex.setColor(heavier.getIndex());
            vertex.setPeakId(heavier.getIndex());
            // vertices without incoming edge count as roots and are ignored by fillGraph
            graph.addLoss(graph.getRoot(), vertex);
        }
        final int heavierColor = input.getMergedPeaks().getLast().getIndex();
        builder.fillGraph(input, graph, Set.of(PROTONATION), (in, g, parent, child) -> {
            trace.add("validate " + parent.getFormula() + " > " + child.getFormula());
            return child.getFormula().numberOfOxygens() == 3; // veto some edges to cover the validator
        });
        var decompositions = graph.getFragmentAnnotationOrThrow(Decomposition.class);
        var peaks = graph.getFragmentAnnotationOrThrow(Peak.class);
        for (Fragment f : graph) {
            Decomposition d = decompositions.get(f);
            Peak p = peaks.get(f);
            trace.add("V " + f.getVertexId() + " " + f.getFormula() + " " + f.getIonization() + " peak=" + f.getPeakId()
                    + (f.isRoot() ? " root" : "") + " " + (d == null ? "-" : d.getCandidate() + "/" + Double.doubleToLongBits(d.getScore()))
                    + " " + (p == null ? "-" : Double.doubleToLongBits(p.getMass())) + " color=" + f.getColor());
            for (Loss loss : f.getOutgoingEdges())
                trace.add("E " + (heavierVertex != null && f.getColor() == heavierColor ? "heavier" : f.getVertexId())
                        + " > color=" + loss.getTarget().getColor() + " " + loss.getTarget().getVertexId() + " " + loss.getFormula());
            if (withIncomingEdges)
                for (int k = 0; k < f.getInDegree(); ++k) {
                    Loss loss = f.getIncomingEdge(k);
                    trace.add("I " + f.getVertexId() + " < " + loss.getSource().getVertexId() + " " + loss.getFormula());
                }
        }
        return trace;
    }

    /**
     * Peaks of reserpine fragments plus noise peaks, each decomposed over CHNOPS like the preprocessing does, so the
     * parent peak has many candidate formulas.
     */
    private static ProcessedInput input(boolean withHeavierPeak) {
        MutableMs2Experiment experiment = new MutableMs2Experiment();
        experiment.setPrecursorIonType(PrecursorIonType.fromString("[M+H]+"));
        ProcessedInput input = new ProcessedInput(experiment, experiment);
        MassToFormulaDecomposer decomposer = new MassToFormulaDecomposer(new ChemicalAlphabet(PeriodicTable.getInstance().getAllByName("C", "H", "N", "O", "P", "S")));
        FormulaConstraints constraints = new FormulaConstraints("CHNOPS");

        List<Double> masses = new ArrayList<>();
        for (String fragment : FRAGMENTS) masses.add(PROTONATION.addToMass(MolecularFormula.parseOrThrow(fragment).getMass()));
        masses.add(171.0912); // noise
        masses.add(397.2338); // noise
        masses.sort(Double::compare);
        masses.add(PROTONATION.addToMass(MolecularFormula.parseOrThrow(PRECURSOR).getMass()));
        if (withHeavierPeak)
            masses.add(PROTONATION.addToMass(MolecularFormula.parseOrThrow(PRECURSOR).add(MolecularFormula.parseOrThrow("H2O")).getMass()));

        List<ProcessedPeak> peaks = new ArrayList<>();
        var decompositionLists = input.addPeakAnnotation(DecompositionList.class);
        for (int i = 0; i < masses.size(); ++i) {
            ProcessedPeak peak = new ProcessedPeak();
            peak.setIndex(i);
            peak.setMass(masses.get(i));
            peak.setRelativeIntensity(1d / (1 + i % 4));
            peaks.add(peak);
            List<Decomposition> decompositions = new ArrayList<>();
            // the peak above the parent only carries the vertex added in build(); fillGraph asserts that no
            // decomposition lies above a vertex of the parent peak
            if (!(withHeavierPeak && i == masses.size() - 1))
                for (MolecularFormula formula : decomposer.decomposeToFormulas(masses.get(i), PROTONATION, DEVIATION, constraints))
                    decompositions.add(new Decomposition(formula, PROTONATION, -formula.numberOfHydrogens() / 100d));
            decompositionLists.set(peak, new DecompositionList(decompositions));
        }
        input.setMergedPeaks(peaks);
        input.setParentPeak(peaks.get(masses.size() - (withHeavierPeak ? 2 : 1)));
        return input;
    }
}
