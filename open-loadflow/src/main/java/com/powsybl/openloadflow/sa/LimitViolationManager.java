/**
 * Copyright (c) 2022, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.sa;

import com.powsybl.contingency.violations.LimitViolation;
import com.powsybl.contingency.violations.LimitViolationBuilder;
import com.powsybl.contingency.violations.LimitViolationType;
import com.powsybl.iidm.network.*;
import com.powsybl.na.commons.Evaluable;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.network.LfBranch;
import com.powsybl.na.network.LfBus;
import com.powsybl.na.network.LfElement;
import com.powsybl.na.network.LfNetwork;
import com.powsybl.na.network.LimitScalingManager;
import com.powsybl.na.network.util.NetworkStateBranchFlows;
import com.powsybl.security.*;
import com.powsybl.security.limitscaling.LimitScaling;
import org.apache.commons.lang3.tuple.Pair;

import java.util.*;
import java.util.function.Predicate;

/**
 * Limit violation manager. A reference limit violation manager could be specified to only report violations that
 * are more severe than reference one.
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class LimitViolationManager {

    private final LimitViolationManager reference;

    private final LimitScalingManager limitScalingManager;

    private SecurityAnalysisParameters.IncreasedViolationsParameters parameters;

    private final Map<Pair<Object, String>, LimitViolation> violations = new LinkedHashMap<>(); // All limit violations indexed by network element and OperationalLimitsGroup (if it exists)

    private List<BranchSideLimits> branchLimits;

    /**
     * @param reference the violations before contingency, detected on the same network
     */
    public LimitViolationManager(LimitViolationManager reference, List<LimitScaling> limitScalings,
                                 SecurityAnalysisParameters.IncreasedViolationsParameters parameters) {
        this.reference = reference;
        if (reference != null) {
            this.parameters = Objects.requireNonNull(parameters);
        }
        this.limitScalingManager = LimitScalingManager.create(limitScalings);
    }

    public LimitViolationManager(List<LimitScaling> limitScalings) {
        this(null, limitScalings, null);
    }

    public List<LimitViolation> getLimitViolations() {
        return new ArrayList<>(violations.values());
    }

    /**
     * Detect violations on branches and on buses
     * @param network network on which the violation limits are checked
     * @param branchFlows branch flows of the current network state
     */
    public void detectViolations(LfNetwork network, NetworkStateBranchFlows branchFlows) {
        detectViolations(network, LfElement::isDisabled, branchFlows);
    }

    /**
     * Detect violations on branches and on buses
     * @param network network on which the violation limits are checked
     * @param isBranchDisabled predicate to evaluate if a branch of the network is disabled or not
     * @param branchFlows branch flows of the current network state
     */
    public void detectViolations(LfNetwork network, Predicate<LfBranch> isBranchDisabled, NetworkStateBranchFlows branchFlows) {
        Objects.requireNonNull(network);
        Objects.requireNonNull(branchFlows);

        // Detect violation limits on branches
        for (BranchSideLimits limits : getBranchLimits(network)) {
            if (!isBranchDisabled.test(limits.branch)) {
                detectBranchViolations(limits, branchFlows);
            }
        }

        // Detect violation limits on buses
        network.getBuses().stream().filter(b -> !b.isDisabled()).forEach(this::detectBusViolations);

        // Detect voltage angle limits
        network.getVoltageAngleLimits().stream()
                .filter(limit -> !limit.getFrom().isDisabled() && !limit.getTo().isDisabled())
                .forEach(this::detectVoltageAngleLimitViolations);
    }

    private static Pair<String, ThreeSides> getSubjectIdSide(LimitViolation limitViolation) {
        return Pair.of(limitViolation.getSubjectId(), limitViolation.getSide());
    }

    private void addLimitViolation(LimitViolation limitViolation, Pair<Object, String> key) {
        if (reference != null) {
            var referenceLimitViolation = reference.violations.get(key);
            if (referenceLimitViolation == null || !violationWeakenedOrEquivalent(referenceLimitViolation, limitViolation, parameters)) {
                violations.put(key, limitViolation);
            }
        } else {
            violations.put(key, limitViolation);
        }
    }

    private void addBranchLimitViolation(LimitViolation limitViolation) {
        addLimitViolation(limitViolation, Pair.of(getSubjectIdSide(limitViolation), limitViolation.getOperationalLimitsGroupId()));
    }

    private void addBusLimitViolation(LimitViolation limitViolation, LfBus bus) {
        addLimitViolation(limitViolation, Pair.of(bus.getId(), limitViolation.getOperationalLimitsGroupId()));
    }

    private void addVoltageAngleLimitViolation(LimitViolation limitViolation, LfNetwork.LfVoltageAngleLimit voltageAngleLimit) {
        addLimitViolation(limitViolation, Pair.of(voltageAngleLimit.getId(), limitViolation.getOperationalLimitsGroupId()));
    }

    /**
     * The limits of a given type at one side of a branch.
     * @param lowestValue the lowest limit of all the groups: most of the time it is enough to know that there is no violation,
     *                    without going through the limits, which is slow
     */
    private record BranchSideLimits(LfBranch branch, TwoSides side, LimitType type, List<LfBranch.LfLimitsGroup> groups, double lowestValue) {

        private static BranchSideLimits create(LfBranch branch, TwoSides side, LimitType type, LimitScalingManager limitScalingManager) {
            List<LfBranch.LfLimitsGroup> groups = side == TwoSides.ONE ? branch.getLimits1(type, limitScalingManager)
                                                                       : branch.getLimits2(type, limitScalingManager);
            double lowestValue = groups.stream()
                    .flatMap(group -> group.getSortedLimits().stream())
                    .mapToDouble(LfBranch.LfLimit::getScaledValue)
                    .filter(value -> !Double.isNaN(value))
                    .min().orElse(Double.NaN);
            return new BranchSideLimits(branch, side, type, groups, lowestValue);
        }

        private LfBus getBus() {
            return side == TwoSides.ONE ? branch.getBus1() : branch.getBus2();
        }
    }

    /**
     * Get the limits of all the branches. As it is slow compared to checking them, it is only done once per network, by the
     * reference if any.
     */
    private List<BranchSideLimits> getBranchLimits(LfNetwork network) {
        if (reference != null) {
            return reference.getBranchLimits(network);
        }
        if (branchLimits == null) {
            branchLimits = new ArrayList<>();
            for (LfBranch branch : network.getBranches()) {
                if (branch.getBus1() != null) {
                    addBranchLimits(branch, TwoSides.ONE);
                }
                if (branch.getBus2() != null) {
                    addBranchLimits(branch, TwoSides.TWO);
                }
            }
        }
        return branchLimits;
    }

    private void addBranchLimits(LfBranch branch, TwoSides side) {
        for (LimitType type : List.of(LimitType.CURRENT, LimitType.ACTIVE_POWER, LimitType.APPARENT_POWER)) {
            BranchSideLimits limits = BranchSideLimits.create(branch, side, type, limitScalingManager);
            if (!limits.groups.isEmpty()) {
                branchLimits.add(limits);
            }
        }
    }

    /**
     * Get the flow to compare with given limits. Only this flow is evaluated, as evaluating all the flows of the branch is slower.
     */
    private static double getFlow(BranchSideLimits limits, NetworkStateBranchFlows branchFlows) {
        LfBranch branch = limits.branch;
        if (branchFlows.isZeroImpedance(branch)) {
            // zero impedance branches have no flow evaluables: all their flows are computed per zero impedance network
            LfBranch.LfBranchResults flows = branchFlows.getFlows(branch);
            return limits.side == TwoSides.ONE ? getFlow(limits.type, flows::i1, flows::p1, flows::q1)
                                               : getFlow(limits.type, flows::i2, flows::p2, flows::q2);
        }
        return limits.side == TwoSides.ONE ? getFlow(limits.type, branch.getI1(), branch.getP1(), branch.getQ1())
                                           : getFlow(limits.type, branch.getI2(), branch.getP2(), branch.getQ2());
    }

    private static double getFlow(LimitType type, Evaluable i, Evaluable p, Evaluable q) {
        return switch (type) {
            case CURRENT -> i.eval();
            case ACTIVE_POWER -> p.eval();
            case APPARENT_POWER -> Math.hypot(p.eval(), q.eval()); // may be NaN for fictitious branches: no violation
            default -> throw new IllegalStateException("Unexpected branch limit type: " + type);
        };
    }

    private void detectBranchViolations(BranchSideLimits limits, NetworkStateBranchFlows branchFlows) {
        double flow = getFlow(limits, branchFlows);
        if (Math.abs(flow) > limits.lowestValue) {
            for (LfBranch.LfLimitsGroup group : limits.groups) {
                // only the most serious violation: limits are ordered by severity
                group.getSortedLimits().stream()
                        .filter(limit -> Math.abs(flow) > limit.getScaledValue())
                        .findFirst()
                        .ifPresent(limit -> addBranchLimitViolation(createLimitViolation(limits, group.getOperationalLimitsGroupId(), limit, flow)));
            }
        }
    }

    private static LimitViolation createLimitViolation(BranchSideLimits limits, String operationalLimitsGroupId, LfBranch.LfLimit limit, double value) {
        LfBranch branch = limits.branch;
        double scale = limits.type == LimitType.CURRENT ? PerUnit.ib(limits.getBus().getNominalV()) : PerUnit.SB;
        return new LimitViolationBuilder()
                .subject(branch.getMainOriginalId())
                .operationalLimitsGroupId(operationalLimitsGroupId)
                .type(LimitViolationType.valueOf(limits.type.name()))
                .limitName(limit.getName())
                .duration(limit.getAcceptableDuration())
                .limit(limit.getValue() * scale)
                .scaling(limit.getScaling())
                .value(value * scale)
                .side(branch.getOriginalSide().orElse(limits.side.toThreeSides()))
                .build();
    }

    /**
     * Detect violation limits on one branch and add them to the given list
     * @param bus branch of interest
     */
    private void detectBusViolations(LfBus bus) {
        // detect violation limits on a bus
        double scale = bus.getNominalV();
        double busV = bus.getV();
        if (!Double.isNaN(bus.getHighVoltageLimit()) && busV > bus.getHighVoltageLimit()) {
            LimitViolation limitViolationHigh = new LimitViolationBuilder()
                    .subject(bus.getVoltageLevelId())
                    .type(LimitViolationType.HIGH_VOLTAGE)
                    .limit(bus.getHighVoltageLimit() * scale)
                    .value(busV * scale)
                    .violationLocation(bus.getViolationLocation())
                    .build();
            addBusLimitViolation(limitViolationHigh, bus);
        }
        if (!Double.isNaN(bus.getLowVoltageLimit()) && busV < bus.getLowVoltageLimit()) {
            LimitViolation limitViolationLow = new LimitViolationBuilder()
                    .subject(bus.getVoltageLevelId())
                    .type(LimitViolationType.LOW_VOLTAGE)
                    .limit(bus.getLowVoltageLimit() * scale)
                    .value(busV * scale)
                    .violationLocation(bus.getViolationLocation())
                    .build();
            addBusLimitViolation(limitViolationLow, bus);
        }
    }

    /**
     * Detect violation limits on one voltage angle limit and add them to the given list
     * @param limit voltage angle limit of interest
     */
    private void detectVoltageAngleLimitViolations(LfNetwork.LfVoltageAngleLimit limit) {
        double difference = limit.getTo().getAngle() - limit.getFrom().getAngle();
        if (!Double.isNaN(limit.getHighValue()) && difference > limit.getHighValue()) {
            LimitViolation limitViolationHigh = new LimitViolationBuilder()
                    .subject(limit.getId())
                    .type(LimitViolationType.HIGH_VOLTAGE_ANGLE)
                    .limit(Math.toDegrees(limit.getHighValue()))
                    .value(Math.toDegrees(difference))
                    .build();
            addVoltageAngleLimitViolation(limitViolationHigh, limit);
        }
        if (!Double.isNaN(limit.getLowValue()) && difference < limit.getLowValue()) {
            LimitViolation limitViolationLow = new LimitViolationBuilder()
                    .subject(limit.getId())
                    .type(LimitViolationType.LOW_VOLTAGE_ANGLE)
                    .limit(Math.toDegrees(limit.getLowValue()))
                    .value(Math.toDegrees(difference))
                    .build();
            addVoltageAngleLimitViolation(limitViolationLow, limit);
        }
    }

    /**
     * Compares two limit violations
     * @param violation1 first limit violation
     * @param violation2 second limit violation
     * @return true if violation2 is weaker than or equivalent to violation1, otherwise false
     */
    public static boolean violationWeakenedOrEquivalent(LimitViolation violation1, LimitViolation violation2,
                                                        SecurityAnalysisParameters.IncreasedViolationsParameters violationsParameters) {
        if (violation2 != null && violation1.getLimitType() == violation2.getLimitType()) {
            if (violation2.getLimit() < violation1.getLimit()) {
                // the limit violated is smaller hence the violation is weaker, for flow violations only.
                // for voltage limits, we have only one limit by limit type.
                return true;
            }
            if (violation2.getLimit() == violation1.getLimit()) {
                // the limit violated is the same: we consider the violations equivalent if the new value is close to previous one.
                if (isFlowViolation(violation2)) {
                    return Math.abs(violation2.getValue()) <= Math.abs(violation1.getValue()) * (1 + violationsParameters.getFlowProportionalThreshold());
                } else if (violation2.getLimitType() == LimitViolationType.HIGH_VOLTAGE) {
                    double value = Math.min(violationsParameters.getHighVoltageAbsoluteThreshold(), violation1.getValue() * violationsParameters.getHighVoltageProportionalThreshold());
                    return violation2.getValue() <= violation1.getValue() + value;
                } else if (violation2.getLimitType() == LimitViolationType.LOW_VOLTAGE) {
                    return violation2.getValue() >= violation1.getValue() - Math.min(violationsParameters.getLowVoltageAbsoluteThreshold(),
                        violation1.getValue() * violationsParameters.getLowVoltageProportionalThreshold());
                } else {
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean isFlowViolation(LimitViolation limit) {
        return limit.getLimitType() == LimitViolationType.CURRENT || limit.getLimitType() == LimitViolationType.ACTIVE_POWER || limit.getLimitType() == LimitViolationType.APPARENT_POWER;
    }
}
