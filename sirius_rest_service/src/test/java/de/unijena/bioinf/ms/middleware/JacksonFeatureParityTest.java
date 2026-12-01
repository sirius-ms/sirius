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

package de.unijena.bioinf.ms.middleware;

import de.unijena.bioinf.ms.middleware.api.RestApiTypes;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compares every feature flag of the REST mapper (Spring Boot 4, Jackson 3, shipped application.properties)
 * with the mapper the REST layer ran before the switch to Spring Boot 4 (Spring Boot 3, Jackson 2, no
 * {@code spring.jackson.*} settings). The API contract was built against the latter.
 * <p>
 * Every flag whose value differs must be decided: either pinned back to its Jackson 2 value in
 * application.properties, or listed in {@link #KEPT_JACKSON3_VALUES} with the reason why the Jackson 3 value
 * is safe. Flags that only exist in Jackson 3 are snapshotted in {@link #JACKSON3_ONLY_VALUES}. A Spring
 * Boot or Jackson update that changes any of this fails here instead of silently changing the API (#1129:
 * ALLOW_FINAL_FIELDS_AS_MUTATORS flipped and request values were dropped without an error).
 */
class JacksonFeatureParityTest {

    /** flags that differ from the Jackson 2 baseline on purpose, with the reason */
    private static final Map<String, String> KEPT_JACKSON3_VALUES = Map.ofEntries(
            Map.entry("FAIL_ON_NULL_FOR_PRIMITIVES", "deliberate: an omitted mandatory primitive is rejected instead of "
                    + "becoming 0/false, see application.properties and RequestPrimitiveContractTest"),
            Map.entry("FAIL_ON_TRAILING_TOKENS", "stricter: content after the JSON value is rejected, no valid request changes"),
            Map.entry("FAIL_ON_EMPTY_BEANS", "an empty bean is written as {} instead of failing the response with a 500"),
            Map.entry("COMBINE_UNICODE_SURROGATES_IN_UTF8", "same characters, written as one 4-byte UTF-8 sequence instead of an escaped surrogate pair"),
            Map.entry("USE_FAST_DOUBLE_PARSER", "parses to the same values, only faster"),
            Map.entry("USE_FAST_BIG_NUMBER_PARSER", "parses to the same values, only faster"),
            Map.entry("STRIP_TRAILING_BIGDECIMAL_ZEROES", "only affects BigDecimal values inside JsonNode trees"),
            Map.entry("FAIL_ON_ORDER_MAP_BY_INCOMPARABLE_KEY", "only active with ORDER_MAP_ENTRIES_BY_KEYS, which is off"),
            Map.entry("ALLOW_VOID_VALUED_PROPERTIES", "only affects properties of type Void"),
            Map.entry("FIX_FIELD_NAME_UPPER_CASE_PREFIX", "no REST field is named like xValue, guarded by RestTypeHazardTest"),
            Map.entry("USE_GETTERS_AS_SETTERS", "no request collection is filled through its getter only, guarded by RestTypeHazardTest")
    );

    /** flags without a Jackson 2 counterpart: snapshot of the values the REST layer runs with */
    private static final Map<String, Boolean> JACKSON3_ONLY_VALUES = Map.ofEntries(
            Map.entry("ALLOW_UNQUOTED_PROPERTY_NAMES", false),
            Map.entry("ALWAYS_ALLOW_STRINGIFIED_DATE_TIMESTAMPS", false),
            Map.entry("APPLY_JSON_INCLUDE_FOR_CONTAINERS", false),
            Map.entry("DETECT_PARAMETER_NAMES", true),
            Map.entry("IGNORE_ABSTRACT_TYPES_FOR_DEDUCTION", true),
            Map.entry("INFER_RECORD_GETTERS_FROM_COMPONENTS_ONLY", false),
            Map.entry("NORMALIZE_DESERIALIZED_ZONE_ID", true),
            Map.entry("ONE_BASED_MONTHS", true),
            Map.entry("QUOTE_PROPERTY_NAMES", true),
            Map.entry("TRUNCATE_TO_MSECS_ON_READ", false),
            Map.entry("TRUNCATE_TO_MSECS_ON_WRITE", false),
            Map.entry("USE_NULL_FOR_EMPTY_UNWRAPPED", false),
            Map.entry("USE_NULL_FOR_MISSING_REFERENCE_VALUES", false),
            Map.entry("USE_TIME_ZONE_FOR_LENIENT_DATE_PARSING", false),
            Map.entry("WRAPPERS_DEFAULT_TO_NULL", false),
            Map.entry("WRITE_UTC_AS_OFFSET", false)
    );

    @Test
    void restMapperMatchesJackson2BaselineOrDocumentsWhyNot() {
        Map<String, Boolean> jackson3 = jackson3Features(RestApiTypes.shippedRestMapper());
        Map<String, Boolean> jackson2 = jackson2BaselineFeatures();

        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, Boolean> e : jackson3.entrySet()) {
            String name = e.getKey();
            Boolean baseline = jackson2.get(name);
            if (baseline == null) {
                Boolean expected = JACKSON3_ONLY_VALUES.get(name);
                if (!e.getValue().equals(expected))
                    problems.add("%s (Jackson 3 only) is %s, snapshot says %s: decide whether the new value is safe"
                            .formatted(name, e.getValue(), expected));
            } else if (!baseline.equals(e.getValue())) {
                if (!KEPT_JACKSON3_VALUES.containsKey(name))
                    problems.add(("%s is %s, but was %s before the switch to Jackson 3: pin it to %s in application.properties "
                            + "or document in KEPT_JACKSON3_VALUES why the new value is safe").formatted(name, e.getValue(), baseline, baseline));
            } else if (KEPT_JACKSON3_VALUES.containsKey(name)) {
                problems.add(name + " no longer differs from the Jackson 2 baseline: remove it from KEPT_JACKSON3_VALUES");
            }
        }
        for (String name : JACKSON3_ONLY_VALUES.keySet())
            if (!jackson3.containsKey(name) || jackson2.containsKey(name))
                problems.add(name + " is no longer a Jackson 3 only flag: update JACKSON3_ONLY_VALUES");

        assertTrue(problems.isEmpty(), () -> "REST mapper differs from the Jackson 2 baseline:\n  " + String.join("\n  ", problems));
    }

    private static Map<String, Boolean> jackson3Features(tools.jackson.databind.json.JsonMapper mapper) {
        Map<String, Boolean> values = new TreeMap<>();
        for (Class<?> e : List.of(
                tools.jackson.databind.MapperFeature.class, tools.jackson.databind.DeserializationFeature.class,
                tools.jackson.databind.SerializationFeature.class, tools.jackson.databind.cfg.EnumFeature.class,
                tools.jackson.databind.cfg.DateTimeFeature.class, tools.jackson.databind.cfg.JsonNodeFeature.class,
                tools.jackson.core.StreamReadFeature.class, tools.jackson.core.StreamWriteFeature.class,
                tools.jackson.core.json.JsonReadFeature.class, tools.jackson.core.json.JsonWriteFeature.class))
            for (Object feature : e.getEnumConstants())
                values.put(((Enum<?>) feature).name(), isEnabled(feature, mapper, mapper.deserializationConfig(),
                        mapper.serializationConfig(), mapper.tokenStreamFactory()));
        return values;
    }

    private static Map<String, Boolean> jackson2BaselineFeatures() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = RestApiTypes.jackson2BaselineMapper();
        Map<String, Boolean> values = new TreeMap<>();
        for (Class<?> e : List.of(
                com.fasterxml.jackson.databind.MapperFeature.class, com.fasterxml.jackson.databind.DeserializationFeature.class,
                com.fasterxml.jackson.databind.SerializationFeature.class, com.fasterxml.jackson.databind.cfg.EnumFeature.class,
                com.fasterxml.jackson.databind.cfg.JsonNodeFeature.class,
                com.fasterxml.jackson.core.StreamReadFeature.class, com.fasterxml.jackson.core.StreamWriteFeature.class,
                com.fasterxml.jackson.core.json.JsonReadFeature.class, com.fasterxml.jackson.core.json.JsonWriteFeature.class))
            for (Object feature : e.getEnumConstants()) {
                Object queried = feature;
                try { // Jackson 2 maps its stream and JSON read/write features onto parser/generator features
                    queried = feature.getClass().getMethod("mappedFeature").invoke(feature);
                } catch (NoSuchMethodException ignored) {
                } catch (ReflectiveOperationException ex) {
                    throw new IllegalStateException(ex);
                }
                values.put(((Enum<?>) feature).name(), isEnabled(queried, mapper, mapper.getDeserializationConfig(),
                        mapper.getSerializationConfig(), mapper.getFactory()));
            }
        return values;
    }

    /** the features live on different objects in each version, so ask whichever accepts the feature type */
    private static boolean isEnabled(Object feature, Object... holders) {
        for (Object holder : holders)
            for (Method m : holder.getClass().getMethods())
                if (m.getName().equals("isEnabled") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(feature)) {
                    try {
                        return (Boolean) m.invoke(holder, feature);
                    } catch (ReflectiveOperationException ex) {
                        throw new IllegalStateException("Cannot read " + feature, ex);
                    }
                }
        throw new IllegalStateException("No holder accepts feature " + feature.getClass().getName() + "." + feature);
    }
}
