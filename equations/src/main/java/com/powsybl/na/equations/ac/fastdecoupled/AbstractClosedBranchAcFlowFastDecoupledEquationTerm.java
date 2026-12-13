/**
 * Copyright (c) 2025, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package com.powsybl.na.equations.ac.fastdecoupled;

import com.powsybl.na.equations.Variable;
import com.powsybl.na.equations.ac.AbstractClosedBranchAcFlowEquationTerm;
import com.powsybl.na.equations.ac.AcVariableType;
import com.powsybl.na.equations.ac.vector.AbstractClosedBranchEquationTermArrayEvaluator;
import net.jafama.FastMath;

/**
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public abstract class AbstractClosedBranchAcFlowFastDecoupledEquationTerm<T extends AbstractClosedBranchAcFlowEquationTerm, E extends AbstractClosedBranchEquationTermArrayEvaluator>
    implements FastDecoupledEquationTerm {

    /**
     * Below this x / |z| ratio, that is above an R/X ratio of about 1e6, the fast decoupled versions using 1 / x (XB and BX) keep the
     * full series susceptance of the branch instead, as 1 / x would be unbounded for an almost purely resistive branch.
     * <p>
     * It is only a guard against a zero reactance: branches with a high R/X ratio but a much lower one than this get 1 / x, which
     * can be very large compared with the other branches. This is the intended behaviour of XB and BX, but on a strong, almost
     * purely resistive branch it can prevent convergence where BB converges.</p>
     */
    public static final double MIN_REACTANCE_RATIO = 1e-6;

    protected final double y;
    protected final double ksi;
    protected final double b1;
    protected final double b2;

    // final variables because this object is built only for fast decoupled derivative calculation (short lifecycle).
    // But note that in NR load flow, a1 and r1 can vary (if there are tap changes)
    protected final double r1;
    protected final double a1;

    protected final Variable<AcVariableType> phi1Var;
    protected final Variable<AcVariableType> phi2Var;
    protected final Variable<AcVariableType> v1Var;
    protected final Variable<AcVariableType> v2Var;
    protected final Variable<AcVariableType> a1Var;
    protected final Variable<AcVariableType> r1Var;

    /**
     * Whether the series resistance is neglected in the derivatives, the series admittance becoming 1 / x. It is not for an almost
     * purely resistive branch (x / |z| below {@link #MIN_REACTANCE_RATIO}), whose 1 / x would be unbounded.
     */
    private static boolean isResistanceNeglected(double ksi, boolean seriesReactanceOnly) {
        return seriesReactanceOnly && Math.abs(FastMath.cos(ksi)) >= MIN_REACTANCE_RATIO; // cos(ksi) = x / |z|
    }

    private static double fastDecoupledY(double y, double ksi, boolean seriesReactanceOnly) {
        return isResistanceNeglected(ksi, seriesReactanceOnly) ? y / Math.abs(FastMath.cos(ksi)) : y; // 1 / |x|, as y = 1 / |z|
    }

    private static double fastDecoupledKsi(double ksi, boolean seriesReactanceOnly) {
        if (isResistanceNeglected(ksi, seriesReactanceOnly)) {
            // a negative reactance (series capacitor, leg of a three-winding transformer star model) keeps its sign
            return FastMath.cos(ksi) > 0 ? 0 : Math.PI;
        }
        return ksi;
    }

    protected AbstractClosedBranchAcFlowFastDecoupledEquationTerm(T closedBranchAcFlowEquationTerm, boolean seriesReactanceOnly) {
        // If single term, getting term data through ClosedBranchAcFlowEquationTerm
        y = fastDecoupledY(closedBranchAcFlowEquationTerm.y(), closedBranchAcFlowEquationTerm.ksi(), seriesReactanceOnly);
        ksi = fastDecoupledKsi(closedBranchAcFlowEquationTerm.ksi(), seriesReactanceOnly);
        b1 = closedBranchAcFlowEquationTerm.b1();
        b2 = closedBranchAcFlowEquationTerm.b2();
        r1 = closedBranchAcFlowEquationTerm.r1();
        a1 = closedBranchAcFlowEquationTerm.a1();
        phi1Var = closedBranchAcFlowEquationTerm.getPhi1Var();
        phi2Var = closedBranchAcFlowEquationTerm.getPhi2Var();
        v1Var = closedBranchAcFlowEquationTerm.getV1Var();
        v2Var = closedBranchAcFlowEquationTerm.getV2Var();
        a1Var = closedBranchAcFlowEquationTerm.getA1Var();
        r1Var = closedBranchAcFlowEquationTerm.getR1Var();
    }

    protected AbstractClosedBranchAcFlowFastDecoupledEquationTerm(E closedBranchEvaluator, int branchNum, boolean seriesReactanceOnly) {
        // If term array, getting term data through its evaluator
        y = fastDecoupledY(closedBranchEvaluator.y(branchNum), closedBranchEvaluator.ksi(branchNum), seriesReactanceOnly);
        ksi = fastDecoupledKsi(closedBranchEvaluator.ksi(branchNum), seriesReactanceOnly);
        b1 = closedBranchEvaluator.b1(branchNum);
        b2 = closedBranchEvaluator.b2(branchNum);
        r1 = closedBranchEvaluator.r1(branchNum);
        a1 = closedBranchEvaluator.a1(branchNum);
        phi1Var = closedBranchEvaluator.getPhi1Var(branchNum);
        phi2Var = closedBranchEvaluator.getPhi2Var(branchNum);
        v1Var = closedBranchEvaluator.getV1Var(branchNum);
        v2Var = closedBranchEvaluator.getV2Var(branchNum);
        a1Var = closedBranchEvaluator.getA1Var(branchNum);
        r1Var = closedBranchEvaluator.getR1Var(branchNum);
    }
}
