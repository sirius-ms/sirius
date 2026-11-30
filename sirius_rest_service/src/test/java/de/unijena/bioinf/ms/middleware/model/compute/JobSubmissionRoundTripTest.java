/*
 *  This file is part of the SIRIUS Software for analyzing MS and MS/MS data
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

package de.unijena.bioinf.ms.middleware.model.compute;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.unijena.bioinf.ms.middleware.api.RestApiTypes;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The usual SDK workflow: fetch the default job config, send it back. The server must then run with exactly the
 * defaults it handed out, for every tool. #1129: ZODIAC and SIRIUS settings came back as -1/NaN/0 placeholders.
 */
class JobSubmissionRoundTripTest {

    private static final JsonMapper MAPPER = RestApiTypes.shippedRestMapper();

    @Test
    void defaultJobConfigSentBackRunsWithTheSameSettings() {
        JobSubmission handedOut = JobSubmission.createDefaultInstance(true, false);
        JobSubmission sentBack = MAPPER.readValue(MAPPER.writeValueAsString(handedOut), JobSubmission.class);
        assertSameSettings(handedOut, sentBack);
    }

    /**
     * A preset saved by a client arrives through the REST mapper (Jackson 3), but JobConfigService writes and reads
     * the preset file with a plain Jackson 2 ObjectMapper. The settings must survive both.
     */
    @Test
    void savedPresetKeepsItsSettings() throws Exception {
        JobSubmission handedOut = JobSubmission.createDefaultInstance(true, false);
        JobSubmission received = MAPPER.readValue(MAPPER.writeValueAsString(handedOut), JobSubmission.class);

        // the mapper JobConfigService uses for preset files
        ObjectMapper presetFileMapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        JobSubmission loaded = presetFileMapper.readValue(
                presetFileMapper.writerWithDefaultPrettyPrinter().writeValueAsString(received), JobSubmission.class);
        assertSameSettings(handedOut, loaded);
    }

    private static void assertSameSettings(JobSubmission sent, JobSubmission arrived) {
        Map<String, String> expected = new TreeMap<>(sent.asCombinedConfigMap(false));
        Map<String, String> actual = new TreeMap<>(arrived.asCombinedConfigMap(false));
        assertEquals(expected, actual, () -> "settings changed on the way in:\n  " + expected.entrySet().stream()
                .filter(e -> !e.getValue().equals(actual.get(e.getKey())))
                .map(e -> e.getKey() + ": sent " + e.getValue() + ", server runs " + actual.get(e.getKey()))
                .collect(Collectors.joining("\n  ")));
    }
}
