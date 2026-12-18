/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac;

import com.powsybl.na.equations.EquationSystem;
import com.powsybl.na.equations.Variable;
import com.powsybl.na.equations.VariablePairing;
import com.powsybl.na.network.ElementType;
import com.powsybl.na.network.LfBranch;
import com.powsybl.na.network.LfBus;
import com.powsybl.na.network.LfNetwork;
import com.powsybl.na.network.LfSynchronousNetwork;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pairing of the equations with the variables of an AC equation system.
 *
 * <p>Equations that are alternatives of each other are attached to the same element and are paired with the same
 * variable of this element:</p>
 * <table>
 *     <caption>Variables and their paired equations</caption>
 *     <tr><th>Variable</th><th>Paired equations</th></tr>
 *     <tr><td>{@code BUS_PHI}</td><td>{@code BUS_TARGET_P}, {@code BUS_TARGET_PHI}, {@code BUS_DISTR_SLACK_P}</td></tr>
 *     <tr><td>{@code BUS_V}</td><td>{@code BUS_TARGET_Q}, {@code DISTR_Q}, {@code BUS_TARGET_V} (local voltage control)</td></tr>
 *     <tr><td>{@code BUS_TOTAL_Q}</td><td>{@code BUS_TARGET_V} (remote generator voltage control), {@code BUS_TOTAL_Q_ZERO}</td></tr>
 *     <tr><td>{@code BUS_COMMON_RHO}</td><td>{@code BUS_TARGET_V} (transformer voltage control), {@code BUS_COMMON_RHO_ZERO}</td></tr>
 *     <tr><td>{@code BUS_COMMON_SHUNT_B}</td><td>{@code BUS_TARGET_V} (shunt voltage control), {@code BUS_COMMON_SHUNT_B_ZERO}</td></tr>
 *     <tr><td>{@code BRANCH_TOTAL_Q}</td><td>{@code BRANCH_TARGET_Q1}, {@code BRANCH_TARGET_Q2}, {@code BRANCH_TOTAL_Q_ZERO}</td></tr>
 *     <tr><td>{@code BRANCH_RHO1}</td><td>{@code BRANCH_TARGET_RHO1}, {@code DISTR_RHO}</td></tr>
 *     <tr><td>{@code BRANCH_ALPHA1}</td><td>{@code BRANCH_TARGET_ALPHA1}, {@code BRANCH_TARGET_P1} and {@code BRANCH_TARGET_P2} of the controlled branch</td></tr>
 *     <tr><td>{@code SHUNT_B}</td><td>{@code SHUNT_TARGET_B}, {@code DISTR_SHUNT_B}</td></tr>
 *     <tr><td>{@code DUMMY_P}</td><td>{@code ZERO_PHI}, {@code DUMMY_TARGET_P}</td></tr>
 *     <tr><td>{@code DUMMY_Q}</td><td>{@code ZERO_V}, {@code DUMMY_TARGET_Q}</td></tr>
 * </table>
 *
 * <p>The voltage target of a bus is the only equation which is paired with several variables, as the variable it
 * determines depends on the kind of equipment that is holding the voltage. It is also the case of the angle target of
 * a reference bus which is not a slack bus: it is then paired with the angle of the first slack bus, which has no
 * active power balance.</p>
 *
 * <p>Asymmetrical and AC/DC equation systems are not supported.</p>
 *
 * @author Gautier Bureau {@literal <gautier.bureau at rte-france.com>}
 * @author Sylvestre Prabakaran {@literal <sylvestre.prabakaran at rte-france.com>}
 */
public final class AcVariablePairing implements VariablePairing<AcVariableType, AcEquationType> {

    private static final List<AcVariableType> BUS_TARGET_V_CANDIDATE_TYPES = List.of(AcVariableType.BUS_V,
                                                                                     AcVariableType.BUS_TOTAL_Q,
                                                                                     AcVariableType.BUS_COMMON_RHO,
                                                                                     AcVariableType.BUS_COMMON_SHUNT_B);

    private final LfNetwork network;

    public AcVariablePairing(LfNetwork network) {
        this.network = Objects.requireNonNull(network);
    }

    /**
     * Check that the fixed Jacobian matrix structure is supported for a network.
     */
    public static boolean isSupported(LfNetwork network) {
        return network.getDcBuses().isEmpty() && network.getVoltageSourceConverters().isEmpty();
    }

    @Override
    public ElementType getBlockElementType() {
        return ElementType.BUS;
    }

    @Override
    public List<AcVariableType> getBlockVariableTypes() {
        return List.of(AcVariableType.BUS_PHI, AcVariableType.BUS_V);
    }

    @Override
    public List<Variable<AcVariableType>> getCandidateVariables(EquationSystem<AcVariableType, AcEquationType> equationSystem,
                                                                AcEquationType equationType, int equationElementNum) {
        List<Variable<AcVariableType>> candidates = new ArrayList<>(1);
        switch (equationType) {
            case BUS_TARGET_P, BUS_DISTR_SLACK_P ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_PHI, candidates);
            case BUS_TARGET_PHI -> {
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_PHI, candidates);
                // when reference bus is not a slack bus, its active power balance is already paired with its angle:
                // angle target is then paired with the angle of a slack bus, which has no active power balance
                LfBus referenceBus = network.getBus(equationElementNum);
                if (!referenceBus.isSlack()) {
                    for (LfSynchronousNetwork synchronousNetwork : network.getSynchronousNetworks()) {
                        if (synchronousNetwork.getReferenceBus() == referenceBus) {
                            for (LfBus slackBus : synchronousNetwork.getSlackBuses()) {
                                addCandidate(equationSystem, slackBus.getNum(), AcVariableType.BUS_PHI, candidates);
                            }
                        }
                    }
                }
            }
            case BUS_TARGET_Q, DISTR_Q ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_V, candidates);
            case BUS_TARGET_V -> {
                for (AcVariableType variableType : BUS_TARGET_V_CANDIDATE_TYPES) {
                    addCandidate(equationSystem, equationElementNum, variableType, candidates);
                }
            }
            case BUS_TOTAL_Q_ZERO ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_TOTAL_Q, candidates);
            case BUS_COMMON_RHO_ZERO ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_COMMON_RHO, candidates);
            case BUS_COMMON_SHUNT_B_ZERO ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BUS_COMMON_SHUNT_B, candidates);
            case BRANCH_TARGET_Q1, BRANCH_TARGET_Q2, BRANCH_TOTAL_Q_ZERO ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BRANCH_TOTAL_Q, candidates);
            case BRANCH_TARGET_RHO1, DISTR_RHO ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BRANCH_RHO1, candidates);
            case BRANCH_TARGET_ALPHA1 ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.BRANCH_ALPHA1, candidates);
            case BRANCH_TARGET_P1, BRANCH_TARGET_P2 -> {
                // the active power target of a controlled branch is an alternative of the constant phase shift of
                // its controller branch
                LfBranch controlledBranch = network.getBranch(equationElementNum);
                controlledBranch.getPhaseControl().ifPresent(phaseControl ->
                        addCandidate(equationSystem, phaseControl.getControllerBranch().getNum(), AcVariableType.BRANCH_ALPHA1, candidates));
            }
            case SHUNT_TARGET_B, DISTR_SHUNT_B ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.SHUNT_B, candidates);
            case ZERO_PHI, DUMMY_TARGET_P ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.DUMMY_P, candidates);
            case ZERO_V, DUMMY_TARGET_Q ->
                addCandidate(equationSystem, equationElementNum, AcVariableType.DUMMY_Q, candidates);
            default -> {
                // not supported: no candidate
            }
        }
        return candidates;
    }

    private static void addCandidate(EquationSystem<AcVariableType, AcEquationType> equationSystem, int elementNum,
                                     AcVariableType variableType, List<Variable<AcVariableType>> candidates) {
        equationSystem.getVariableSet().findVariable(elementNum, variableType)
                .filter(variable -> !candidates.contains(variable))
                .ifPresent(candidates::add);
    }
}
