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

/**
 * An algorithm that minimizes the weighted sum of squared residuals of a {@link WlsProblem}.
 *
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
public interface WlsSolver {

    String getName();

    /**
     * Iterates from the state the problem holds and leaves the state it ended on there.
     *
     * @param reportNode the node that the solver adds its reports to
     * @return the status, the status text and the number of iterations
     */
    WlsSolverResult run(ReportNode reportNode);

    /**
     * Factorizes the gain matrix of a linearization with the linear algebra this solver iterates
     * on, so the accuracy of an estimate is worked out the same way the estimate was.
     *
     * @param scaledJacobian {@code H^T W^(1/2)} as {@link WlsProblem#scaleJacobian} builds it
     * @return the factorization, to be closed by the caller
     */
    GainFactorization factorizeGain(Matrix scaledJacobian);
}
