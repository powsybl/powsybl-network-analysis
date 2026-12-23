/**
 * Copyright (c) 2026, Elia Group (https://www.eliagroup.eu)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openstateestimation.solver;

import com.powsybl.commons.report.ReportNode;
import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixException;
import com.powsybl.na.equations.JacobianMatrix;
import com.powsybl.na.equations.ac.AcEquationType;
import com.powsybl.na.equations.ac.AcVariableType;
import com.powsybl.openstateestimation.util.StateEstimationReports;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/**
 * Gauss-Newton iteration on the normal equations of the weighted least squares problem. With z
 * the measurements, h(x) the measurement function, W the diagonal matrix of the inverse variances of
 * the measurements and H the Jacobian of h, each iteration solves
 *
 * <pre>    (H^T W H) dx = H^T W (z - h(x)),    x &lt;- x + dx</pre>
 *
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
public class GaussNewton implements WlsSolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(GaussNewton.class);

    /**
     * An iteration is worse than the previous one when the objective grows by more than this
     * fraction of its previous value, or by more than this amount when that value is below 1.
     * Round-off near the minimum stays below it and is not taken for divergence.
     */
    private static final double OBJECTIVE_GROWTH_THRESHOLD = 1e-6;

    private final WlsProblem problem;

    private final JacobianMatrix<AcVariableType, AcEquationType> jacobian;

    private final WlsParameters parameters;

    private final GainFactorization.Factory gainFactorizationFactory;

    public GaussNewton(WlsProblem problem, JacobianMatrix<AcVariableType, AcEquationType> jacobian,
                       WlsParameters parameters, GainFactorization.Factory gainFactorizationFactory) {
        this.problem = Objects.requireNonNull(problem);
        this.jacobian = Objects.requireNonNull(jacobian);
        this.parameters = Objects.requireNonNull(parameters);
        this.gainFactorizationFactory = Objects.requireNonNull(gainFactorizationFactory);
    }

    @Override
    public String getName() {
        return GaussNewtonFactory.NAME;
    }

    @Override
    public GainFactorization factorizeGain(Matrix scaledJacobian) {
        return gainFactorizationFactory.factorize(scaledJacobian);
    }

    @Override
    public WlsSolverResult run(ReportNode reportNode) {
        Objects.requireNonNull(reportNode);
        int iteration = 0; // the number of state updates applied so far
        double previousObjective = Double.NaN;
        int consecutiveGrowth = 0;

        while (iteration < parameters.maxIterations()) {
            boolean withCurrents = iteration > 0 || !parameters.excludeCurrentsOnFirstIteration();
            WlsProblem.ScaledJacobian scaledJacobian = problem.scaleJacobian(jacobian.getMatrix(), withCurrents);
            double[] residuals = problem.residuals();
            double objective = problem.objective(residuals);
            if (!scaledJacobian.finite() || !Double.isFinite(objective)) {
                return failed(describeNotFinite(scaledJacobian) + " is not a finite number, so the iteration cannot continue", iteration);
            }

            // Gauss-Newton can overshoot once and recover, so only two worse iterations in a row count as divergence
            consecutiveGrowth = hasGrown(objective, previousObjective) ? consecutiveGrowth + 1 : 0;
            if (consecutiveGrowth >= 2) {
                return failed("The weighted sum of squared residuals grew in two successive iterations, to "
                        + objective + ", so the iteration is diverging", iteration);
            }
            previousObjective = objective;

            double[] increment = problem.projectResiduals(scaledJacobian.matrix(), residuals);
            try (GainFactorization gain = gainFactorizationFactory.factorize(scaledJacobian.matrix())) {
                gain.solve(increment); // solves in place: increment now holds dx
            } catch (MatrixException e) {
                return new WlsSolverResult(WlsSolverStatus.SINGULAR_GAIN_MATRIX, "The gain matrix could not be"
                        + " factorized, which happens when the measurement set does not determine the state: "
                        + e.getMessage(), iteration);
            }

            int largest = indexOfLargestChange(increment);
            double maxIncrement = Math.abs(increment[largest]);
            if (!Double.isFinite(maxIncrement)) {
                return failed("The state update is not a finite number, so the iteration cannot continue", iteration);
            }
            double stepSize = limitStep(increment, maxIncrement);
            reportAndLogIteration(reportNode, iteration + 1, objective, maxIncrement, problem.getUnknown(largest), stepSize);
            problem.addToState(increment);
            iteration++;

            if (maxIncrement < parameters.tolerance()) {
                return new WlsSolverResult(WlsSolverStatus.CONVERGED, "", iteration);
            }
        }
        return new WlsSolverResult(WlsSolverStatus.MAX_ITERATION_REACHED, "", iteration);
    }

    private static String describeNotFinite(WlsProblem.ScaledJacobian scaledJacobian) {
        return scaledJacobian.finite() ? "The weighted sum of squared residuals" : "A derivative of the measurement model";
    }

    /** False on the first iteration, where the previous objective is {@code NaN}. */
    private static boolean hasGrown(double objective, double previousObjective) {
        return objective - previousObjective > OBJECTIVE_GROWTH_THRESHOLD * Math.max(previousObjective, 1);
    }

    /** The index of the component with the largest absolute value, or of the first one that is {@code NaN}. */
    private static int indexOfLargestChange(double[] increment) {
        int largest = 0;
        for (int i = 0; i < increment.length; i++) {
            if (Double.isNaN(increment[i])) {
                return i;
            }
            if (Math.abs(increment[i]) > Math.abs(increment[largest])) {
                largest = i;
            }
        }
        return largest;
    }

    /**
     * Scales the increment in place when its largest component exceeds the maximum step. Every
     * component is scaled by the same factor, so the direction of the step is kept.
     *
     * @param increment the state update, modified by this method
     * @param maxIncrement the largest absolute value in the increment
     * @return the factor, 1 when the increment is not scaled
     */
    private double limitStep(double[] increment, double maxIncrement) {
        if (maxIncrement <= parameters.maxStep()) {
            return 1;
        }
        double stepSize = parameters.maxStep() / maxIncrement;
        for (int i = 0; i < increment.length; i++) {
            increment[i] *= stepSize;
        }
        return stepSize;
    }

    /**
     * The objective is the weighted sum of squared residuals at the state the iteration started from.
     * The largest increment is the one the iteration computed, before the step size is applied.
     */
    private void reportAndLogIteration(ReportNode reportNode, int iteration, double objective, double maxIncrement,
                                       WlsProblem.Unknown largest, double stepSize) {
        LOGGER.debug("Iteration {}: objective function value={}, largest state change={} ({} of bus {}), step size={}",
                iteration, objective, maxIncrement, largest.type(), largest.bus().getId(), stepSize);
        ReportNode iterationReportNode = StateEstimationReports.reportIteration(reportNode, iteration, objective,
                maxIncrement, largest.type().name(), largest.bus().getId());
        if (stepSize < 1) {
            StateEstimationReports.reportStepSize(iterationReportNode, stepSize, parameters.maxStep());
        }
    }

    private static WlsSolverResult failed(String statusText, int iteration) {
        return new WlsSolverResult(WlsSolverStatus.SOLVER_FAILED, statusText, iteration);
    }
}
