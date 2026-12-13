/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import org.apache.commons.lang3.tuple.Pair;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class VariableSet<V extends Enum<V> & Quantity> {

    private final Map<Pair<Integer, V>, Variable<V>> variables = new HashMap<>();

    public Variable<V> getVariable(int elementNum, V type) {
        return variables.computeIfAbsent(Pair.of(elementNum, type), p -> new Variable<>(p.getLeft(), p.getRight()));
    }

    /**
     * Get a variable only if it already exists, contrary to {@link #getVariable(int, Enum)} which creates it.
     */
    public Optional<Variable<V>> findVariable(int elementNum, V type) {
        return Optional.ofNullable(variables.get(Pair.of(elementNum, type)));
    }

    public Collection<Variable<V>> getVariables() {
        return variables.values();
    }
}
