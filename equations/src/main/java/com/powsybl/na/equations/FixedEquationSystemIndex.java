/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import com.powsybl.commons.PowsyblException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * An equation system index where rows and columns do not depend on the activation status of the equations and of the
 * variables, so that the Jacobian matrix keeps the same structure when equations are switched (for instance when a
 * bus is switched from PV to PQ).
 *
 * <ul>
 *     <li>All the variables of the variable set have a row, even the ones that are not used anymore by any active
 *     equation (deactivated variables).</li>
 *     <li>Each variable owns the column which has the same index as its row. Equations are assigned to the column of
 *     one of the variables they are paired with (see {@link VariablePairing}). Several equations can be assigned to
 *     the same column as long as at most one of them is active.</li>
 *     <li>A column without any active equation (empty column) must be the column of a deactivated variable: an
 *     identity element is then expected at the diagonal of the Jacobian matrix.</li>
 * </ul>
 *
 * <p>Rows and columns are only recomputed when equations or equation terms are created or removed.</p>
 *
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public class FixedEquationSystemIndex<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity>
        extends EquationSystemIndex<V, E> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FixedEquationSystemIndex.class);

    /**
     * An equation which is paired with several variables: its column depends on the equations that are active.
     */
    public static final class MultiColumnEquation<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity> {

        private final Equation<V, E> equation;

        private final int[] candidateColumns;

        private MultiColumnEquation(Equation<V, E> equation, int[] candidateColumns) {
            this.equation = equation;
            this.candidateColumns = candidateColumns;
        }

        public Equation<V, E> getEquation() {
            return equation;
        }

        public int[] getCandidateColumns() {
            return candidateColumns;
        }
    }

    private final VariablePairing<V, E> variablePairing;

    // rows and candidate columns are valid
    private boolean structureValid = false;

    // indexed by row
    private List<Variable<V>> variablesByRow = Collections.emptyList();

    // indexed by column, all the equations (active or not) that can be assigned to this column
    private List<List<Equation<V, E>>> candidateEquationsByColumn = Collections.emptyList();

    private final List<MultiColumnEquation<V, E>> multiColumnEquations = new ArrayList<>();

    private final Set<Equation<V, E>> multiColumnEquationSet = new HashSet<>();

    // equations which are not paired with any variable: they cannot be solved
    private final List<Equation<V, E>> unpairedEquations = new ArrayList<>();

    // indexed by column, the active equation or null if the column is empty
    private Equation<V, E>[] activeEquationByColumn;

    private int[] emptyColumns = new int[0];

    // not null if active equations and variables cannot be solved with current pairing
    private String inconsistency;

    public FixedEquationSystemIndex(EquationSystem<V, E> equationSystem, VariablePairing<V, E> variablePairing) {
        super(equationSystem);
        this.variablePairing = variablePairing;
    }

    private void invalidateStructure(Object event, Object equationType) {
        if (structureValid) {
            LOGGER.debug("Fixed index structure invalidated by {} ({})", event, equationType);
            structureValid = false;
            equationsIndexValid = false;
            variablesIndexValid = false;
            // listeners have to be notified as soon as the structure is invalid and not when it is rebuilt, which
            // could happen while they are updating themselves
            notifyEquationIndexOrderChange();
        }
    }

    @Override
    public void onEquationChange(SingleEquation<V, E> equation, EquationEventType eventType) {
        super.onEquationChange(equation, eventType);
        if (eventType == EquationEventType.EQUATION_CREATED || eventType == EquationEventType.EQUATION_REMOVED) {
            invalidateStructure(eventType, equation.getType());
        }
    }

    @Override
    public void onEquationTermChange(SingleEquationTerm<V, E> term, EquationTermEventType eventType) {
        super.onEquationTermChange(term, eventType);
        if (eventType == EquationTermEventType.EQUATION_TERM_ADDED) {
            invalidateStructure(eventType, term.getEquation().getType());
        }
    }

    @Override
    public void onEquationTermArrayChange(EquationTermArray<V, E> equationTermArray, int termNum, EquationTermEventType eventType) {
        super.onEquationTermArrayChange(equationTermArray, termNum, eventType);
        if (eventType == EquationTermEventType.EQUATION_TERM_ADDED) {
            invalidateStructure(eventType, equationTermArray.getEquationArray().getType());
        }
    }

    @Override
    protected void deactivateEquation(SingleEquation<V, E> equation) {
        // column is kept
    }

    @Override
    protected void deactivateVariableRow(Variable<V> variable) {
        // row is kept
    }

    @Override
    public void updateWithSeparation(Predicate<E> isEquationSeparatedInFirstPart, Predicate<V> isVariableSeparatedInFirstPart) {
        throw new PowsyblException("Separation of equations and variables is not supported with a fixed index");
    }

    private void updateRows() {
        List<Variable<V>> newVariablesByRow = new ArrayList<>();
        Set<Variable<V>> blockVariables = new HashSet<>();
        // variables that are sorted element by element
        int elementCount = equationSystem.getElementCount(variablePairing.getBlockElementType());
        List<V> blockVariableTypes = variablePairing.getBlockVariableTypes();
        for (int elementNum = 0; elementNum < elementCount; elementNum++) {
            for (V variableType : blockVariableTypes) {
                Variable<V> variable = equationSystem.getVariable(elementNum, variableType);
                blockVariables.add(variable);
                newVariablesByRow.add(variable);
            }
        }
        // then all the other ones
        equationSystem.getVariableSet().getVariables().stream()
                .filter(variable -> !blockVariables.contains(variable))
                .sorted()
                .forEach(newVariablesByRow::add);
        for (int row = 0; row < newVariablesByRow.size(); row++) {
            newVariablesByRow.get(row).setRow(row);
        }
        variablesByRow = newVariablesByRow;
        rowCount = newVariablesByRow.size();
    }

    private void addCandidateEquation(Equation<V, E> equation) {
        int[] candidateColumns = variablePairing.getCandidateVariables(equationSystem, equation.getType(), equation.getElementNum())
                .stream()
                .mapToInt(Variable::getRow)
                .toArray();
        for (int candidateColumn : candidateColumns) {
            candidateEquationsByColumn.get(candidateColumn).add(equation);
        }
        if (candidateColumns.length == 0) {
            equation.setColumn(-1);
            unpairedEquations.add(equation);
        } else if (candidateColumns.length == 1) {
            equation.setColumn(candidateColumns[0]);
        } else {
            equation.setColumn(candidateColumns[0]);
            multiColumnEquations.add(new MultiColumnEquation<>(equation, candidateColumns));
            multiColumnEquationSet.add(equation);
        }
    }

    private void updateCandidateColumns() {
        columnCount = rowCount;
        candidateEquationsByColumn = new ArrayList<>(columnCount);
        for (int column = 0; column < columnCount; column++) {
            candidateEquationsByColumn.add(new ArrayList<>(2));
        }
        multiColumnEquations.clear();
        multiColumnEquationSet.clear();
        unpairedEquations.clear();
        equationSystem.getEquations().stream().sorted().forEach(this::addCandidateEquation);
        for (EquationArray<V, E> equationArray : equationSystem.getEquationArrays()) {
            for (int elementNum = 0; elementNum < equationArray.getElementCount(); elementNum++) {
                addCandidateEquation(equationArray.getElement(elementNum));
            }
        }
    }

    private void setInconsistency(String message) {
        if (inconsistency == null) {
            inconsistency = message;
        }
    }

    @SuppressWarnings("unchecked")
    private void updateActiveEquations() {
        inconsistency = null;
        if (activeEquationByColumn == null || activeEquationByColumn.length != columnCount) {
            activeEquationByColumn = new Equation[columnCount];
        } else {
            Arrays.fill(activeEquationByColumn, null);
        }
        // first the equations which have only one candidate column
        for (int column = 0; column < columnCount; column++) {
            for (Equation<V, E> equation : candidateEquationsByColumn.get(column)) {
                if (equation.isActive() && !multiColumnEquationSet.contains(equation)) {
                    if (activeEquationByColumn[column] != null) {
                        setInconsistency("Equations " + activeEquationByColumn[column] + " and " + equation
                                + " are both active and paired with variable " + variablesByRow.get(column));
                    } else {
                        activeEquationByColumn[column] = equation;
                    }
                }
            }
        }

        // then the ones which have to be assigned to a free column
        for (MultiColumnEquation<V, E> multiColumnEquation : multiColumnEquations) {
            Equation<V, E> equation = multiColumnEquation.equation;
            if (equation.isActive()) {
                boolean assigned = false;
                for (int candidateColumn : multiColumnEquation.candidateColumns) {
                    if (activeEquationByColumn[candidateColumn] == null) {
                        activeEquationByColumn[candidateColumn] = equation;
                        equation.setColumn(candidateColumn);
                        assigned = true;
                        break;
                    }
                }
                if (!assigned) {
                    setInconsistency("Equation " + equation + " is active but all the variables it is paired with are already paired with another active equation");
                }
            }
        }

        for (Equation<V, E> equation : unpairedEquations) {
            if (equation.isActive()) {
                setInconsistency("Equation " + equation + " is active but is not paired with any variable");
            }
        }

        // an empty column has to be the one of a deactivated variable, and conversely
        int emptyColumnCount = 0;
        int[] newEmptyColumns = new int[columnCount];
        for (int column = 0; column < columnCount; column++) {
            Variable<V> variable = variablesByRow.get(column);
            boolean variableActive = sortedMapVariablesToFindRefCount.containsKey(variable);
            if (activeEquationByColumn[column] == null) {
                newEmptyColumns[emptyColumnCount++] = column;
                if (variableActive) {
                    setInconsistency("Variable " + variable + " is not paired with any active equation");
                }
            } else if (!variableActive) {
                setInconsistency("Equation " + activeEquationByColumn[column] + " is active but is paired with variable "
                        + variable + " which is not used by any active equation");
            }
        }
        emptyColumns = Arrays.copyOf(newEmptyColumns, emptyColumnCount);
    }

    @Override
    protected void update() {
        if (!structureValid) {
            updateRows();
            updateCandidateColumns();
            structureValid = true;
            equationsIndexValid = false;
            variablesIndexValid = false;
            LOGGER.debug("Fixed index structure updated ({} rows and columns, {} equations paired with several variables)",
                    rowCount, multiColumnEquations.size());
        }
        if (!variablesIndexValid) {
            // only active variables, as with a classical index
            sortedVariablesToFind = variablesByRow.stream()
                    .filter(sortedMapVariablesToFindRefCount::containsKey)
                    .toList();
        }
        if (!equationsIndexValid || !variablesIndexValid) {
            sortedSingleEquationsToSolve = sortedSetSingleEquationsToSolve.stream().toList();
            sortedEquationArraysToSolve = List.copyOf(equationSystem.getEquationArrays());
            updateActiveEquations();
            equationsIndexValid = true;
            variablesIndexValid = true;
        }
    }

    /**
     * Check that active equations and variables can be solved with current pairing, which requires that each active
     * variable is paired with exactly one active equation.
     */
    public void checkConsistency() {
        update();
        if (inconsistency != null) {
            throw new PowsyblException("Equation system cannot be solved with a fixed index: " + inconsistency);
        }
    }

    @Override
    public Equation<V, E> getEquationAtColumn(int column) {
        update();
        return activeEquationByColumn[column];
    }

    /**
     * Get, for each column, all the equations (active or not) that can be assigned to this column.
     */
    public List<List<Equation<V, E>>> getCandidateEquationsByColumn() {
        update();
        return candidateEquationsByColumn;
    }

    public List<MultiColumnEquation<V, E>> getMultiColumnEquations() {
        update();
        return multiColumnEquations;
    }

    /**
     * Get columns without any active equation.
     */
    public int[] getEmptyColumns() {
        update();
        return emptyColumns;
    }

    @Override
    public boolean isFixed() {
        return true;
    }

    @Override
    public JacobianMatrixFiller createJacobianMatrixFiller() {
        return new FixedJacobianMatrixFiller<>(equationSystem, this);
    }

    @Override
    public int getEquationToSolveCount() {
        update();
        return columnCount - emptyColumns.length;
    }

    @Override
    public List<Variable<V>> getVariablesWithRow() {
        update();
        return variablesByRow;
    }
}
