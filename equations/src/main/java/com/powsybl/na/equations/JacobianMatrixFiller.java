/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixFactory;

/**
 * Builds and updates a Jacobian matrix, according to the way the index of the equation system gives rows to variables
 * and columns to equations. It is created by the index (see {@link EquationSystemIndex#createJacobianMatrixFiller()}).
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public interface JacobianMatrixFiller {

    /**
     * Create the matrix, its structure and its values.
     */
    Matrix init(MatrixFactory matrixFactory);

    /**
     * Update the values of a matrix created by {@link #init(MatrixFactory)}, its structure being unchanged.
     *
     * @param termActiveStatusesHaveChanged true if equation terms have been activated or deactivated since last update
     */
    void update(Matrix matrix, boolean termActiveStatusesHaveChanged);

    /**
     * Check if the structure of the matrix is kept when equations or variables are activated or deactivated. If not,
     * the matrix has to be created again.
     */
    boolean isStructureFixed();

    /**
     * Check that the equation system can be solved: as many equations to solve as variables to find.
     *
     * @throws com.powsybl.commons.PowsyblException if not
     */
    void checkSolvable();
}
