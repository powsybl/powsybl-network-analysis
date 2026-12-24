/**
 * Copyright (c) 2020, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class AcEquationSystemCreationParameters {

    public static final boolean FIXED_JACOBIAN_DEFAULT_VALUE = false;

    private final boolean forceA1Var;

    private final boolean fixedJacobian;

    public AcEquationSystemCreationParameters() {
        this(false);
    }

    public AcEquationSystemCreationParameters(boolean forceA1Var) {
        this(forceA1Var, FIXED_JACOBIAN_DEFAULT_VALUE);
    }

    public AcEquationSystemCreationParameters(boolean forceA1Var, boolean fixedJacobian) {
        this.forceA1Var = forceA1Var;
        this.fixedJacobian = fixedJacobian;
    }

    public boolean isForceA1Var() {
        return forceA1Var;
    }

    /**
     * Check if the equation system has to be created with a fixed index, so that the Jacobian matrix keeps the same
     * structure when equations are switched.
     */
    public boolean isFixedJacobian() {
        return fixedJacobian;
    }

    @Override
    public String toString() {
        return "AcEquationSystemCreationParameters(" +
                "forceA1Var=" + forceA1Var +
                ", fixedJacobian=" + fixedJacobian +
                ')';
    }
}
