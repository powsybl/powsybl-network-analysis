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
import com.powsybl.na.equations.ac.OpenBranchSide2ActiveFlowEquationTerm;

/**
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public final class OpenBranchSide2ActiveFlowEquationTermArrayEvaluator
        extends AbstractOpenBranchEquationTermArrayEvaluator {

    public OpenBranchSide2ActiveFlowEquationTermArrayEvaluator(
            final AcBranchVector branchVector,
            final AcBusVector busVector,
            final VariableSet<AcVariableType> variableSet) {
        super(branchVector, busVector, variableSet);
    }

    @Override
    public String getName() {
        return "ac_p_array_open_2";
    }

    @Override
    protected double calculateSensi(final int branchNum, final double dConnectedBusV) {
        double y = branchVector.y[branchNum];
        double cosKsi = branchVector.cosKsi[branchNum];
        double sinKsi = branchVector.sinKsi[branchNum];
        double g1 = branchVector.g1[branchNum];
        double g2 = branchVector.g2[branchNum];
        double b2 = branchVector.b2[branchNum];
        double v1 = vConnected(branchNum);
        double r1 = branchVector.r1[branchNum];
        return OpenBranchSide2ActiveFlowEquationTerm.dp1dv1(
                y, cosKsi, sinKsi, g1, g2, b2, v1, r1);
    }

    @Override
    protected int getConnectedBusNum(final int branchNum) {
        // For side 2 open, bus1 is connected
        return branchVector.bus1Num[branchNum];
    }

    @Override
    public double[] eval() {
        return branchVector.p1;
    }

    @Override
    public double eval(final int branchNum) {
        return branchVector.p1[branchNum];
    }

    @Override
    public double[][] evalDer() {
        return new double[][] {branchVector.dp1dv1};
    }
}
