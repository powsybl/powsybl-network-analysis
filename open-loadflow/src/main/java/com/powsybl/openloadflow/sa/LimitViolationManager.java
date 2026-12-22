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
import java.util.stream.Collectors;

/**
 * Limit violation manager. A reference limit violation manager could be specified to only report violations that
 * are more severe than reference one.
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class LimitViolationManager {

    private final LimitViolationManager reference;

    private final Network iidmNetwork;

    private final LimitScalingManager limitScalingManager;

    private SecurityAnalysisParameters.IncreasedViolationsParameters parameters;

    private final Map<Pair<Object, String>, LimitViolation> violations = new LinkedHashMap<>(); // All limit violations indexed by network element and OperationalLimitsGroup (if it exists)

    public LimitViolationManager(Network iidmNetwork, LfNetwork lfNetwork, List<LimitScaling> limitScalings) {
        this(null, Objects.requireNonNull(iidmNetwork), limitScalings, null);
        Objects.requireNonNull(lfNetwork).getBranches().forEach(branch -> branch.initializeSensibleLimits(this.limitScalingManager));
    }

    public LimitViolationManager(LimitViolationManager reference, List<LimitScaling> limitScalings,
                                 SecurityAnalysisParameters.IncreasedViolationsParameters parameters) {
        this(reference, Objects.requireNonNull(reference, "reference").iidmNetwork, limitScalings, parameters);
    }

    private LimitViolationManager(LimitViolationManager reference, Network iidmNetwork, List<LimitScaling> limitScalings,
                                  SecurityAnalysisParameters.IncreasedViolationsParameters parameters) {
        this.reference = reference;
        this.iidmNetwork = iidmNetwork;
        if (reference != null) {
            this.parameters = Objects.requireNonNull(parameters);
        }
        this.limitScalingManager = LimitScalingManager.create(limitScalings);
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
        network.getBranches().stream().filter(b -> !isBranchDisabled.test(b)).forEach(b -> detectBranchViolations(b, branchFlows));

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

    private record BranchSideInfo(String subjectId, ThreeSides originalSide, double nominalV,
                                  List<OperationalLimitsGroup> limitsGroups) {
    }

    private static LfBranch.SensibleLimit getBranchSideLimits(LfBranch branch, TwoSides side) {
        LfBus bus = side == TwoSides.ONE ? branch.getBus1() : branch.getBus2();
        if (bus == null) {
            return LfBranch.SensibleLimit.EMPTY;
        }
        return side == TwoSides.ONE ? branch.getSensibleLimit1() : branch.getSensibleLimit2();
    }

    /**
     * Flows are given as {@link Evaluable} rather than values so that only the quantities whose sensible limit is
     * exceeded are evaluated. IIDM limits are read only after one of these thresholds has been exceeded.
     */
    private void detectBranchSideViolations(LfBranch branch, TwoSides side, LfBranch.SensibleLimit limits,
                                            Evaluable i, Evaluable p, Evaluable q) {
        boolean hasCurrentLimit = limits.hasCurrentLimit();
        boolean hasActivePowerLimit = limits.hasActivePowerLimit();
        boolean hasApparentPowerLimit = limits.hasApparentPowerLimit();
        if (!hasCurrentLimit && !hasActivePowerLimit && !hasApparentPowerLimit) {
            return;
        }

        double iValue = hasCurrentLimit ? i.eval() : Double.NaN;
        double pValue = hasActivePowerLimit || hasApparentPowerLimit ? p.eval() : Double.NaN;
        double qValue = hasApparentPowerLimit ? q.eval() : Double.NaN;
        boolean currentExceeded = hasCurrentLimit && iValue > limits.current();
        boolean activePowerExceeded = hasActivePowerLimit && Math.abs(pValue) > limits.activePower();
        double apparentPowerValue = hasApparentPowerLimit ? Math.hypot(pValue, qValue) : Double.NaN;
        boolean apparentPowerExceeded = hasApparentPowerLimit && !Double.isNaN(apparentPowerValue)
                && apparentPowerValue > limits.apparentPower();
        if (!currentExceeded && !activePowerExceeded && !apparentPowerExceeded) {
            return;
        }

        BranchSideInfo branchSideInfo = getBranchSideInfo(branch, side);
        if (branchSideInfo == null) {
            throw new IllegalStateException("No IIDM limits holder for branch '" + branch.getId() + "' side " + side);
        }
        if (currentExceeded) {
            detectBranchViolations(branchSideInfo, iValue, LimitType.CURRENT);
        }
        if (activePowerExceeded) {
            detectBranchViolations(branchSideInfo, pValue, LimitType.ACTIVE_POWER);
        }
        if (apparentPowerExceeded) {
            detectBranchViolations(branchSideInfo, apparentPowerValue, LimitType.APPARENT_POWER);
        }
    }

    /**
     * Detect violation limits on one branch and add them to the given list
     * @param branch branch of interest
     * @param branchFlows branch flows of the current network state
     */
    private void detectBranchViolations(LfBranch branch, NetworkStateBranchFlows branchFlows) {
        LfBranch.SensibleLimit limits1 = getBranchSideLimits(branch, TwoSides.ONE);
        LfBranch.SensibleLimit limits2 = getBranchSideLimits(branch, TwoSides.TWO);
        if (limits1.isEmpty() && limits2.isEmpty()) {
            // limits are fetched before flows so that zero impedance flows, computed on the whole zero impedance
            // network at first request, are never computed for branches without limits
            return;
        }

        // Each operational limits group reports its first exceeded limit; all groups are inspected.
        if (branchFlows.isZeroImpedance(branch)) {
            // zero impedance branches have no flow evaluables: all their flows are computed per zero impedance network
            LfBranch.LfBranchResults flows = branchFlows.getFlows(branch);
            detectBranchSideViolations(branch, TwoSides.ONE, limits1, flows::i1, flows::p1, flows::q1);
            detectBranchSideViolations(branch, TwoSides.TWO, limits2, flows::i2, flows::p2, flows::q2);
        } else {
            // NetworkStateBranchFlows.getFlows would also work for impedant branches, but it eagerly evaluates the six
            // flows (p, q, i on both sides). Passing the branch evaluables instead defers evaluation to the quantities
            // that actually have limits, typically only the currents.
            detectBranchSideViolations(branch, TwoSides.ONE, limits1, branch.getI1(), branch.getP1(), branch.getQ1());
            detectBranchSideViolations(branch, TwoSides.TWO, limits2, branch.getI2(), branch.getP2(), branch.getQ2());
        }
    }

    private BranchSideInfo getBranchSideInfo(LfBranch branch, TwoSides side) {
        String id = branch.getMainOriginalId();
        return switch (branch.getBranchType()) {
            case LINE -> createBranchSideInfo(iidmNetwork.getLine(id), side, id);
            case TRANSFO_2 -> createBranchSideInfo(iidmNetwork.getTwoWindingsTransformer(id), side, id);
            case TRANSFO_3_LEG_1, TRANSFO_3_LEG_2, TRANSFO_3_LEG_3 -> {
                if (side == TwoSides.TWO) {
                    yield null;
                }
                ThreeWindingsTransformer transformer = iidmNetwork.getThreeWindingsTransformer(id);
                ThreeSides originalSide = branch.getOriginalSide().orElseThrow();
                ThreeWindingsTransformer.Leg leg = transformer.getLeg(originalSide);
                yield new BranchSideInfo(transformer.getId(), originalSide, getNominalV(leg.getTerminal()),
                        leg.getAllSelectedOperationalLimitsGroups());
            }
            case BOUNDARY_LINE -> {
                if (side == TwoSides.TWO) {
                    yield null;
                }
                BoundaryLine boundaryLine = iidmNetwork.getBoundaryLine(id);
                yield new BranchSideInfo(boundaryLine.getId(), side.toThreeSides(), getNominalV(boundaryLine.getTerminal()),
                        boundaryLine.getAllSelectedOperationalLimitsGroups());
            }
            case TIE_LINE -> {
                TieLine tieLine = iidmNetwork.getTieLine(id);
                BoundaryLine boundaryLine = side == TwoSides.ONE ? tieLine.getBoundaryLine1() : tieLine.getBoundaryLine2();
                yield new BranchSideInfo(tieLine.getId(), side.toThreeSides(), getNominalV(boundaryLine.getTerminal()),
                        boundaryLine.getAllSelectedOperationalLimitsGroups());
            }
            case SWITCH -> null;
        };
    }

    private static BranchSideInfo createBranchSideInfo(Branch<?> branch, TwoSides side, String subjectId) {
        return new BranchSideInfo(subjectId, side.toThreeSides(), getNominalV(branch.getTerminal(side)),
                branch.getAllSelectedOperationalLimitsGroups(side));
    }

    private static double getNominalV(Terminal terminal) {
        return terminal.getVoltageLevel().getNominalV();
    }

    private static List<OperationalLimitsGroup> getLimitsGroups(BranchSideInfo branchSideInfo, LimitType type) {
        // Keep the same hash-map iteration order as the former LfBranch limit adapter.
        return branchSideInfo.limitsGroups().stream()
                .filter(group -> group.getLoadingLimits(type).isPresent())
                .collect(Collectors.toMap(OperationalLimitsGroup::getId, group -> group))
                .values().stream().toList();
    }

    private void detectBranchViolations(BranchSideInfo branchSideInfo, double value, LimitType type) {
        for (OperationalLimitsGroup limitsGroup : getLimitsGroups(branchSideInfo, type)) {
            LoadingLimits loadingLimits = limitsGroup.getLoadingLimits(type).orElseThrow();
            LimitViolation limitViolation = createLimitViolation(branchSideInfo, limitsGroup.getId(), loadingLimits, type, value);
            if (limitViolation != null) {
                addBranchLimitViolation(limitViolation);
            }
        }
    }

    private LimitViolation createLimitViolation(BranchSideInfo branchSideInfo, String operationalLimitsGroupId,
                                                LoadingLimits loadingLimits, LimitType type, double value) {
        double scale = getScaleForLimitType(type, branchSideInfo.nominalV());
        double toPerUnit = 1.0 / scale;
        double[] limitScalings = LimitScalingManager.createLimitScalings(limitScalingManager, loadingLimits, branchSideInfo.nominalV());
        List<LoadingLimits.TemporaryLimit> temporaryLimits = new ArrayList<>(loadingLimits.getTemporaryLimits());
        int previousDuration = 0;
        boolean hasTemporaryLimit = false;

        // IIDM temporary limits are in descending duration order. The former LfLimitsGroup reversed them and then
        // shifted the acceptable durations; reproduce that behavior without storing LfLimit objects.
        for (int i = temporaryLimits.size() - 1; i >= 0; i--) {
            LoadingLimits.TemporaryLimit temporaryLimit = temporaryLimits.get(i);
            if (temporaryLimit.getAcceptableDuration() != 0) {
                double scaling = getScaling(limitScalings, i + 1);
                double scaledValue = temporaryLimit.getValue() * toPerUnit * scaling;
                if (isViolation(value, type, scaledValue)) {
                    return buildLimitViolation(branchSideInfo, operationalLimitsGroupId, type, temporaryLimit.getName(),
                            previousDuration, temporaryLimit.getValue(), scaling, value, scale);
                }
                previousDuration = temporaryLimit.getAcceptableDuration();
                hasTemporaryLimit = true;
            }
        }

        double scaling = getScaling(limitScalings, 0);
        double scaledValue = loadingLimits.getPermanentLimit() * toPerUnit * scaling;
        if (isViolation(value, type, scaledValue)) {
            return buildLimitViolation(branchSideInfo, operationalLimitsGroupId, type, loadingLimits.getPermanentLimitName(),
                    hasTemporaryLimit ? previousDuration : Integer.MAX_VALUE, loadingLimits.getPermanentLimit(), scaling, value, scale);
        }
        return null;
    }

    private static LimitViolation buildLimitViolation(BranchSideInfo branchSideInfo, String operationalLimitsGroupId,
                                                      LimitType type, String limitName, int acceptableDuration,
                                                      double originalLimit, double scaling, double value, double scale) {
        return new LimitViolationBuilder()
                .subject(branchSideInfo.subjectId())
                .operationalLimitsGroupId(operationalLimitsGroupId)
                .type(getLimitViolationType(type))
                .limitName(limitName)
                .duration(acceptableDuration)
                .limit(originalLimit)
                .scaling(scaling)
                .value(value * scale)
                .side(branchSideInfo.originalSide())
                .build();
    }

    private static LimitViolationType getLimitViolationType(LimitType type) {
        return switch (type) {
            case CURRENT -> LimitViolationType.CURRENT;
            case ACTIVE_POWER -> LimitViolationType.ACTIVE_POWER;
            case APPARENT_POWER -> LimitViolationType.APPARENT_POWER;
            default -> throw new UnsupportedOperationException(String.format("Getting %s limits is not supported.", type.name()));
        };
    }

    private static boolean isViolation(double value, LimitType type, double scaledLimit) {
        return switch (type) {
            case CURRENT, APPARENT_POWER -> value > scaledLimit;
            case ACTIVE_POWER -> Math.abs(value) > scaledLimit;
            default -> throw new UnsupportedOperationException(String.format("Getting %s limits is not supported.", type.name()));
        };
    }

    private static double getScaling(double[] limitScalings, int index) {
        return limitScalings.length == 0 ? 1.0 : limitScalings[index];
    }

    private static double getScaleForLimitType(LimitType type, double nominalV) {
        return switch (type) {
            case ACTIVE_POWER, APPARENT_POWER -> PerUnit.SB;
            case CURRENT -> PerUnit.ib(nominalV);
            default -> throw new UnsupportedOperationException(String.format("Getting scale for limit type %s is not supported.", type));
        };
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
