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

package de.unijena.bioinf.ChemistryBase.ms.ft;

import de.unijena.bioinf.ChemistryBase.chem.MolecularFormula;
import de.unijena.bioinf.ChemistryBase.chem.Charge;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The root of a fragmentation graph built for a large bottom-up formula candidate can get more than
 * {@link Short#MAX_VALUE} edges (#1117), so the degree of a fragment must not be limited to a short.
 */
public class FragmentDegreeTest {

    private static final int MORE_EDGES_THAN_A_SHORT_HOLDS = Short.MAX_VALUE + 10;

    @Test
    public void rootKeepsAllOutgoingEdgesBeyondShortRange() {
        final FGraph graph = new FGraph();
        final Fragment root = graph.addRootVertex(MolecularFormula.parseOrThrow("C62H95N14O24P3S3"), new Charge(1));
        final Fragment[] children = new Fragment[MORE_EDGES_THAN_A_SHORT_HOLDS];
        for (int i = 0; i < children.length; ++i) {
            children[i] = graph.addFragment(MolecularFormula.emptyFormula(), new Charge(1));
            graph.addNewLoss(root, children[i]);
        }

        assertEquals(MORE_EDGES_THAN_A_SHORT_HOLDS, root.getOutDegree());
        for (int i = 0; i < children.length; ++i) {
            final Loss loss = root.getOutgoingEdge(i);
            assertSame(children[i], loss.getTarget());
            assertEquals(i, loss.sourceEdgeOffset);
        }
    }

    @Test
    public void fragmentKeepsAllIncomingEdgesBeyondShortRange() {
        final FGraph graph = new FGraph();
        final Fragment target = graph.addFragment(MolecularFormula.emptyFormula(), new Charge(1));
        final Fragment[] parents = new Fragment[MORE_EDGES_THAN_A_SHORT_HOLDS];
        for (int i = 0; i < parents.length; ++i) {
            parents[i] = graph.addFragment(MolecularFormula.emptyFormula(), new Charge(1));
            graph.addNewLoss(parents[i], target);
        }

        assertEquals(MORE_EDGES_THAN_A_SHORT_HOLDS, target.getInDegree());
        for (int i = 0; i < parents.length; ++i) {
            final Loss loss = target.getIncomingEdge(i);
            assertSame(parents[i], loss.getSource());
            assertEquals(i, loss.targetEdgeOffset);
        }
    }

    @Test
    public void deletingAnEdgeBeyondShortRangeKeepsOffsetsConsistent() {
        final FGraph graph = new FGraph();
        final Fragment root = graph.addRootVertex(MolecularFormula.parseOrThrow("C62H95N14O24P3S3"), new Charge(1));
        for (int i = 0; i < MORE_EDGES_THAN_A_SHORT_HOLDS; ++i) {
            graph.addNewLoss(root, graph.addFragment(MolecularFormula.emptyFormula(), new Charge(1)));
        }

        graph.deleteLoss(root.getOutgoingEdge(Short.MAX_VALUE + 1));

        assertEquals(MORE_EDGES_THAN_A_SHORT_HOLDS - 1, root.getOutDegree());
        for (int i = 0; i < root.getOutDegree(); ++i) {
            assertEquals(i, root.getOutgoingEdge(i).sourceEdgeOffset);
        }
    }

    @Test
    public void colorAndPeakIdAcceptTheShortRange() {
        final Fragment fragment = new Fragment(0);
        fragment.setColor(Short.MAX_VALUE);
        fragment.setPeakId(Short.MAX_VALUE);
        assertEquals(Short.MAX_VALUE, fragment.getColor());
        assertEquals(Short.MAX_VALUE, fragment.getPeakId());
    }

    @Test
    public void colorBeyondShortRangeFailsInsteadOfWrapping() {
        final Fragment fragment = new Fragment(0);
        assertThrows(IllegalArgumentException.class, () -> fragment.setColor(Short.MAX_VALUE + 1));
    }

    @Test
    public void peakIdBeyondShortRangeFailsInsteadOfWrapping() {
        final Fragment fragment = new Fragment(0);
        assertThrows(IllegalArgumentException.class, () -> fragment.setPeakId(Short.MAX_VALUE + 1));
    }
}
