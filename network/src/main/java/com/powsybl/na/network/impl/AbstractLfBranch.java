/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network.impl;

import com.powsybl.iidm.network.*;
import com.powsybl.na.commons.Evaluable;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.network.*;
import net.jafama.FastMath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public abstract class AbstractLfBranch extends AbstractElement implements LfBranch {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractLfBranch.class);

    protected final LfBus bus1;

    protected final LfBus bus2;

    private SensibleLimit sensibleLimit1 = SensibleLimit.noLimits();

    private SensibleLimit sensibleLimit2 = SensibleLimit.noLimits();

    protected final PiModel piModel;

    protected TransformerPhaseControl phaseControl;

    protected boolean phaseControlEnabled = false;

    protected TransformerVoltageControl voltageControl;

    protected boolean voltageControlEnabled = false;

    protected TransformerReactivePowerControl transformerReactivePowerControl;

    static class ZeroImpedanceContext {

        boolean spanningTreeEdge = false;

        boolean zeroImpedance = false;
    }

    protected final Map<LoadFlowModel, ZeroImpedanceContext> zeroImpedanceContextByModel = new EnumMap<>(LoadFlowModel.class);

    protected Evaluable a1;

    private GeneratorReactivePowerControl generatorReactivePowerControl;

    protected LfAsymLine asymLine;

    private double dummyP = Double.NaN;

    private double dummyQ = Double.NaN;

    private static final double UNDEFINED_LIMIT = 1.0e6;

    private static final double ASSUMED_POWER_FACTOR = 1.0;

    protected AbstractLfBranch(LfNetwork network, LfBus bus1, LfBus bus2, PiModel piModel, LfNetworkParameters parameters) {
        super(network);
        this.bus1 = bus1;
        this.bus2 = bus2;
        this.piModel = Objects.requireNonNull(piModel);
        this.piModel.setBranch(this);
        for (LoadFlowModel loadFlowModel : LoadFlowModel.values()) {
            zeroImpedanceContextByModel.put(loadFlowModel, new ZeroImpedanceContext());
        }
        if (!parameters.isMinImpedance()) {
            for (LoadFlowModel loadFlowModel : LoadFlowModel.values()) {
                zeroImpedanceContextByModel.get(loadFlowModel).zeroImpedance = isZeroImpedanceBranch(piModel, loadFlowModel, parameters.getLowImpedanceThreshold());
            }
        }
    }

    protected AbstractLfBranch(AbstractLfBranch other, LfNetwork network, LfBus bus1, LfBus bus2) {
        super(network);
        this.bus1 = bus1;
        this.bus2 = bus2;
        this.asymLine = other.asymLine;
        this.piModel = other.piModel.copy();
        this.piModel.setBranch(this);
        for (LoadFlowModel loadFlowModel : LoadFlowModel.values()) {
            ZeroImpedanceContext context = new ZeroImpedanceContext();
            context.zeroImpedance = other.zeroImpedanceContextByModel.get(loadFlowModel).zeroImpedance;
            zeroImpedanceContextByModel.put(loadFlowModel, context);
        }
        this.disabled = other.disabled;
        this.phaseControlEnabled = other.phaseControlEnabled;
        this.voltageControlEnabled = other.voltageControlEnabled;
        this.dummyP = other.dummyP;
        this.dummyQ = other.dummyQ;
        this.sensibleLimit1 = other.sensibleLimit1.copy();
        this.sensibleLimit2 = other.sensibleLimit2.copy();
    }

    @Override
    public Optional<ThreeSides> getOriginalSide() {
        return Optional.empty();
    }

    @Override
    public ElementType getType() {
        return ElementType.BRANCH;
    }

    @Override
    public LfBus getBus1() {
        return bus1;
    }

    @Override
    public LfBus getBus2() {
        return bus2;
    }

    protected abstract List<OperationalLimitsGroup> getOperationalLimitsGroups(TwoSides side);

    protected abstract double getNominalV(TwoSides side);

    @Override
    public void initializeSensibleLimits(LimitScalingManager limitScalingManager) {
        sensibleLimit1 = bus1 == null ? SensibleLimit.noLimits() : computeSensibleLimit(TwoSides.ONE, limitScalingManager);
        sensibleLimit2 = bus2 == null ? SensibleLimit.noLimits() : computeSensibleLimit(TwoSides.TWO, limitScalingManager);
    }

    @Override
    public SensibleLimit getSensibleLimit1() {
        return sensibleLimit1;
    }

    @Override
    public SensibleLimit getSensibleLimit2() {
        return sensibleLimit2;
    }

    private SensibleLimit computeSensibleLimit(TwoSides side, LimitScalingManager limitScalingManager) {
        return new SensibleLimit(
                computeMinLimit(LimitType.CURRENT, side, limitScalingManager, false),
                computeMinLimit(LimitType.ACTIVE_POWER, side, limitScalingManager, false),
                computeMinLimit(LimitType.APPARENT_POWER, side, limitScalingManager, false));
    }

    @Override
    public double[] getLimitScalings(TwoSides side, LimitScalingManager limitScalingManager, LoadingLimits limits) {
        return LimitScalingManager.createLimitScalings(limitScalingManager, limits, getNominalV(side));
    }

    @Override
    public double getMinLoadingLimit() {
        return Math.min(getMinLoadingLimitSide(TwoSides.ONE), getMinLoadingLimitSide(TwoSides.TWO));
    }

    private double getMinLoadingLimitSide(TwoSides side) {
        double min = computeMinLimit(LimitType.APPARENT_POWER, side, null, true);
        min = Math.min(min, computeMinLimit(LimitType.ACTIVE_POWER, side, null, true) / ASSUMED_POWER_FACTOR);
        return Math.min(min, computeMinLimit(LimitType.CURRENT, side, null, true));
    }

    private double computeMinLimit(LimitType type, TwoSides side, LimitScalingManager limitScalingManager,
                                   boolean positiveFiniteOnly) {
        List<OperationalLimitsGroup> limitsGroups = getOperationalLimitsGroups(side);
        if (limitsGroups.isEmpty()) {
            return positiveFiniteOnly ? UNDEFINED_LIMIT : Double.POSITIVE_INFINITY;
        }
        double toPerUnit = getScaleForLimitType(type, getNominalV(side));
        double min = Double.POSITIVE_INFINITY;
        for (OperationalLimitsGroup limitsGroup : limitsGroups) {
            LoadingLimits loadingLimits = limitsGroup.getLoadingLimits(type).orElse(null);
            if (loadingLimits == null) {
                continue;
            }
            double[] limitScalings = LimitScalingManager.createLimitScalings(limitScalingManager, loadingLimits, getNominalV(side));
            min = updateMin(min, loadingLimits.getPermanentLimit() * toPerUnit * getScaling(limitScalings, 0), positiveFiniteOnly);
            int i = 0;
            for (LoadingLimits.TemporaryLimit temporaryLimit : loadingLimits.getTemporaryLimits()) {
                if (temporaryLimit.getAcceptableDuration() != 0) {
                    min = updateMin(min, temporaryLimit.getValue() * toPerUnit * getScaling(limitScalings, i + 1), positiveFiniteOnly);
                }
                i++;
            }
        }
        if (positiveFiniteOnly && min == Double.POSITIVE_INFINITY) {
            return UNDEFINED_LIMIT;
        }
        return min;
    }

    private static double updateMin(double min, double value, boolean positiveFiniteOnly) {
        if (Double.isNaN(value) || positiveFiniteOnly && (!Double.isFinite(value) || value <= 0.0)) {
            return min;
        }
        return Math.min(min, value);
    }

    private static double getScaling(double[] limitScalings, int index) {
        return limitScalings.length == 0 ? 1.0 : limitScalings[index];
    }

    private static double getScaleForLimitType(LimitType type, double nominalV) {
        return switch (type) {
            case ACTIVE_POWER, APPARENT_POWER -> 1.0 / PerUnit.SB;
            case CURRENT -> 1.0 / PerUnit.ib(nominalV);
            default -> throw new UnsupportedOperationException(String.format("Getting scale for limit type %s is not supported.", type));
        };
    }

    @Override
    public PiModel getPiModel() {
        return piModel;
    }

    @Override
    public Optional<TransformerPhaseControl> getPhaseControl() {
        return Optional.ofNullable(phaseControl);
    }

    @Override
    public void setPhaseControl(TransformerPhaseControl phaseControl) {
        this.phaseControl = phaseControl;
    }

    @Override
    public boolean isPhaseController() {
        return phaseControl != null && phaseControl.getControllerBranch() == this;
    }

    @Override
    public boolean isPhaseControlled() {
        return phaseControl != null && phaseControl.getControlledBranch() == this;
    }

    @Override
    public boolean isPhaseControlEnabled() {
        return phaseControlEnabled;
    }

    @Override
    public void setPhaseControlEnabled(boolean phaseControlEnabled) {
        if (this.phaseControlEnabled != phaseControlEnabled) {
            this.phaseControlEnabled = phaseControlEnabled;
            for (LfNetworkListener listener : network.getListeners()) {
                listener.onTransformerPhaseControlChange(this, phaseControlEnabled);
            }
        }
    }

    protected void updateSolvedTapPosition(PhaseTapChanger ptc) {
        int tapPosition = Transformers.findTapPosition(ptc, Math.toDegrees(getPiModel().getA1()));
        ptc.setSolvedTapPosition(tapPosition);
    }

    protected void updateSolvedTapPosition(RatioTapChanger rtc, double ptcRho, double rho) {
        Transformers.findTapPosition(rtc, ptcRho, rho).ifPresent(rtc::setSolvedTapPosition);
    }

    @Override
    public Optional<TransformerVoltageControl> getVoltageControl() {
        return Optional.ofNullable(voltageControl);
    }

    @Override
    public boolean isVoltageController() {
        return voltageControl != null;
    }

    @Override
    public void setVoltageControl(TransformerVoltageControl transformerVoltageControl) {
        this.voltageControl = transformerVoltageControl;
    }

    @Override
    public boolean isVoltageControlEnabled() {
        return voltageControlEnabled;
    }

    public void setVoltageControlEnabled(boolean voltageControlEnabled) {
        if (this.voltageControlEnabled != voltageControlEnabled) {
            this.voltageControlEnabled = voltageControlEnabled;
            for (LfNetworkListener listener : network.getListeners()) {
                listener.onTransformerVoltageControlChange(this, voltageControlEnabled);
            }
        }
    }

    @Override
    public Optional<TransformerReactivePowerControl> getTransformerReactivePowerControl() {
        return Optional.ofNullable(transformerReactivePowerControl);
    }

    @Override
    public void setTransformerReactivePowerControl(TransformerReactivePowerControl transformerReactivePowerControl) {
        this.transformerReactivePowerControl = transformerReactivePowerControl;
    }

    @Override
    public boolean isTransformerReactivePowerController() {
        return transformerReactivePowerControl != null && transformerReactivePowerControl.getControllerBranch() == this;
    }

    @Override
    public boolean isTransformerReactivePowerControlled() {
        return transformerReactivePowerControl != null && transformerReactivePowerControl.getControlledBranch() == this;
    }

    public double computeApparentPower1() {
        double p = getP1().eval();
        double q = getQ1().eval();
        return FastMath.sqrt(p * p + q * q);
    }

    @Override
    public double computeApparentPower2() {
        double p = getP2().eval();
        double q = getQ2().eval();
        return FastMath.sqrt(p * p + q * q);
    }

    @Override
    public boolean isZeroImpedance(LoadFlowModel loadFlowModel) {
        return zeroImpedanceContextByModel.get(loadFlowModel).zeroImpedance;
    }

    @Override
    public void setSpanningTreeEdge(LoadFlowModel loadFlowModel, boolean spanningTreeEdge) {
        ZeroImpedanceContext context = zeroImpedanceContextByModel.get(loadFlowModel);
        if (spanningTreeEdge != context.spanningTreeEdge) {
            context.spanningTreeEdge = spanningTreeEdge;
            for (LfNetworkListener listener : network.getListeners()) {
                listener.onZeroImpedanceNetworkSpanningTreeChange(this, loadFlowModel, spanningTreeEdge);
            }
        }
    }

    @Override
    public boolean isSpanningTreeEdge(LoadFlowModel loadFlowModel) {
        network.updateZeroImpedanceCache(loadFlowModel);
        return zeroImpedanceContextByModel.get(loadFlowModel).spanningTreeEdge;
    }

    @Override
    public Evaluable getA1() {
        return a1;
    }

    @Override
    public void setA1(Evaluable a1) {
        this.a1 = a1;
    }

    @Override
    public double getDummyP() {
        return dummyP;
    }

    @Override
    public void setDummyP(double dummyP) {
        this.dummyP = dummyP;
    }

    @Override
    public double getDummyQ() {
        return dummyQ;
    }

    @Override
    public void setDummyQ(double dummyQ) {
        this.dummyQ = dummyQ;
    }

    public Optional<GeneratorReactivePowerControl> getGeneratorReactivePowerControl() {
        return Optional.ofNullable(generatorReactivePowerControl);
    }

    @Override
    public void setGeneratorReactivePowerControl(GeneratorReactivePowerControl pGeneratorReactivePowerControl) {
        this.generatorReactivePowerControl = Objects.requireNonNull(pGeneratorReactivePowerControl);
    }

    @Override
    public boolean isConnectedAtBothSides() {
        return isConnectedSide1() && isConnectedSide2();
    }

    @Override
    public void setMinZ(double lowImpedanceThreshold) {
        for (LoadFlowModel loadFlowModel : List.of(LoadFlowModel.AC, LoadFlowModel.DC)) {
            if (piModel.setMinZ(lowImpedanceThreshold, loadFlowModel) ||
                    LoadFlowModel.DC.equals(loadFlowModel) && isZeroImpedance(loadFlowModel)) {
                // Note: For DC load flow model, the min impedance has already been set by AC load flow model but
                //       the zero impedance field must still be updated.
                LOGGER.trace("Branch {} has a low impedance in {}, set to min {}", getId(), loadFlowModel, lowImpedanceThreshold);
                zeroImpedanceContextByModel.get(loadFlowModel).zeroImpedance = false;
            }
        }
    }

    private static boolean isZeroImpedanceBranch(PiModel piModel, LoadFlowModel loadFlowModel, double lowImpedanceThreshold) {
        if (loadFlowModel == LoadFlowModel.DC) {
            return FastMath.abs(piModel.getX()) < lowImpedanceThreshold;
        } else {
            return piModel.getZ() < lowImpedanceThreshold;
        }
    }

    private void updateZeroImpedanceNetworks(boolean disabled, LoadFlowModel loadFlowModel) {
        if (isZeroImpedance(loadFlowModel)) {
            LfZeroImpedanceNetwork zn1 = bus1.getZeroImpedanceNetwork(loadFlowModel);
            LfZeroImpedanceNetwork zn2 = bus2.getZeroImpedanceNetwork(loadFlowModel);
            if (zn1 != null && zn2 != null) {
                if (disabled) {
                    if (zn1 == zn2) {
                        // zero impedance network split (maybe)
                        zn1.removeBranchAndTryToSplit(this);
                    } else {
                        throw new IllegalStateException("Should not happen");
                    }
                } else {
                    if (zn1 != zn2) {
                        // zero impedance network merge
                        LfZeroImpedanceNetwork.addBranchAndMerge(zn1, zn2, this);
                    } else {
                        // we need to add the branch again to zero impedance graph and update spanning tree as
                        // this branch might become part of spanning tree (and was not before because disabled)
                        zn1.addBranch(this);
                    }
                }
            }
        }
    }

    @Override
    public void setDisabled(boolean disabled) {
        if (disabled != this.disabled) {
            this.disabled = disabled;
            notifyDisable();
            if (bus1 != null && bus2 != null) {
                updateZeroImpedanceNetworks(disabled, LoadFlowModel.AC);
                updateZeroImpedanceNetworks(disabled, LoadFlowModel.DC);
            }
        }
    }

    @Override
    public LfAsymLine getAsymLine() {
        return asymLine;
    }

    @Override
    public void setAsymLine(LfAsymLine asymLine) {
        this.asymLine = asymLine;
    }

    @Override
    public boolean isAsymmetric() {
        if (asymLine != null) {
            return asymLine.getAdmittanceMatrix().isCoupled();
        }
        return false;
    }
}
