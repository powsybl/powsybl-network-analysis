/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac.vector;

import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.na.equations.Derivative;
import com.powsybl.na.equations.Variable;
import com.powsybl.na.equations.VariableSet;
import com.powsybl.na.equations.ac.AcVariableType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public abstract class AbstractOpenBranchEquationTermArrayEvaluator
        extends AbstractBranchEquationTermArrayEvaluator {

    protected final AcBusVector busVector;

    protected AbstractOpenBranchEquationTermArrayEvaluator(
            final AcBranchVector branchVector,
            final AcBusVector busVector,
            final VariableSet<AcVariableType> variableSet) {
        super(branchVector, variableSet);
        this.busVector = Objects.requireNonNull(busVector);
    }

    @Override
    public double calculateSensi(final int branchNum, final DenseMatrix dx, final int column) {
        Objects.requireNonNull(dx);
        int connectedBusRow = getConnectedBusRow(branchNum);
        double dConnectedBusV = connectedBusRow != -1 ? dx.get(connectedBusRow, column) : 0;
        return calculateSensi(branchNum, dConnectedBusV);
    }

    protected abstract double calculateSensi(final int branchNum, final double dConnectedBusV);

    @Override
    public List<Derivative<AcVariableType>> getDerivatives(final int branchNum) {
        int connectedBusNum = getConnectedBusNum(branchNum);
        List<Derivative<AcVariableType>> derivatives = new ArrayList<>(1);
        derivatives.add(new Derivative<>(
                variableSet.getVariable(connectedBusNum, AcVariableType.BUS_V), 0));
        return derivatives;
    }

    protected abstract int getConnectedBusNum(final int branchNum);

    protected int getConnectedBusRow(final int branchNum) {
        int connectedBusNum = getConnectedBusNum(branchNum);
        return connectedBusNum != -1 ? busVector.vRow[connectedBusNum] : -1;
    }

    public double vConnected(final int branchNum) {
        return busVector.v[getConnectedBusNum(branchNum)];
    }

    public Variable<AcVariableType> getConnectedVVar(final int branchNum) {
        return variableSet.getVariable(getConnectedBusNum(branchNum), AcVariableType.BUS_V);
    }
}
