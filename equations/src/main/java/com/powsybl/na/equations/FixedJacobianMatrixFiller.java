/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import com.google.common.base.Stopwatch;
import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixFactory;
import gnu.trove.map.TIntIntMap;
import gnu.trove.map.hash.TIntIntHashMap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.powsybl.na.commons.Markers.PERFORMANCE_MARKER;

/**
 * Jacobian matrix filler of a {@link FixedEquationSystemIndex}: the structure of the matrix only depends on the
 * equations and on the variables that exist, and not on the ones that are active.
 *
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
class FixedJacobianMatrixFiller<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity> implements JacobianMatrixFiller {

    private final EquationSystem<V, E> equationSystem;

    private final FixedEquationSystemIndex<V, E> index;

    // by column, index of the diagonal element used when column is empty
    private int[] identityMatrixElementIndexes;

    // matrix element indexes of the equations which can be assigned to several columns
    private final Map<Equation<V, E>, int[][]> multiColumnEquationsMatrixElementIndexes = new HashMap<>();

    FixedJacobianMatrixFiller(EquationSystem<V, E> equationSystem, FixedEquationSystemIndex<V, E> index) {
        this.equationSystem = Objects.requireNonNull(equationSystem);
        this.index = Objects.requireNonNull(index);
    }

    /**
     * Fill a column of the matrix with zeros, an element being added only once for a given row.
     */
    private static final class ColumnFiller {

        private final TIntIntMap matrixElementIndexByRow = new TIntIntHashMap(16, 0.5f, -1, -1);

        private void reset() {
            matrixElementIndexByRow.clear();
        }

        private int addZeroAndGetIndex(Matrix matrix, int row, int column) {
            int matrixElementIndex = matrixElementIndexByRow.get(row);
            if (matrixElementIndex == -1) {
                matrixElementIndex = matrix.addAndGetIndex(row, column, 0);
                matrixElementIndexByRow.put(row, matrixElementIndex);
            }
            return matrixElementIndex;
        }
    }

    /**
     * Each column of the matrix is the union of the elements of all the equations (active or not)
     * that can be assigned to this column, plus a diagonal element which is used as an identity element when none of
     * these equations is active. Equations then only have to know the indexes of their own elements in the column they
     * are assigned to.
     */
    @Override
    public Matrix init(MatrixFactory matrixFactory) {
        Stopwatch stopwatch = Stopwatch.createStarted();

        int rowCount = index.getRowCount();
        int columnCount = index.getColumnCount();
        Matrix matrix = matrixFactory.create(rowCount, columnCount, rowCount * 3);

        // compute rows of the elements of all the equations of the arrays, even the inactive ones, without filling
        // any matrix
        for (EquationArray<V, E> equationArray : equationSystem.getEquationArrays()) {
            equationArray.der(null, true, true);
        }

        identityMatrixElementIndexes = new int[columnCount];
        multiColumnEquationsMatrixElementIndexes.clear();
        Map<Equation<V, E>, int[]> candidateColumnsByMultiColumnEquation = new HashMap<>();
        for (var multiColumnEquation : index.getMultiColumnEquations()) {
            candidateColumnsByMultiColumnEquation.put(multiColumnEquation.getEquation(), multiColumnEquation.getCandidateColumns());
        }

        ColumnFiller columnFiller = new ColumnFiller();
        List<List<Equation<V, E>>> candidateEquationsByColumn = index.getCandidateEquationsByColumn();
        for (int column = 0; column < columnCount; column++) {
            columnFiller.reset();
            for (Equation<V, E> equation : candidateEquationsByColumn.get(column)) {
                int[] variableRows = equation.getVariableRows();
                int[] matrixElementIndexes = new int[variableRows.length];
                for (int i = 0; i < variableRows.length; i++) {
                    matrixElementIndexes[i] = columnFiller.addZeroAndGetIndex(matrix, variableRows[i], column);
                }
                int[] candidateColumns = candidateColumnsByMultiColumnEquation.get(equation);
                if (candidateColumns == null) {
                    // equation is always assigned to this column
                    equation.setMatrixElementIndexes(matrixElementIndexes);
                } else {
                    int[][] matrixElementIndexesByCandidateColumn = multiColumnEquationsMatrixElementIndexes
                            .computeIfAbsent(equation, e -> new int[candidateColumns.length][]);
                    for (int i = 0; i < candidateColumns.length; i++) {
                        if (candidateColumns[i] == column) {
                            matrixElementIndexesByCandidateColumn[i] = matrixElementIndexes;
                        }
                    }
                }
            }
            identityMatrixElementIndexes[column] = columnFiller.addZeroAndGetIndex(matrix, column, column);
        }

        update(matrix, true);

        JacobianMatrix.LOGGER.debug(PERFORMANCE_MARKER, "Fixed Jacobian matrix built in {} us", stopwatch.elapsed(TimeUnit.MICROSECONDS));
        return matrix;
    }

    @Override
    public void update(Matrix matrix, boolean termActiveStatusesHaveChanged) {
        Stopwatch stopwatch = Stopwatch.createStarted();

        if (termActiveStatusesHaveChanged) {
            index.checkConsistency();

            // equations which can be assigned to several columns fill the elements of the column they are assigned to
            for (var multiColumnEquation : index.getMultiColumnEquations()) {
                Equation<V, E> equation = multiColumnEquation.getEquation();
                if (equation.isActive()) {
                    int[] candidateColumns = multiColumnEquation.getCandidateColumns();
                    int[][] matrixElementIndexesByCandidateColumn = multiColumnEquationsMatrixElementIndexes.get(equation);
                    for (int i = 0; i < candidateColumns.length; i++) {
                        if (candidateColumns[i] == equation.getColumn()) {
                            equation.setMatrixElementIndexes(matrixElementIndexesByCandidateColumn[i]);
                        }
                    }
                }
            }
        }

        matrix.reset();
        for (SingleEquation<V, E> eq : index.getSortedSingleEquationsToSolve()) {
            eq.der((variable, value, matrixElementIndex) -> {
                matrix.addQuickAtIndex(matrixElementIndex, value);
                return matrixElementIndex; // don't change element index
            });
        }
        for (EquationArray<V, E> equationArray : index.getSortedEquationArraysToSolve()) {
            equationArray.der(matrix, false, termActiveStatusesHaveChanged);
        }
        // identity for the variables which are not used anymore
        for (int emptyColumn : index.getEmptyColumns()) {
            matrix.setQuickAtIndex(identityMatrixElementIndexes[emptyColumn], 1);
        }

        JacobianMatrix.LOGGER.debug(PERFORMANCE_MARKER, "Fixed Jacobian matrix values updated in {} us", stopwatch.elapsed(TimeUnit.MICROSECONDS));
    }

    @Override
    public boolean isStructureFixed() {
        return true;
    }

    @Override
    public void checkSolvable() {
        index.checkConsistency();
    }
}
