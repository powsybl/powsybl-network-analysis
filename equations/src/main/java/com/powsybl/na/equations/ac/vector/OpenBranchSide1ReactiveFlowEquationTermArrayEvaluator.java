/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac.vector;

import com.powsybl.na.equations.VariableSet;
import com.powsybl.na.equations.ac.AcVariableType;
import com.powsybl.na.equations.ac.OpenBranchSide1ReactiveFlowEquationTerm;

/**
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public final class OpenBranchSide1ReactiveFlowEquationTermArrayEvaluator
        extends AbstractOpenBranchEquationTermArrayEvaluator {

    public OpenBranchSide1ReactiveFlowEquationTermArrayEvaluator(
            final AcBranchVector branchVector,
            final AcBusVector busVector,
            final VariableSet<AcVariableType> variableSet) {
        super(branchVector, busVector, variableSet);
    }

    @Override
    public String getName() {
        return "ac_q_array_open_1";
    }

    @Override
    protected double calculateSensi(final int branchNum, final double dConnectedBusV) {
        double y = branchVector.y[branchNum];
        double cosKsi = branchVector.cosKsi[branchNum];
        double sinKsi = branchVector.sinKsi[branchNum];
        double g1 = branchVector.g1[branchNum];
        double b1 = branchVector.b1[branchNum];
        double b2 = branchVector.b2[branchNum];
        double v2 = vConnected(branchNum);
        return OpenBranchSide1ReactiveFlowEquationTerm.dq2dv2(
                y, cosKsi, sinKsi, g1, b1, b2, v2);
    }

    @Override
    protected int getConnectedBusNum(final int branchNum) {
        // For side 1 open, bus2 is connected
        return branchVector.bus2Num[branchNum];
    }

    @Override
    public double[] eval() {
        return branchVector.q2;
    }

    @Override
    public double eval(final int branchNum) {
        return branchVector.q2[branchNum];
    }

    @Override
    public double[][] evalDer() {
        return new double[][] {branchVector.dq2dv2};
    }
}
