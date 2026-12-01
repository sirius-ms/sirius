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

package de.unijena.bioinf.ms.middleware.api;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.objenesis.ObjenesisStd;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The REST layer writes responses with Jackson 3, but SIRIUS's own clients (SDK, GUI) read them with Jackson 2,
 * and the API contract was built on Jackson 2 output. For every class a controller can return, an instance with
 * a non-default value in every field is written by both and the JSON must be identical.
 * <p>
 * Instances are created without constructors and filled by reflection, so the comparison does not depend on how
 * a class binds. Classes that fail to serialize under both mappers (e.g. getters that reject the synthetic
 * values) are not a difference and are skipped; the coverage check keeps that from hollowing out the test.
 */
class ResponseSerializationParityTest {

    private static final JsonMapper JACKSON3 = RestApiTypes.shippedRestMapper();
    private static final ObjectMapper JACKSON2 = RestApiTypes.jackson2BaselineMapper();
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd(true);
    private static final int MAX_DEPTH = 3;

    @Test
    void jackson3WritesWhatJackson2Wrote() throws Exception {
        assertSameOutput(type -> populate(type, 0), "with every field set");
    }

    /** every field null or 0: how absent values are written (nulls included or left out) */
    @Test
    void jackson3WritesEmptyObjectsLikeJackson2() throws Exception {
        assertSameOutput(OBJENESIS::newInstance, "with every field null or 0");
    }

    private static void assertSameOutput(java.util.function.Function<Class<?>, Object> instances, String variant) throws Exception {
        List<String> differences = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        int compared = 0, candidates = 0;
        for (Class<?> type : RestApiTypes.responseTypes()) {
            if (type.isEnum() || type.isInterface() || Modifier.isAbstract(type.getModifiers())) continue;
            candidates++;
            Object instance = instances.apply(type);
            String j2, j3;
            try {
                j2 = JACKSON2.writeValueAsString(instance);
            } catch (Exception e) {
                j2 = null;
            }
            try {
                j3 = JACKSON3.writeValueAsString(instance);
            } catch (Exception e) {
                j3 = null;
            }
            if (j2 == null && j3 == null) {
                skipped.add(type.getName());
                continue;
            }
            compared++;
            if (j2 == null || j3 == null) {
                differences.add(type.getName() + ": only " + (j2 == null ? "Jackson 3" : "Jackson 2") + " can write it");
                continue;
            }
            JsonNode t2 = JACKSON2.readTree(j2), t3 = JACKSON2.readTree(j3);
            if (!t2.equals(t3)) {
                List<String> paths = new ArrayList<>();
                diff("", t2, t3, paths);
                if (!paths.isEmpty()) differences.add(type.getName() + ":\n      " + String.join("\n      ", paths));
            }
        }
        final int comparedTypes = compared, candidateTypes = candidates;
        assertTrue(comparedTypes >= candidateTypes * 0.8, () -> "only " + comparedTypes + " of " + candidateTypes
                + " response types could be written " + variant + ", skipped: " + skipped);
        assertTrue(differences.isEmpty(), () -> "Jackson 3 writes these responses (" + variant + ") differently than Jackson 2:\n  "
                + String.join("\n  ", differences));
    }

    private static void diff(String path, JsonNode a, JsonNode b, List<String> out) {
        if (a == null || b == null || a.getNodeType() != b.getNodeType()) {
            out.add(path + ": Jackson 2 " + a + " | Jackson 3 " + b);
        } else if (a.isObject()) {
            Set<String> names = new TreeSet<>();
            a.fieldNames().forEachRemaining(names::add);
            b.fieldNames().forEachRemaining(names::add);
            for (String n : names) if (!Objects.equals(a.get(n), b.get(n))) diff(path + "." + n, a.get(n), b.get(n), out);
        } else if (a.isArray() && a.size() == b.size()) {
            for (int i = 0; i < a.size(); i++) if (!a.get(i).equals(b.get(i))) diff(path + "[" + i + "]", a.get(i), b.get(i), out);
        } else if (!a.equals(b) && !isSqlDateWrittenAsDateTime(a, b)) {
            out.add(path + ": Jackson 2 " + a + " | Jackson 3 " + b);
        }
    }

    /**
     * Known and kept: Jackson 2 wrote a java.sql.Date as a plain date ("2023-11-14"), Jackson 3 writes it as a
     * date-time ("2023-11-14T22:13:20.000Z"). The OpenAPI spec documents these properties (Subscription.startDate,
     * expirationDate) as format date-time, so Jackson 3 matches the contract, the Java SDK parses both forms, and
     * this output has shipped since 6.3.5.
     */
    private static boolean isSqlDateWrittenAsDateTime(JsonNode jackson2, JsonNode jackson3) {
        return jackson2.isTextual() && jackson3.isTextual() && jackson2.asText().matches("\\d{4}-\\d{2}-\\d{2}")
                && jackson3.asText().startsWith(jackson2.asText() + "T");
    }

    private static Object populate(Class<?> type, int depth) {
        Object instance = OBJENESIS.newInstance(type);
        for (Field f : RestApiTypes.allFields(type)) {
            if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
            Object value = valueFor(f.getType(), f.getGenericType(), depth);
            if (value == null) continue;
            try {
                f.setAccessible(true);
                f.set(instance, value);
            } catch (Exception ignored) { // e.g. a final field the JVM refuses to write: keep the default
            }
        }
        return instance;
    }

    private static Object valueFor(Class<?> t, Type generic, int depth) {
        if (t == boolean.class || t == Boolean.class) return true;
        if (t == int.class || t == Integer.class) return 7;
        if (t == long.class || t == Long.class) return 7L;
        if (t == short.class || t == Short.class) return (short) 7;
        if (t == byte.class || t == Byte.class) return (byte) 7;
        if (t == double.class || t == Double.class) return 0.37;
        if (t == float.class || t == Float.class) return 0.37f;
        if (t == char.class || t == Character.class) return 'x';
        if (t == String.class) return "probe-7";
        if (t.isEnum()) {
            Object[] constants = t.getEnumConstants();
            return constants.length == 0 ? null : constants[constants.length - 1];
        }
        if (Date.class.isAssignableFrom(t)) { // java.util.Date and its java.sql subclasses
            try {
                return t.getConstructor(long.class).newInstance(1_700_000_000_000L);
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }
        if (t == java.time.Instant.class) return java.time.Instant.ofEpochMilli(1_700_000_000_000L);
        if (t.isArray()) {
            Object element = valueFor(t.getComponentType(), t.getComponentType(), depth + 1);
            if (element == null) return null;
            Object array = Array.newInstance(t.getComponentType(), 1);
            Array.set(array, 0, element);
            return array;
        }
        if (depth >= MAX_DEPTH) return null;
        if (List.class.isAssignableFrom(t) || Collection.class == t || Set.class.isAssignableFrom(t)) {
            Object element = elementValue(generic, 0, depth);
            if (element == null) return null;
            Collection<Object> c = Set.class.isAssignableFrom(t) ? new LinkedHashSet<>() : new ArrayList<>();
            c.add(element);
            return c;
        }
        if (Map.class.isAssignableFrom(t)) {
            Object value = elementValue(generic, 1, depth);
            if (value == null) return null;
            Map<Object, Object> m = new LinkedHashMap<>();
            m.put("probe-key", value);
            return m;
        }
        Class<?> concrete = concreteType(t);
        if (concrete != null && (concrete.getName().startsWith("de.unijena.") || concrete.getName().startsWith("io.sirius.")))
            return populate(concrete, depth + 1);
        return null;
    }

    private static Object elementValue(Type generic, int argument, int depth) {
        if (generic instanceof ParameterizedType p && p.getActualTypeArguments().length > argument) {
            Type arg = p.getActualTypeArguments()[argument];
            Class<?> raw = arg instanceof Class<?> c ? c : arg instanceof ParameterizedType pa ? (Class<?>) pa.getRawType() : null;
            if (raw != null) return valueFor(raw, arg, depth + 1);
        }
        return null;
    }

    private static Class<?> concreteType(Class<?> t) {
        if (!t.isInterface() && !Modifier.isAbstract(t.getModifiers())) return t;
        JsonSubTypes subTypes = t.getAnnotation(JsonSubTypes.class);
        if (subTypes != null && subTypes.value().length > 0) return subTypes.value()[0].value();
        return null;
    }
}
