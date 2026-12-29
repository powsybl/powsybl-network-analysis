/**
 * Copyright (c) 2023, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.lf.outerloop;

import com.powsybl.commons.report.ReportNode;
import com.powsybl.iidm.network.TwoSides;
import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.equations.EquationSystem;
import com.powsybl.na.equations.EquationTerm;
import com.powsybl.na.equations.JacobianMatrix;
import com.powsybl.na.equations.Quantity;
import com.powsybl.na.network.*;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.lf.AbstractLoadFlowParameters;
import com.powsybl.openloadflow.lf.LoadFlowContext;
import com.powsybl.openloadflow.lf.util.LfReports;
import org.apache.commons.lang3.Range;
import org.slf4j.Logger;

import java.util.*;
import java.util.stream.Collectors;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public abstract class AbstractIncrementalPhaseControlOuterLoop<V extends Enum<V> & Quantity,
                                                               E extends Enum<E> & Quantity,
                                                               P extends AbstractLoadFlowParameters,
                                                               C extends LoadFlowContext<V, E, P>,
                                                               O extends OuterLoopContext<V, E, P, C>>
        extends AbstractPhaseControlOuterLoop<V, E, P, C, O> {

    public static final int MAX_DIRECTION_CHANGE = 3;
    public static final double MIN_TARGET_DEADBAND = 1 / PerUnit.SB; // 1 MW
    public static final double SENSI_EPS = 1e-6;
    public static final double PHASE_SHIFT_CROSS_IMPACT_MARGIN = 0.75;
    public static final String NAME = "IncrementalPhaseControl";
    protected final Logger logger;

    protected final int maxTapShift;

    private final OpenLoadFlowParameters.IncrementalControlInteractionScope interactionScope;

    protected AbstractIncrementalPhaseControlOuterLoop(Logger logger, int maxTapShift, OpenLoadFlowParameters.IncrementalControlInteractionScope interactionScope) {
        this.logger = Objects.requireNonNull(logger);
        this.maxTapShift = maxTapShift;
        this.interactionScope = Objects.requireNonNull(interactionScope);
    }

    @Override
    public void initialize(O context) {
        var contextData = new IncrementalContextData();
        context.setData(contextData);

        List<LfBranch> controllerBranches = getControllerBranches(context.getNetwork());
        for (LfBranch controllerBranch : controllerBranches) {
            contextData.getControllersContexts().put(controllerBranch.getId(), new IncrementalContextData.ControllerContext(MAX_DIRECTION_CHANGE));
        }

        fixPhaseShifterNecessaryForConnectivity(context.getNetwork(), controllerBranches);
    }

    public static double getHalfTargetDeadband(TransformerPhaseControl phaseControl) {
        return Math.max(phaseControl.getTargetDeadband(), MIN_TARGET_DEADBAND) / 2;
    }

    @Override
    public String getName() {
        return NAME;
    }

    public abstract static class AbstractSensitivityContext<V extends Enum<V> & Quantity, E extends Enum<E> & Quantity> {

        private final List<LfBranch> controllerBranches;
        private final EquationSystem<V, E> equationSystem;
        private final JacobianMatrix<V, E> jacobianMatrix;
        private final int[] controllerBranchIndex;
        private DenseMatrix sensitivities;

        protected AbstractSensitivityContext(LfNetwork network, List<LfBranch> controllerBranches,
                                  EquationSystem<V, E> equationSystem,
                                  JacobianMatrix<V, E> jacobianMatrix) {
            this.controllerBranches = Objects.requireNonNull(controllerBranches);
            this.equationSystem = Objects.requireNonNull(equationSystem);
            this.jacobianMatrix = Objects.requireNonNull(jacobianMatrix);
            controllerBranchIndex = LfBranch.createIndex(network, controllerBranches);
        }

        private DenseMatrix getSensitivities() {
            if (sensitivities == null) {
                sensitivities = calculateSensitivityValues(controllerBranches, controllerBranchIndex, equationSystem, jacobianMatrix);
            }
            return sensitivities;
        }

        public abstract DenseMatrix calculateSensitivityValues(List<LfBranch> controllerBranches, int[] controllerBranchIndex,
                                                               EquationSystem<V, E> equationSystem,
                                                               JacobianMatrix<V, E> jacobianMatrix);

        private EquationTerm<V, E> getP1(LfBranch controlledBranch) {
            return (EquationTerm<V, E>) controlledBranch.getP1();
        }

        private EquationTerm<V, E> getP2(LfBranch controlledBranch) {
            return (EquationTerm<V, E>) controlledBranch.getP2();
        }

        protected double calculateSensitivityFromA2S(LfBranch controllerBranch, EquationTerm<V, E> s) {
            return s.calculateSensi(getSensitivities(), controllerBranchIndex[controllerBranch.getNum()]);
        }

        public double calculateSensitivityFromA2P(LfBranch controllerBranch, LfBranch controlledBranch, TwoSides controlledSide) {
            var p = controlledSide == TwoSides.ONE ? getP1(controlledBranch) : getP2(controlledBranch);
            return calculateSensitivityFromA2S(controllerBranch, p);
        }
    }

    private static double getActivePower(TransformerPhaseControl phaseControl) {
        LfBranch controlledBranch = phaseControl.getControlledBranch();
        var p = phaseControl.getControlledSide() == TwoSides.ONE
                ? controlledBranch.getP1() : controlledBranch.getP2();
        return p.eval();
    }

    private static double getActivePowerMismatch(TransformerPhaseControl phaseControl) {
        return phaseControl.getTargetValue() - getActivePower(phaseControl);
    }

    /**
     * Find the groups of phase shifters connecting the same two buses.
     */
    private static List<List<TransformerPhaseControl>> findParallelPhaseControls(List<TransformerPhaseControl> phaseControls) {
        return phaseControls.stream()
                .collect(Collectors.groupingBy(phaseControl -> Set.copyOf(List.of(phaseControl.getControllerBranch().getBus1().getNum(), phaseControl.getControllerBranch().getBus2().getNum())),
                        LinkedHashMap::new, Collectors.toList()))
                .values().stream()
                .filter(parallelPhaseControls -> parallelPhaseControls.size() > 1)
                .toList();
    }

    /**
     * Move parallel phase shifters by the same phase shift. Moving only one of them mostly shifts the flow to the others, so
     * it corrects its own mismatch but worsens theirs: moves decided one by one could all be refused.
     * This is done only if all of them are out of their deadband and need a phase shift in the same direction, the smallest
     * one being used, limited to what all of them can reach. Otherwise they are handled individually.
     *
     * @return true if they have been moved
     */
    private boolean moveTogether(List<TransformerPhaseControl> parallelPhaseControls, AbstractSensitivityContext<V, E> sensitivityContext,
                                 IncrementalContextData contextData, IncrementalContextData.MismatchPrediction<TransformerPhaseControl> prediction,
                                 List<List<DiscreteControllerChange>> activePowerControlPstMoves) {
        LfBus bus1 = parallelPhaseControls.getFirst().getControllerBranch().getBus1();
        // phase shift, from bus1 to the other bus, needed by each of them if applied to all of them
        List<Double> neededShifts = new ArrayList<>();
        for (TransformerPhaseControl phaseControl : parallelPhaseControls) {
            double a2p = parallelPhaseControls.stream()
                    .map(TransformerPhaseControl::getControllerBranch)
                    .mapToDouble(branch -> getOrientation(branch, bus1)
                            * sensitivityContext.calculateSensitivityFromA2P(branch, phaseControl.getControlledBranch(), phaseControl.getControlledSide()))
                    .sum();
            double mismatch = prediction.getMismatch(phaseControl);
            if (Math.abs(mismatch) <= getHalfTargetDeadband(phaseControl) || Math.abs(a2p) <= SENSI_EPS) {
                return false;
            }
            neededShifts.add(mismatch / a2p);
        }
        if (neededShifts.stream().map(Math::signum).distinct().count() > 1) {
            return false;
        }
        double da = Math.toRadians(Collections.min(neededShifts, Comparator.comparingDouble(Math::abs)));

        List<LfBranch> branches = parallelPhaseControls.stream().map(TransformerPhaseControl::getControllerBranch).toList();
        Map<LfBranch, Integer> oldTapPositions = new LinkedHashMap<>();
        branches.forEach(branch -> oldTapPositions.put(branch, branch.getPiModel().getTapPosition()));

        // the phase shift all of them can reach, given their tap steps, tap limits and allowed directions
        double commonDa = shiftTogether(branches, bus1, da, contextData).values().stream()
                .min(Comparator.comparingDouble(Math::abs)).orElseThrow();
        restoreTapPositions(oldTapPositions);
        Map<LfBranch, Double> shifts = shiftTogether(branches, bus1, commonDa, contextData);
        if (shifts.values().stream().noneMatch(shift -> shift == 0)
                && prediction.applyIfImproved(parallelPhaseControls.getFirst(), phaseControl -> shifts.entrySet().stream()
                    .mapToDouble(e -> getOrientation(e.getKey(), bus1) * Math.toDegrees(e.getValue())
                            * sensitivityContext.calculateSensitivityFromA2P(e.getKey(), phaseControl.getControlledBranch(), phaseControl.getControlledSide()))
                    .sum())) {
            activePowerControlPstMoves.add(acceptMoveTogether(oldTapPositions, contextData));
            return true;
        }
        restoreTapPositions(oldTapPositions);
        return false;
    }

    /**
     * @return the phase shift done by each branch, from bus1 to the other bus, 0 if it has not moved
     */
    private Map<LfBranch, Double> shiftTogether(List<LfBranch> branches, LfBus bus1, double da, IncrementalContextData contextData) {
        Map<LfBranch, Double> shifts = new LinkedHashMap<>();
        for (LfBranch branch : branches) {
            PiModel piModel = branch.getPiModel();
            double oldA1 = piModel.getA1();
            boolean moved = piModel.updateTapPositionToReachNewA1(getOrientation(branch, bus1) * da, maxTapShift,
                    contextData.getControllersContexts().get(branch.getId()).getAllowedDirection()).isPresent();
            shifts.put(branch, moved ? getOrientation(branch, bus1) * (piModel.getA1() - oldA1) : 0d);
        }
        return shifts;
    }

    private static void restoreTapPositions(Map<LfBranch, Integer> tapPositions) {
        tapPositions.forEach((branch, tapPosition) -> branch.getPiModel().setTapPosition(tapPosition));
    }

    private List<DiscreteControllerChange> acceptMoveTogether(Map<LfBranch, Integer> oldTapPositions, IncrementalContextData contextData) {
        List<DiscreteControllerChange> changes = new ArrayList<>();
        oldTapPositions.forEach((branch, oldTapPosition) -> {
            int newTapPosition = branch.getPiModel().getTapPosition();
            contextData.getControllersContexts().get(branch.getId()).updateAllowedDirection(newTapPosition > oldTapPosition ? Direction.INCREASE : Direction.DECREASE);
            logger.debug("Controller branch '{}' change tap from {} to {} together with its parallel phase shifters to reach active power target",
                    branch.getId(), oldTapPosition, newTapPosition);
            changes.add(DiscreteControllerChange.ofTransformer(branch, oldTapPosition, newTapPosition));
        });
        return changes;
    }

    private static int getOrientation(LfBranch branch, LfBus bus1) {
        return branch.getBus1() == bus1 ? 1 : -1;
    }

    /**
     * @param activePowerControlPstMoves the moves done, each one being the tap changes of phase shifters moved together, or of a single one
     */
    protected static void reportActivePowerControlPstMoves(ReportNode iterationReportNode, List<List<DiscreteControllerChange>> activePowerControlPstMoves) {
        ReportNode summary = LfReports.reportActivePowerControlPstsChangedTaps(iterationReportNode, activePowerControlPstMoves.stream().mapToInt(List::size).sum());
        for (List<DiscreteControllerChange> changes : activePowerControlPstMoves) {
            ReportNode moveReportNode = changes.size() > 1 ? LfReports.reportParallelPstsMovedTogether(summary, changes.size()) : summary;
            changes.forEach(change -> LfReports.reportTransformerControlChangedTapsDetail(moveReportNode, change));
        }
    }

    protected void checkActivePowerControlPhaseControls(AbstractSensitivityContext<V, E> sensitivityContext, IncrementalContextData contextData,
                                                           List<TransformerPhaseControl> activePowerControlPhaseControls,
                                                           List<List<DiscreteControllerChange>> activePowerControlPstMoves) {

        // the flow of a lost or open controlled branch cannot be controlled, and must not influence the other phase shifters
        List<TransformerPhaseControl> phaseControls = activePowerControlPhaseControls.stream()
                .filter(phaseControl -> !phaseControl.getControlledBranch().isDisabled() && phaseControl.getControlledBranch().isConnectedAtBothSides())
                .toList();

        var prediction = new IncrementalContextData.MismatchPrediction<>(phaseControls,
                AbstractIncrementalPhaseControlOuterLoop::getActivePowerMismatch,
                AbstractIncrementalPhaseControlOuterLoop::getHalfTargetDeadband,
                interactionScope);

        Set<TransformerPhaseControl> movedTogether = new HashSet<>();
        if (interactionScope == OpenLoadFlowParameters.IncrementalControlInteractionScope.ALL_CONTROLLED_ELEMENTS) {
            for (List<TransformerPhaseControl> parallelPhaseControls : findParallelPhaseControls(phaseControls)) {
                if (moveTogether(parallelPhaseControls, sensitivityContext, contextData, prediction, activePowerControlPstMoves)) {
                    movedTogether.addAll(parallelPhaseControls);
                }
            }
        }

        for (TransformerPhaseControl phaseControl : prediction.sortByDecreasingExcess(phaseControls)) {
            if (movedTogether.contains(phaseControl)) {
                continue;
            }
            LfBranch controllerBranch = phaseControl.getControllerBranch();
            LfBranch controlledBranch = phaseControl.getControlledBranch();
            var controllerContext = contextData.getControllersContexts().get(controllerBranch.getId());
            // includes the effect of the moves of the other phase shifters already decided in this outer loop iteration
            double predictedMismatch = prediction.getMismatch(phaseControl);
            double halfTargetDeadband = getHalfTargetDeadband(phaseControl);
            if (Math.abs(predictedMismatch) > halfTargetDeadband) {
                double a2p = sensitivityContext.calculateSensitivityFromA2P(controllerBranch, controlledBranch, phaseControl.getControlledSide());
                if (Math.abs(a2p) > SENSI_EPS) {
                    double da = Math.toRadians(predictedMismatch / a2p);
                    logger.trace("Controlled branch '{}' active power is {} MW and predicted out of target value {} MW by {} MW (half deadband={} MW), a phase shift of {}° is required",
                            controlledBranch.getId(), getActivePower(phaseControl) * PerUnit.SB, phaseControl.getTargetValue() * PerUnit.SB,
                            predictedMismatch * PerUnit.SB, halfTargetDeadband * PerUnit.SB, Math.toDegrees(da));
                    PiModel piModel = controllerBranch.getPiModel();

                    int oldTapPosition = piModel.getTapPosition();
                    double oldA1 = piModel.getA1();
                    Range<Integer> tapPositionRange = piModel.getTapPositionRange();
                    piModel.updateTapPositionToReachNewA1(da, maxTapShift, controllerContext.getAllowedDirection()).ifPresent(direction -> {
                        double discreteDa = Math.toDegrees(piModel.getA1() - oldA1);
                        if (prediction.applyIfImproved(phaseControl, otherPhaseControl -> discreteDa * sensitivityContext.calculateSensitivityFromA2P(controllerBranch,
                                otherPhaseControl.getControlledBranch(), otherPhaseControl.getControlledSide()))) {
                            controllerContext.updateAllowedDirection(direction);
                        } else {
                            logger.trace("Controller branch '{}' tap is not changed from {} to {} because it would increase controlled active power mismatches",
                                    controllerBranch.getId(), oldTapPosition, piModel.getTapPosition());
                            piModel.setTapPosition(oldTapPosition);
                        }
                    });

                    if (piModel.getTapPosition() != oldTapPosition) {
                        logger.debug("Controller branch '{}' change tap from {} to {} to reach active power target (full range: {})", controllerBranch.getId(),
                                oldTapPosition, piModel.getTapPosition(), tapPositionRange);
                        DiscreteControllerChange change = DiscreteControllerChange.ofTransformer(controllerBranch, oldTapPosition, piModel.getTapPosition());
                        activePowerControlPstMoves.add(List.of(change));
                    }
                }
            }
        }
    }

}
