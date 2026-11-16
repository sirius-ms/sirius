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

package de.unijena.bioinf.ms.properties;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.*;

/**
 * Default instances are created over and over during a computation. Whatever is reused between creations must
 * not change what is created: configuration changes stay visible, every call gets a new instance, and
 * non-public factory methods keep working, also concurrently.
 */
public class ParameterConfigRepeatedCreationTest {

    @Test
    public void configurationChangesAreVisibleToLaterCreations() {
        ParameterConfig config = PropertyManager.DEFAULTS;
        config.setConfigProperty("RepeatedPublicFromString", "a");
        config.setConfigProperty("RepeatedPrivateFromString", "b");
        config.setConfigProperty("RepeatedProvider.size", "3");
        config.setConfigProperty("RepeatedFields.count", "4");

        RepeatedPublicFromString publicFromString = config.createInstanceWithDefaults(RepeatedPublicFromString.class);
        RepeatedPrivateFromString privateFromString = config.createInstanceWithDefaults(RepeatedPrivateFromString.class);
        RepeatedProvider provider = config.createInstanceWithDefaults(RepeatedProvider.class);
        RepeatedFields fields = config.createInstanceWithDefaults(RepeatedFields.class);
        assertEquals("a", publicFromString.value);
        assertEquals("b", privateFromString.value);
        assertEquals(3, provider.size);
        assertEquals(4, fields.count);

        config.setConfigProperty("RepeatedPublicFromString", "c");
        config.setConfigProperty("RepeatedPrivateFromString", "d");
        config.setConfigProperty("RepeatedProvider.size", "5");
        config.setConfigProperty("RepeatedFields.count", "6");

        RepeatedPublicFromString publicFromString2 = config.createInstanceWithDefaults(RepeatedPublicFromString.class);
        RepeatedPrivateFromString privateFromString2 = config.createInstanceWithDefaults(RepeatedPrivateFromString.class);
        RepeatedProvider provider2 = config.createInstanceWithDefaults(RepeatedProvider.class);
        RepeatedFields fields2 = config.createInstanceWithDefaults(RepeatedFields.class);
        assertEquals("c", publicFromString2.value);
        assertEquals("d", privateFromString2.value);
        assertEquals(5, provider2.size);
        assertEquals(6, fields2.count);

        assertNotSame(publicFromString, publicFromString2);
        assertNotSame(privateFromString, privateFromString2);
        assertNotSame(provider, provider2);
        assertNotSame(fields, fields2);
    }

    @Test
    public void nonPublicFactoryMethodsWorkConcurrently() throws Exception {
        ParameterConfig config = PropertyManager.DEFAULTS;
        config.setConfigProperty("RepeatedPrivateFromString", "x");
        config.setConfigProperty("RepeatedPrivateProvider.size", "7");
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 64; ++i) {
                futures.add(executor.submit(() -> {
                    for (int k = 0; k < 200; ++k) {
                        assertEquals("x", config.createInstanceWithDefaults(RepeatedPrivateFromString.class).value);
                        assertEquals(7, config.createInstanceWithDefaults(RepeatedPrivateProvider.class).size);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) future.get();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void instantiabilityIsAnsweredConsistently() {
        ParameterConfig config = PropertyManager.DEFAULTS;
        for (int i = 0; i < 3; ++i) {
            assertTrue(config.isInstantiatableWithDefaults(RepeatedPublicFromString.class));
            assertTrue(config.isInstantiatableWithDefaults(RepeatedProvider.class));
            assertTrue(config.isInstantiatableWithDefaults(RepeatedPrivateProvider.class));
            assertTrue(config.isInstantiatableWithDefaults(RepeatedFields.class));
            assertFalse(config.isInstantiatableWithDefaults(NotConfigurable.class));
            assertFalse(config.isInstantiatableWithDefaults(String.class));
        }
    }

    @DefaultProperty
    public static class RepeatedPublicFromString {
        final String value;

        private RepeatedPublicFromString(String value) {
            this.value = value;
        }

        public static RepeatedPublicFromString fromString(String value) {
            return new RepeatedPublicFromString(value);
        }
    }

    @DefaultProperty
    public static class RepeatedPrivateFromString {
        final String value;

        private RepeatedPrivateFromString(String value) {
            this.value = value;
        }

        private static RepeatedPrivateFromString fromString(String value) {
            return new RepeatedPrivateFromString(value);
        }
    }

    public static class RepeatedProvider {
        final int size;

        private RepeatedProvider(int size) {
            this.size = size;
        }

        @DefaultInstanceProvider
        public static RepeatedProvider newInstance(@DefaultProperty(propertyKey = "size") int size) {
            return new RepeatedProvider(size);
        }
    }

    public static class RepeatedPrivateProvider {
        final int size;

        private RepeatedPrivateProvider(int size) {
            this.size = size;
        }

        @DefaultInstanceProvider
        private static RepeatedPrivateProvider newInstance(@DefaultProperty(propertyKey = "size") int size) {
            return new RepeatedPrivateProvider(size);
        }
    }

    public static class RepeatedFields {
        @DefaultProperty
        public int count;
    }

    public static class NotConfigurable {
        public int count;
    }
}
