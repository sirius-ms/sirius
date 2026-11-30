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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A value a client sends must arrive. For every class a request body can reach, a non-default value is sent
 * for each field of a simple type (primitives, boxes, strings, enums, and lists or sets of those), and the
 * deserialized object must hold it. Both boolean values are sent, so a constructor that hard-codes one of
 * them is caught.
 * <p>
 * #1129: Jackson 3 stopped writing final fields, so the ZODIAC and SIRIUS settings a client sent were replaced
 * by -1/NaN/0 placeholders without any error.
 */
class RequestValueArrivalTest {

    /**
     * The shipped REST mapper with FAIL_ON_NULL_FOR_PRIMITIVES relaxed, which only matters for the fallback that
     * sends one field at a time: there an omitted creator primitive must not abort the probe. Everything that
     * decides whether a sent value arrives (visibility, creators, final-field handling) is unchanged.
     */
    private static final JsonMapper MAPPER = RestApiTypes.shippedRestMapper().rebuild()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    @Test
    void sentValuesArrive() {
        List<String> lost = new ArrayList<>();
        int probed = 0;
        for (Class<?> type : RestApiTypes.requestTypes()) {
            if (type.isEnum() || type.isInterface() || Modifier.isAbstract(type.getModifiers())) continue;
            List<Field> fields = probedFields(type);
            if (fields.isEmpty()) continue;
            for (boolean flip : new boolean[]{false, true}) {
                Map<Field, String> received = deserialize(type, fields, flip);
                for (Field f : fields) {
                    if (flip && !isBoolean(f)) continue;
                    probed++;
                    String sent = expected(f, flip);
                    String got = received.get(f);
                    if (!sent.equals(got))
                        lost.add("%s.%s%s: sent %s, received %s".formatted(type.getName(), f.getName(),
                                Modifier.isFinal(f.getModifiers()) ? " [final]" : "", sent, got));
                }
            }
        }
        assertTrue(probed > 100, "only " + probed + " request fields probed - did the request type scan break?");
        assertTrue(lost.isEmpty(), () -> "Values sent in a request do not arrive:\n  " + String.join("\n  ", lost));
    }

    /**
     * What a client leaves out must get the same default as before the switch to Jackson 3. Jackson 3 prefers
     * constructors more eagerly, and a constructor does not run field initialisers, so an omitted property can
     * silently lose its documented default. Every request class is read from {@code {}} by both mappers and
     * the resulting objects must agree field by field.
     * <p>
     * A class that Jackson 3 rejects only because a mandatory primitive is missing is not compared: that is the
     * deliberate FAIL_ON_NULL_FOR_PRIMITIVES decision, which RequestPrimitiveContractTest governs.
     */
    @Test
    void omittedValuesGetTheSameDefaultsAsBefore() {
        JsonMapper jackson3 = RestApiTypes.shippedRestMapper();
        com.fasterxml.jackson.databind.ObjectMapper jackson2 = RestApiTypes.jackson2BaselineMapper();
        List<String> differences = new ArrayList<>();
        int compared = 0;
        for (Class<?> type : RestApiTypes.requestTypes()) {
            if (type.isEnum() || type.isInterface() || Modifier.isAbstract(type.getModifiers())) continue;
            Object fromJackson2, fromJackson3;
            try {
                fromJackson2 = jackson2.readValue("{}", type);
            } catch (Exception e) {
                fromJackson2 = null;
            }
            try {
                fromJackson3 = jackson3.readValue("{}", type);
            } catch (RuntimeException e) {
                fromJackson3 = null;
                if (fromJackson2 != null && !rejectedOnlyForMissingPrimitives(type))
                    differences.add(type.getName() + ": Jackson 3 rejects {} (" + e.getClass().getSimpleName() + "), Jackson 2 accepted it");
            }
            if (fromJackson2 == null && fromJackson3 != null)
                differences.add(type.getName() + ": Jackson 3 accepts {}, Jackson 2 rejected it");
            if (fromJackson2 == null || fromJackson3 == null) continue;
            compared++;
            for (Field f : RestApiTypes.allFields(type)) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                String before = describe(fromJackson2, f), now = describe(fromJackson3, f);
                if (!before.equals(now))
                    differences.add("%s.%s: Jackson 2 gave %s, Jackson 3 gives %s".formatted(type.getName(), f.getName(), before, now));
            }
        }
        final int comparedTypes = compared;
        assertTrue(comparedTypes > 20, () -> "only " + comparedTypes + " request types could be read from {} - did the scan break?");
        assertTrue(differences.isEmpty(), () -> "Omitted request values get different defaults than before:\n  " + String.join("\n  ", differences));
    }

    /** true if Jackson 3 reads {} once FAIL_ON_NULL_FOR_PRIMITIVES is off, i.e. that flag was the only reason */
    private static boolean rejectedOnlyForMissingPrimitives(Class<?> type) {
        try {
            MAPPER.readValue("{}", type);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** a field's value as far as it is comparable between two independently built objects */
    private static String describe(Object o, Field f) {
        try {
            f.setAccessible(true);
            Object v = f.get(o);
            if (v == null) return "null";
            if (v instanceof Collection<?> c) return "collection of " + c.size();
            if (v instanceof Map<?, ?> m) return "map of " + m.size();
            if (v.getClass().isArray()) return "array of " + Array.getLength(v);
            if (isSimple(v.getClass())) return render(v);
            return "a " + v.getClass().getSimpleName();
        } catch (IllegalAccessException e) {
            return "<unreadable>";
        }
    }

    /** all fields at once; if the class rejects that payload, one field at a time to localise the problem */
    private static Map<Field, String> deserialize(Class<?> type, List<Field> fields, boolean flip) {
        Map<Field, String> result = new HashMap<>();
        StringJoiner all = new StringJoiner(",", "{", "}");
        fields.forEach(f -> all.add(jsonProperty(f, flip)));
        try {
            Object o = MAPPER.readValue(all.toString(), type);
            fields.forEach(f -> result.put(f, read(o, f)));
            return result;
        } catch (RuntimeException ignored) {
        }
        for (Field f : fields) {
            try {
                result.put(f, read(MAPPER.readValue("{" + jsonProperty(f, flip) + "}", type), f));
            } catch (RuntimeException e) {
                result.put(f, "<rejected: " + e.getClass().getSimpleName() + ">");
            }
        }
        return result;
    }

    private static List<Field> probedFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Field f : RestApiTypes.allFields(type)) {
            int mod = f.getModifiers();
            if (Modifier.isStatic(mod) || Modifier.isTransient(mod) || f.isSynthetic() || f.isAnnotationPresent(JsonIgnore.class))
                continue;
            JsonProperty property = f.getAnnotation(JsonProperty.class);
            if (property != null && property.access() == JsonProperty.Access.READ_ONLY) continue;
            if (isSimple(f.getType()) || simpleElementType(f) != null) fields.add(f);
        }
        return fields;
    }

    private static String jsonProperty(Field f, boolean flip) {
        JsonProperty property = f.getAnnotation(JsonProperty.class);
        String name = property != null && !property.value().isEmpty() ? property.value() : f.getName();
        Class<?> element = simpleElementType(f);
        String value = element != null ? "[" + jsonValue(element, flip) + "]" : jsonValue(f.getType(), flip);
        return "\"" + name + "\":" + value;
    }

    private static String expected(Field f, boolean flip) {
        Class<?> element = simpleElementType(f);
        return element != null ? "[" + text(element, flip) + "]" : text(f.getType(), flip);
    }

    private static String read(Object o, Field f) {
        try {
            f.setAccessible(true);
            Object v = f.get(o);
            if (v instanceof Collection<?> c)
                return c.stream().map(RequestValueArrivalTest::render).toList().toString();
            return render(v);
        } catch (IllegalAccessException e) {
            return "<unreadable>";
        }
    }

    private static String render(Object v) {
        return v instanceof Enum<?> e ? e.name() : String.valueOf(v);
    }

    private static boolean isBoolean(Field f) {
        Class<?> t = Optional.<Class<?>>ofNullable(simpleElementType(f)).orElse(f.getType());
        return t == boolean.class || t == Boolean.class;
    }

    private static Class<?> simpleElementType(Field f) {
        if (!(f.getType() == List.class || f.getType() == Set.class || f.getType() == Collection.class)) return null;
        if (f.getGenericType() instanceof ParameterizedType p && p.getActualTypeArguments()[0] instanceof Class<?> c && isSimple(c))
            return c;
        return null;
    }

    private static boolean isSimple(Class<?> t) {
        return t.isPrimitive() || t == String.class || t == Boolean.class || t == Character.class || t.isEnum()
                || (Number.class.isAssignableFrom(t) && t.getName().startsWith("java.lang."));
    }

    /** a value no constructor or initialiser uses as default or placeholder */
    private static String text(Class<?> t, boolean flip) {
        if (t == boolean.class || t == Boolean.class) return flip ? "false" : "true";
        if (t == double.class || t == Double.class || t == float.class || t == Float.class) return "0.37";
        if (t == char.class || t == Character.class) return "x";
        if (t == String.class) return "probe-7";
        if (t.isEnum()) {
            Object[] constants = t.getEnumConstants();
            return ((Enum<?>) constants[constants.length - 1]).name();
        }
        return "7";
    }

    private static String jsonValue(Class<?> t, boolean flip) {
        String text = text(t, flip);
        return t == String.class || t.isEnum() || t == char.class || t == Character.class ? "\"" + text + "\"" : text;
    }
}
