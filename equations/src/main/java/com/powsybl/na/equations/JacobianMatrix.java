/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import com.google.common.base.Stopwatch;
import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.math.matrix.LUDecomposition;
import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixException;
import com.powsybl.math.matrix.MatrixFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.powsybl.na.commons.Markers.PERFORMANCE_MARKER;

/**
 * The derivatives of an equation system. The matrix is built for any shape, but {@link #solve} and
 * {@link #solveTransposed} go through an LU decomposition, which exists only for a square system.
 * On any other shape they throw.
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class JacobianMatrix<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity>
        implements EquationSystemIndexListener<V, E>, StateVectorListener, AutoCloseable {

    protected static final Logger LOGGER = LoggerFactory.getLogger(JacobianMatrix.class);

    protected final EquationSystem<V, E> equationSystem;

    protected final MatrixFactory matrixFactory;

    private final boolean invalidateValuesWhenStateUpdate; // in DC mode, there is no need to recompute derivatives after state update

    protected Matrix matrix;

    private LUDecomposition lu;

    protected enum Status {
        VALID,
        VALUES_INVALID, // same structure but values have to be updated
        VALUES_AND_ZEROS_INVALID, // same structure but values have to be updated and non zero values might have changed
        STRUCTURE_INVALID, // structure has changed
    }

    private Status status = Status.STRUCTURE_INVALID;

    // builds and updates the matrix according to the way the index of the equation system gives rows and columns
    private final JacobianMatrixFiller filler;

    public JacobianMatrix(EquationSystem<V, E> equationSystem, MatrixFactory matrixFactory, boolean invalidateValuesWhenStateUpdate) {
        this.equationSystem = Objects.requireNonNull(equationSystem);
        this.matrixFactory = Objects.requireNonNull(matrixFactory);
        this.invalidateValuesWhenStateUpdate = invalidateValuesWhenStateUpdate;
        this.filler = equationSystem.getIndex().createJacobianMatrixFiller();
        equationSystem.getIndex().addListener(this);
        equationSystem.getStateVector().addListener(this);
    }

    public JacobianMatrix(EquationSystem<V, E> equationSystem, MatrixFactory matrixFactory) {
        this(equationSystem, matrixFactory, true);
    }

    public MatrixFactory getMatrixFactory() {
        return matrixFactory;
    }

    /**
     * Status to set when equations or variables have been activated or deactivated: the structure of the matrix has
     * changed, unless it does not depend on them.
     */
    private Status getStatusOnActivationChange() {
        return filler.isStructureFixed() ? Status.VALUES_AND_ZEROS_INVALID : Status.STRUCTURE_INVALID;
    }

    protected void updateStatus(Status status) {
        if (status.ordinal() > this.status.ordinal()) {
            this.status = status;
        }
    }

    @Override
    public void onEquationChange(SingleEquation<V, E> equation, ChangeType changeType) {
        updateStatus(getStatusOnActivationChange());
    }

    @Override
    public void onVariableChange(Variable<V> variable, ChangeType changeType) {
        updateStatus(getStatusOnActivationChange());
    }

    @Override
    public void onEquationTermChange(SingleEquationTerm<V, E> term) {
        updateStatus(Status.VALUES_AND_ZEROS_INVALID);
    }

    @Override
    public void onEquationArrayChange(EquationArray<V, E> equationArray, ChangeType changeType) {
        updateStatus(getStatusOnActivationChange());
    }

    @Override
    public void onEquationTermArrayChange(EquationTermArray<V, E> equationTermArray, int termNum, ChangeType changeType) {
        updateStatus(Status.VALUES_AND_ZEROS_INVALID);
    }

    @Override
    public void onEquationIndexOrderChanged() {
        updateStatus(Status.STRUCTURE_INVALID);
    }

    @Override
    public void onEquationTermConstantsChanged() {
        updateStatus(Status.VALUES_INVALID);
    }

    @Override
    public void onStateUpdate() {
        if (invalidateValuesWhenStateUpdate) {
            updateStatus(Status.VALUES_INVALID);
        }
    }

    protected void initDer() {
        matrix = filler.init(matrixFactory);
    }

    private void clearLu() {
        if (lu != null) {
            lu.close();
        }
        lu = null;
    }

    private void initMatrix() {
        initDer();
        clearLu();
    }

    protected void updateDer(boolean termActiveStatusesHaveChanged) {
        filler.update(matrix, termActiveStatusesHaveChanged);
    }

    private void updateLu(boolean allowIncrementalUpdate) {
        if (lu != null) {
            Stopwatch stopwatch = Stopwatch.createStarted();

            lu.update(allowIncrementalUpdate);

            LOGGER.debug(PERFORMANCE_MARKER, "LU decomposition updated in {} us", stopwatch.elapsed(TimeUnit.MICROSECONDS));
        }
    }

    private void updateValues(boolean termActiveStatusesHaveChanged) {
        updateDer(termActiveStatusesHaveChanged);
        // when the structure of the matrix does not change when equations are switched, an incremental update can
        // always be tried: LU decomposition falls back to a full one if it is not numerically stable enough
        boolean allowIncrementalUpdate = filler.isStructureFixed() || !termActiveStatusesHaveChanged;
        try {
            updateLu(allowIncrementalUpdate);
        } catch (MatrixException ex) {
            if (allowIncrementalUpdate) {
                // Try another time without incremental
                if (filler.isStructureFixed()) {
                    // expected when equations have been switched: a pivot of the previous decomposition can be zero
                    LOGGER.debug("LU matrix cannot be updated in incremental mode. Retrying without incremental mode");
                } else {
                    LOGGER.warn("Exception when updating LU matrix in incremental mode. Retrying without incremental mode");
                }
                updateLu(false);
            } else {
                // Rethrow the exception
                throw ex;
            }
        }
    }

    public void forceUpdate() {
        update();
    }

    private void update() {
        if (status != Status.VALID) {
            switch (status) {
                case STRUCTURE_INVALID:
                    initMatrix();
                    break;

                case VALUES_INVALID:
                    updateValues(false);
                    break;

                case VALUES_AND_ZEROS_INVALID:
                    updateValues(true);
                    break;

                default:
                    break;
            }
            status = Status.VALID;
        }
    }

    public Matrix getMatrix() {
        update();
        return matrix;
    }

    /**
     * For consumers of {@link #getMatrix()} that require a square system without going through an LU decomposition.
     * Checked on the equation system rather than on the matrix, which is a square sub-matrix in fast decoupled mode.
     *
     * @throws com.powsybl.commons.PowsyblException if the equation system is not square
     */
    public void checkSquare() {
        filler.checkSolvable();
    }

    private LUDecomposition getLUDecomposition() {
        checkSquare();
        Matrix m = getMatrix();
        if (lu == null) {
            Stopwatch stopwatch = Stopwatch.createStarted();

            lu = m.decomposeLU();

            LOGGER.debug(PERFORMANCE_MARKER, "LU decomposition done in {} us", stopwatch.elapsed(TimeUnit.MICROSECONDS));
        }
        return lu;
    }

    /** Requires a square equation system. */
    public void solve(double[] b) {
        getLUDecomposition().solve(b);
    }

    /** Requires a square equation system. */
    public void solveTransposed(double[] b) {
        getLUDecomposition().solveTransposed(b);
    }

    /** Requires a square equation system. */
    public void solve(DenseMatrix b) {
        getLUDecomposition().solve(b);
    }

    /** Requires a square equation system. */
    public void solveTransposed(DenseMatrix b) {
        getLUDecomposition().solveTransposed(b);
    }

    @Override
    public void close() {
        equationSystem.getIndex().removeListener(this);
        equationSystem.getStateVector().removeListener(this);
        matrix = null;
        clearLu();
    }
}
