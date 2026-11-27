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

import de.unijena.bioinf.ms.persistence.model.core.DataSource;
import de.unijena.bioinf.ms.persistence.model.core.feature.AlignedFeatures;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Features without an external ID get a mapping ID from their ID, the name of their source file and their name. The
 * stored source is no path of the computer that writes the summary: files uploaded over the API on Windows are stored
 * as {@code /C:/...}, which {@code Path.of} rejects on Windows (as in GitHub #287), and a source name may have no
 * extension.
 */
class SummaryTableMappingIdTest {

    @Test
    void windowsSourceWithLeadingSlashGivesTheFileName() {
        assertEquals("7_run1_caffeine", SummaryTable.getMappingIdOrFallback(feature("/C:/Users/me/data/run1.mzML")));
    }

    @Test
    void windowsSourceWithBackslashesGivesTheFileName() {
        assertEquals("7_run1_caffeine", SummaryTable.getMappingIdOrFallback(feature("C:\\Users\\me\\data\\run1.mzML")));
    }

    @Test
    void unixSourceGivesTheFileName() {
        assertEquals("7_run1.qc_caffeine", SummaryTable.getMappingIdOrFallback(feature("/home/me/data/run1.qc.mgf")));
    }

    @Test
    void sourceWithoutExtensionIsKeptWhole() {
        assertEquals("7_run1_caffeine", SummaryTable.getMappingIdOrFallback(feature("/home/me/data/run1")));
    }

    @Test
    void externalIdWins() {
        AlignedFeatures feature = feature("/C:/data/run1.mzML");
        feature.setExternalFeatureId("F123");
        assertEquals("F123", SummaryTable.getMappingIdOrFallback(feature));
    }

    private static AlignedFeatures feature(String source) {
        AlignedFeatures feature = new AlignedFeatures();
        feature.setAlignedFeatureId(7);
        feature.setName("caffeine");
        feature.setDataSource(DataSource.builder().source(source).format(DataSource.Format.MZML).build());
        return feature;
    }
}
