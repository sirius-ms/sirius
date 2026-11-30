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

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;

import java.beans.ConstructorProperties;
import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Constructs on REST types that Jackson 3 (the REST layer) treats differently from Jackson 2 (everything else,
 * and the REST layer before Spring Boot 4). Each check backs a decision in JacksonFeatureParityTest or catches
 * an annotation Jackson 3 silently ignores.
 */
class RestTypeHazardTest {

    /**
     * Jackson 2 databind annotations that are known to be dead under Jackson 3 and harmless, because
     * {@code Deviation} binds the same through its own creators (LcmsSubmissionParametersJsonTest).
     * To be deleted by JACKSON-1 (#961).
     */
    private static final Set<String> KNOWN_DEAD_JACKSON2_ANNOTATIONS = Set.of(
            "de.unijena.bioinf.ms.middleware.model.compute.LcmsSubmissionParameters.traceMaxMassDeviation @JsonSerialize",
            "de.unijena.bioinf.ms.middleware.model.compute.LcmsSubmissionParameters.traceMaxMassDeviation @JsonDeserialize",
            "de.unijena.bioinf.ms.middleware.model.compute.LcmsSubmissionParameters.alignMaxMassDeviation @JsonSerialize",
            "de.unijena.bioinf.ms.middleware.model.compute.LcmsSubmissionParameters.alignMaxMassDeviation @JsonDeserialize",
            "de.unijena.bioinf.ms.middleware.model.annotations.FormulaCandidate.medianMassDeviation @JsonDeserialize"
    );

    private static Stream<Class<?>> allRestTypes() {
        Set<Class<?>> all = new LinkedHashSet<>(RestApiTypes.requestTypes());
        all.addAll(RestApiTypes.responseTypes());
        return all.stream();
    }

    @Test
    void noJackson2DatabindAnnotations() {
        List<String> found = new ArrayList<>();
        allRestTypes().forEach(c -> {
            List<AnnotatedElement> elements = new ArrayList<>(List.of(c));
            elements.addAll(List.of(c.getDeclaredFields()));
            elements.addAll(List.of(c.getDeclaredMethods()));
            elements.addAll(List.of(c.getDeclaredConstructors()));
            for (AnnotatedElement e : elements)
                for (Annotation a : e.getAnnotations())
                    if (a.annotationType().getName().startsWith("com.fasterxml.jackson.databind")
                            || a.annotationType().getName().equals("lombok.extern.jackson.Jacksonized")) {
                        String key = c.getName() + (e instanceof Member m && !(e instanceof Constructor<?>) ? "." + m.getName() : "")
                                + " @" + a.annotationType().getSimpleName();
                        if (!KNOWN_DEAD_JACKSON2_ANNOTATIONS.contains(key)) found.add(key);
                    }
        });
        assertTrue(found.isEmpty(), () -> "Jackson 3 ignores these Jackson 2 annotations (com.fasterxml.jackson.databind.annotation "
                + "and @Jacksonized, which lombok.config generates for Jackson 2). Use the tools.jackson equivalent or an "
                + "annotation from com.fasterxml.jackson.annotation, which both versions read:\n  " + String.join("\n  ", found));
    }

    @Test
    void noFieldNamesThatJackson3NamesDifferently() {
        // FIX_FIELD_NAME_UPPER_CASE_PREFIX is on in Jackson 3: a field like "xValue" keeps its name, while
        // Jackson 2 (and the OpenAPI spec, which is still generated with Jackson 2) derives "xvalue" from getXValue()
        List<String> found = new ArrayList<>();
        allRestTypes().forEach(c -> {
            for (Field f : c.getDeclaredFields())
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic() && !f.isAnnotationPresent(JsonIgnore.class)
                        && !f.isAnnotationPresent(JsonProperty.class) && f.getName().matches("^[a-z][A-Z].*"))
                    found.add(c.getName() + "." + f.getName());
        });
        assertTrue(found.isEmpty(), () -> "These field names bind differently in Jackson 2 and 3; name the property "
                + "explicitly with @JsonProperty:\n  " + String.join("\n  ", found));
    }

    @Test
    void requestCollectionsAreWritableWithoutTheirGetter() {
        // USE_GETTERS_AS_SETTERS is off in Jackson 3: a collection property without setter, creator parameter or
        // writable field is no longer filled through its getter, its values are dropped silently
        List<String> found = new ArrayList<>();
        for (Class<?> c : RestApiTypes.requestTypes())
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic() || f.isAnnotationPresent(JsonIgnore.class)) continue;
                if (!Collection.class.isAssignableFrom(f.getType()) && !Map.class.isAssignableFrom(f.getType())) continue;
                if (!hasSetter(c, f) && !isCreatorParameter(c, f) && !isWritableField(c, f))
                    found.add(c.getName() + "." + f.getName());
            }
        assertTrue(found.isEmpty(), () -> "Jackson 3 cannot fill these request collections (no setter, creator parameter "
                + "or writable field):\n  " + String.join("\n  ", found));
    }

    private static boolean hasSetter(Class<?> c, Field f) {
        String name = "set" + Character.toUpperCase(f.getName().charAt(0)) + f.getName().substring(1);
        for (Class<?> k = c; k != null; k = k.getSuperclass())
            for (Method m : k.getDeclaredMethods())
                if (m.getName().equals(name) && m.getParameterCount() == 1) return true;
        return false;
    }

    private static boolean isCreatorParameter(Class<?> c, Field f) {
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            ConstructorProperties properties = k.getAnnotation(ConstructorProperties.class);
            if (properties != null && Arrays.asList(properties.value()).contains(f.getName())) return true;
            for (Parameter p : k.getParameters()) {
                JsonProperty property = p.getAnnotation(JsonProperty.class);
                if (property != null && property.value().equals(f.getName())) return true;
            }
        }
        return false;
    }

    private static boolean isWritableField(Class<?> c, Field f) {
        int mod = f.getModifiers();
        if (Modifier.isFinal(mod)) return false;
        if (Modifier.isPublic(mod) || f.isAnnotationPresent(JsonProperty.class)) return true;
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            JsonAutoDetect detect = k.getAnnotation(JsonAutoDetect.class);
            if (detect == null) continue;
            return switch (detect.fieldVisibility()) {
                case ANY -> true;
                case NON_PRIVATE -> !Modifier.isPrivate(mod);
                case PROTECTED_AND_PUBLIC -> Modifier.isProtected(mod);
                default -> false;
            };
        }
        return false;
    }
}
