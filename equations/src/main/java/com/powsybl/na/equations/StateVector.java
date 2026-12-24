/**
 * Copyright (c) 2021, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class StateVector {

    private double[] array;

    private final List<StateVectorListener> listeners = new ArrayList<>();

    public StateVector() {
        this(null);
    }

    public StateVector(double[] array) {
        this.array = array;
    }

    public void set(double[] array) {
        this.array = Objects.requireNonNull(array);
        notifyStateUpdate();
    }

    public double[] get() {
        return array;
    }

    public double get(int variableNum) {
        return array[variableNum];
    }

    public void set(int variableNum, double value) {
        array[variableNum] = value;
        notifyStateVariablesUpdate(new int[] {variableNum});
    }

    /**
     * Set the value of several variables and notify listeners only once.
     */
    public void set(int[] variableNums, double[] values) {
        if (variableNums.length != values.length) {
            throw new IllegalArgumentException("Variable numbers and values must have the same length");
        }
        if (variableNums.length == 0) {
            return;
        }
        for (int i = 0; i < variableNums.length; i++) {
            array[variableNums[i]] = values[i];
        }
        notifyStateVariablesUpdate(variableNums);
    }

    public void minus(double[] b) {
        Vectors.minus(array, b);
        notifyStateUpdate();
    }

    public void minusWithRange(double[] b, int begin) {
        for (int i = 0; i < b.length; i++) {
            array[begin + i] -= b[i];
        }
        notifyStateUpdate();
    }

    private void notifyStateUpdate() {
        for (StateVectorListener listener : listeners) {
            listener.onStateUpdate();
        }
    }

    private void notifyStateVariablesUpdate(int[] variableNums) {
        for (StateVectorListener listener : listeners) {
            listener.onStateVariablesUpdate(variableNums);
        }
    }

    public void addListener(StateVectorListener listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    public void removeListener(StateVectorListener listener) {
        listeners.remove(Objects.requireNonNull(listener));
    }
}
