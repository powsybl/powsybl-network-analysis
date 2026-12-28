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
class LineSearchStateVectorScalingTest {

    private static final double PREVIOUS_NORM = 10.0;

    private record Kept(double norm, double stepSize) {
    }

    /**
     * Runs a Newton step and then a line search.
     * Returns the norm and step size after line search.
     */
    private static Kept lineSearch(int maxIteration, double... norms) {
        // the stopping criteria computes the mismatch norm of the current state: in this mock, it returns the given norms in turn
        MutableInt normCount = new MutableInt();
        NewtonRaphsonStoppingCriteria stoppingCriteria = (fx, equationSystem) -> new NewtonRaphsonStoppingCriteria.TestResult(false, norms[normCount.getAndIncrement()]);
        // the line search reads and sets the state through the equation system: the mock only gives access to the state vector
        StateVector stateVector = new StateVector(new double[] {0.0});
        EquationSystem<AcVariableType, AcEquationType> equationSystem = mock();
        when(equationSystem.getStateVector()).thenReturn(stateVector);
        // the line search updates the mismatches with the equation and target vectors before calling the stopping criteria,
        // which ignores them here: these mocks do nothing
        EquationVector<AcVariableType, AcEquationType> equationVector = mock();
        TargetVector<AcVariableType, AcEquationType> targetVector = mock();

        var lineSearch = new LineSearchStateVectorScaling(new NewtonRaphsonStoppingCriteria.TestResult(false, PREVIOUS_NORM), maxIteration, 4.0 / 3.0);
        // the Newton step x = x0 - dx, with x0 = 0 and dx = -1, moves the single state value to 1
        double[] dx = {-1.0};
        lineSearch.apply(dx, equationSystem, null);
        stateVector.minus(dx);
        double keptNorm = lineSearch.applyAfter(equationSystem, equationVector, targetVector, stoppingCriteria, stoppingCriteria.test(null, equationSystem), null)
                .getNorm();
        assertEquals(norms.length, normCount.intValue(), "all norms must be used");
        // the line search leaves the state at x0 - stepSize * dx, which is the kept step size itself as x0 = 0 and dx = -1
        return new Kept(keptNorm, stateVector.get(0));
    }

    @Test
    void fullStepDecreasingNormTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // previous  |           | 10.0 |
        // 0         | 1.0       |  5.0 | <- kept
        Kept kept = lineSearch(3, 5.0);
        assertEquals(5.0, kept.norm());
        assertEquals(1.0, kept.stepSize());
    }

    @Test
    void reducedStepDecreasingNormTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // previous  |           | 10.0 |
        // 0         | 1.0       | 20.0 |
        // 1         | 0.75      | 15.0 |
        // 2         | 0.5625    |  5.0 | <- kept
        Kept kept = lineSearch(3, 20.0, 15.0, 5.0);
        assertEquals(5.0, kept.norm());
        assertEquals(0.5625, kept.stepSize(), 1e-12);
    }

    @Test
    void fullStepKeptWhenBestTest() {
        // max iteration: 1
        // iteration | step size | norm |
        // previous  |           | 10.0 |
        // 0         | 1.0       | 20.0 | <- kept
        // 1         | 0.75      | 30.0 |
        Kept kept = lineSearch(1, 20.0, 30.0);
        assertEquals(20.0, kept.norm());
        assertEquals(1.0, kept.stepSize());
    }

    @Test
    void intermediateStepKeptWhenBestTest() {
        // max iteration: 3
        // iteration | step size | norm |
        // previous  |           | 10.0 |
        // 0         | 1.0       | 20.0 |
        // 1         | 0.75      | 25.0 |
        // 2         | 0.5625    | 15.0 | <- kept
        // 3         | 0.421875  | 30.0 |
        Kept kept = lineSearch(3, 20.0, 25.0, 15.0, 30.0);
        assertEquals(15.0, kept.norm());
        assertEquals(0.5625, kept.stepSize(), 1e-12);
    }
}
