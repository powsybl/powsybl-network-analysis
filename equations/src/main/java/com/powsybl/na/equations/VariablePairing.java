/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations;

import com.powsybl.na.network.ElementType;

import java.util.List;

/**
 * Pairing of the equations with the variables of an equation system, used to give a fixed structure to the Jacobian
 * matrix (see {@link FixedEquationSystemIndex}).
 *
 * <p>Each variable owns a column of the Jacobian matrix, which has the same index as its row. An equation is paired
 * with a variable when it is allowed to fill the column of this variable. Several equations can be paired with the
 * same variable as long as at most one of them is active at a time: they are alternatives of each other (for instance
 * the reactive power balance and the voltage target of a bus).</p>
 *
 * @author Gautier Bureau {@literal <gautier.bureau at rte-france.com>}
 */
public interface VariablePairing<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity> {

    /**
     * Get the variables an equation can be paired with, sorted by preference. Only variables that already exist in the
     * variable set of the equation system are returned.
     *
     * <p>Most of the equations have only one candidate. An equation has several ones when the variable it determines
     * depends on the state of the equation system (for instance a voltage target, which is paired with a different
     * variable depending on the kind of equipment that is holding the voltage).</p>
     */
    List<Variable<V>> getCandidateVariables(EquationSystem<V, E> equationSystem, E equationType, int equationElementNum);

    /**
     * Type of the elements whose variables are placed first and contiguously, element by element, in the matrix.
     */
    ElementType getBlockElementType();

    /**
     * Types of variables that are placed first and contiguously, element by element, in the matrix.
     */
    List<V> getBlockVariableTypes();
}
