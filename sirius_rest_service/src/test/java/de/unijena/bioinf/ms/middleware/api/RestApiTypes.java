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
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * The Java types the REST layer binds with Jackson: everything reachable from a request body or part
 * (deserialized) and from a controller return type (serialized), found by walking fields, generic type
 * arguments, superclasses and {@link JsonSubTypes}. Restricted to SIRIUS's own packages, which is where
 * the binding rules live.
 * <p>
 * Unlike a package scan this also finds the algorithm classes that API models embed (e.g. the ZODIAC
 * settings of #1129), which is where package-based checks went blind.
 */
public final class RestApiTypes {

    private static final String CONTROLLER_PACKAGE = "de.unijena.bioinf.ms.middleware";

    private static Set<Class<?>> requestTypes, responseTypes;

    private RestApiTypes() {
    }

    /** types reachable from {@code @RequestBody} and {@code @RequestPart} parameters */
    public static synchronized Set<Class<?>> requestTypes() {
        if (requestTypes == null) scan();
        return requestTypes;
    }

    /** types reachable from the return types of public controller methods */
    public static synchronized Set<Class<?>> responseTypes() {
        if (responseTypes == null) scan();
        return responseTypes;
    }

    /**
     * The Jackson 3 mapper Spring Boot serves the REST layer with, configured by the {@code spring.jackson.*}
     * lines of the shipped application.properties.
     */
    public static tools.jackson.databind.json.JsonMapper shippedRestMapper() {
        Object[] holder = new Object[1];
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withPropertyValues(shippedJacksonProperties())
                .run(context -> holder[0] = context.getBean(tools.jackson.databind.json.JsonMapper.class));
        return (tools.jackson.databind.json.JsonMapper) holder[0];
    }

    /**
     * The Jackson 2 mapper the REST layer ran before the switch to Spring Boot 4, which the API contract was built
     * on: Spring Boot 3 had no {@code spring.jackson.*} settings, so it is the Jackson2ObjectMapperBuilder defaults
     * (DEFAULT_VIEW_INCLUSION and FAIL_ON_UNKNOWN_PROPERTIES off) plus Boot 3's own feature defaults (dates and
     * durations not written as timestamps).
     */
    @SuppressWarnings("removal")
    public static com.fasterxml.jackson.databind.ObjectMapper jackson2BaselineMapper() {
        return org.springframework.http.converter.json.Jackson2ObjectMapperBuilder.json()
                .featuresToDisable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,
                        com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
                .build();
    }

    private static String[] shippedJacksonProperties() {
        Path path = Path.of("src", "main", "resources", "application.properties");
        if (Files.notExists(path))
            path = Path.of("sirius_rest_service", "src", "main", "resources", "application.properties");
        try {
            return Files.readAllLines(path).stream().map(String::trim)
                    .filter(l -> l.startsWith("spring.jackson.")).toArray(String[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException("application.properties not found at " + path.toAbsolutePath(), e);
        }
    }

    private static void scan() {
        Set<Class<?>> requestSeeds = new LinkedHashSet<>(), responseSeeds = new LinkedHashSet<>();
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (BeanDefinition bd : scanner.findCandidateComponents(CONTROLLER_PACKAGE)) {
            Class<?> controller;
            try {
                controller = Class.forName(bd.getBeanClassName());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
            for (Method m : controller.getDeclaredMethods()) {
                if (!Modifier.isPublic(m.getModifiers())) continue;
                collect(m.getGenericReturnType(), responseSeeds);
                for (Parameter p : m.getParameters())
                    if (p.isAnnotationPresent(RequestBody.class) || p.isAnnotationPresent(RequestPart.class))
                        collect(p.getParameterizedType(), requestSeeds);
            }
        }
        if (requestSeeds.isEmpty() || responseSeeds.isEmpty())
            throw new IllegalStateException("No REST controllers found in " + CONTROLLER_PACKAGE);
        requestTypes = Collections.unmodifiableSet(walk(requestSeeds));
        responseTypes = Collections.unmodifiableSet(walk(responseSeeds));
    }

    private static Set<Class<?>> walk(Set<Class<?>> seeds) {
        Set<Class<?>> reachable = new LinkedHashSet<>();
        Deque<Class<?>> todo = new ArrayDeque<>(seeds);
        while (!todo.isEmpty()) {
            Class<?> c = todo.pop();
            if (!isOwn(c) || !reachable.add(c)) continue;
            Set<Class<?>> next = new LinkedHashSet<>();
            for (Field f : allFields(c))
                if (!Modifier.isStatic(f.getModifiers())) collect(f.getGenericType(), next);
            JsonSubTypes subTypes = c.getAnnotation(JsonSubTypes.class);
            if (subTypes != null) for (JsonSubTypes.Type t : subTypes.value()) next.add(t.value());
            if (c.getSuperclass() != null) next.add(c.getSuperclass());
            todo.addAll(next);
        }
        return reachable;
    }

    private static boolean isOwn(Class<?> c) {
        return c != null && !c.isPrimitive() && !c.isArray()
                && (c.getName().startsWith("de.unijena.") || c.getName().startsWith("io.sirius."));
    }

    /** declared instance and static fields of the class and its superclasses */
    public static List<Field> allFields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
            out.addAll(Arrays.asList(k.getDeclaredFields()));
        return out;
    }

    private static void collect(Type t, Set<Class<?>> out) {
        if (t instanceof Class<?> c) {
            if (c.isArray()) collect(c.getComponentType(), out);
            else out.add(c);
        } else if (t instanceof ParameterizedType p) {
            collect(p.getRawType(), out);
            for (Type a : p.getActualTypeArguments()) collect(a, out);
        } else if (t instanceof GenericArrayType g) {
            collect(g.getGenericComponentType(), out);
        } else if (t instanceof WildcardType w) {
            for (Type b : w.getUpperBounds()) collect(b, out);
        } else if (t instanceof TypeVariable<?> v) {
            for (Type b : v.getBounds()) collect(b, out);
        }
    }
}
