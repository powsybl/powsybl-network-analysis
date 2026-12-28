/*
 * Copyright (c) 2026, Artelys (https://www.artelys.com/)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.mockito.Mockito.*;

/**
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
class LfNetworkListenerTracerTest {

    private static Stream<Method> events() {
        return Arrays.stream(LfNetworkListener.class.getMethods());
    }

    /**
     * Numbers depend on the argument position, to detect swapped arguments.
     */
    private static Object createArgument(Class<?> type, int position) {
        if (type == boolean.class) {
            return true;
        } else if (type == int.class) {
            return position;
        } else if (type == double.class) {
            return (double) position;
        } else if (type == String.class) {
            return "id";
        } else if (type.isEnum()) {
            return type.getEnumConstants()[0];
        }
        return mock(type, RETURNS_DEEP_STUBS);
    }

    @ParameterizedTest
    @MethodSource("events")
    void testEventIsDelegated(Method event) throws ReflectiveOperationException {
        Class<?>[] types = event.getParameterTypes();
        Object[] arguments = IntStream.range(0, types.length).mapToObj(i -> createArgument(types[i], i)).toArray();
        LfNetworkListener delegate = mock(LfNetworkListener.class);

        event.invoke(new LfNetworkListenerTracer(delegate), arguments);

        event.invoke(verify(delegate), arguments);
        verifyNoMoreInteractions(delegate);
    }
}
