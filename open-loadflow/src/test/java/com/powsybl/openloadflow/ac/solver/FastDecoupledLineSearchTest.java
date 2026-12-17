/**
 * Copyright (c) 2026, Artelys (http://www.artelys.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.ac.solver;

import com.powsybl.na.equations.EquationSystem;
import com.powsybl.na.equations.EquationVector;
import com.powsybl.na.equations.StateVector;
import com.powsybl.na.equations.TargetVector;
import com.powsybl.na.equations.ac.AcEquationType;
import com.powsybl.na.equations.ac.AcVariableType;
import org.apache.commons.lang3.mutable.MutableInt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
class FastDecoupledLineSearchTest {

    private static final double INITIAL_NORM = 10.0;

    /**
     * Runs the line search after a half-iteration step and returns the step size it kept.
     * maxIteration is the line search max number of iterations, each one trying a reduced step (0.75, 0.5625, ...).
     * The norms are, in the order the line search computes them, those of the tables' rows below "initial".
     */
    private static double lineSearch(int maxIteration, double... norms) {
        // the line search computes the mismatch norm from the equation vector array: here, a single value giving the norms in turn
        MutableInt normCount = new MutableInt();
        EquationVector<AcVariableType, AcEquationType> equationVector = mock();
        when(equationVector.getArray()).thenAnswer(invocation -> new double[] {norms[normCount.getAndIncrement()]});
        // the line search reads and sets the state through the equation system: the mock only gives access to the state vector
        StateVector stateVector = new StateVector(new double[] {0.0});
        EquationSystem<AcVariableType, AcEquationType> equationSystem = mock();
        when(equationSystem.getStateVector()).thenReturn(stateVector);
        // the line search updates the mismatches with the target vector before computing the norm, which ignores it here:
        // this mock does nothing
        TargetVector<AcVariableType, AcEquationType> targetVector = mock();

        // the half-iteration step x = x0 - dx, with x0 = 0 and dx = -1, moves the single state value to 1
        double[] initialStateVector = {0.0};
        double[] dx = {-1.0};
        stateVector.minusWithRange(dx, 0);
        double keptStepSize = FastDecoupled.applyLineSearch(equationSystem, equationVector, targetVector, initialStateVector, dx,
                INITIAL_NORM, 0, maxIteration, 4.0 / 3.0, null);
        assertEquals(norms.length, normCount.intValue(), "all norms must be used");
        // the line search leaves the state at x0 - stepSize * dx, which is the kept step size itself as x0 = 0 and dx = -1
        assertEquals(keptStepSize, stateVector.get(0), 1e-12);
        return keptStepSize;
    }

    @Test
    void fullStepDecreasingNormTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // initial   |           | 10.0 |
        // 0         | 1.0       |  5.0 | <- kept
        assertEquals(1.0, lineSearch(3, 5.0));
    }

    @Test
    void reducedStepDecreasingNormTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // initial   |           | 10.0 |
        // 0         | 1.0       | 20.0 |
        // 1         | 0.75      | 15.0 |
        // 2         | 0.5625    |  5.0 | <- kept
        assertEquals(0.5625, lineSearch(3, 20.0, 15.0, 5.0), 1e-12);
    }

    @Test
    void fullStepKeptWhenBestTest() {
        // max iteration: 1
        // iteration | step size | norm |
        // initial   |           | 10.0 |
        // 0         | 1.0       | 20.0 | <- kept
        // 1         | 0.75      | 30.0 |
        assertEquals(1.0, lineSearch(1, 20.0, 30.0));
    }

    @Test
    void intermediateStepKeptWhenBestTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // initial   |           | 10.0 |
        // 0         | 1.0       | 20.0 |
        // 1         | 0.75      | 25.0 |
        // 2         | 0.5625    | 15.0 | <- kept
        // 3         | 0.421875  | 30.0 |
        assertEquals(0.5625, lineSearch(3, 20.0, 25.0, 15.0, 30.0), 1e-12);
    }
}
