/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network.impl;

import com.powsybl.iidm.network.HvdcLine;
import com.powsybl.iidm.network.ReactiveLimits;
import com.powsybl.iidm.network.VscConverterStation;
import com.powsybl.iidm.network.regulation.RegulationMode;
import com.powsybl.iidm.network.util.HvdcUtils;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.network.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Optional;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class LfVscConverterStationImpl extends AbstractLfGenerator implements LfVscConverterStation {

    protected static final Logger LOGGER = LoggerFactory.getLogger(LfVscConverterStationImpl.class);

    private final Ref<VscConverterStation> stationRef;

    private final double lossFactor;

    private LfHvdc hvdc;

    private final boolean hvdcDanglingInIidm;

    public LfVscConverterStationImpl(VscConverterStation station, LfNetwork network, LfNetworkParameters parameters, LfNetworkLoadingReport report) {
        super(network, HvdcUtils.getConverterStationTargetP(station) / PerUnit.SB, parameters);
        this.hvdcDanglingInIidm = HvdcConverterStations.isHvdcDanglingInIidm(station);
        this.stationRef = Ref.create(station, parameters.isCacheEnabled());
        this.lossFactor = station.getLossFactor();

        // local control only
        if (station.isRegulatingWithMode(RegulationMode.VOLTAGE)) {
            setVoltageControl(station.getRegulatingTargetV(), station.getTerminal(), station.getRegulatingTerminal(), parameters, report);
        }

        if (station.isRegulatingWithMode(RegulationMode.REACTIVE_POWER_PER_ACTIVE_POWER)) {
            LOGGER.warn("REACTIVE_POWER_PER_ACTIVE_POWER regulation mode is not supported for VscConverterStation {}, keeping with localTargetQ = {} MW", station.getId(), station.getLocalTargetQ());
        }
    }

    private LfVscConverterStationImpl(LfVscConverterStationImpl other, LfNetwork network) {
        super(other, network);
        this.stationRef = other.stationRef;
        this.lossFactor = other.lossFactor;
        this.hvdcDanglingInIidm = other.hvdcDanglingInIidm;
    }

    @Override
    public LfGenerator copy(LfBus copyBus) {
        return new LfVscConverterStationImpl(this, copyBus.getNetwork());
    }

    public static LfVscConverterStationImpl create(VscConverterStation station, LfNetwork network, LfNetworkParameters parameters, LfNetworkLoadingReport report) {
        Objects.requireNonNull(station);
        Objects.requireNonNull(network);
        Objects.requireNonNull(parameters);
        return new LfVscConverterStationImpl(station, network, parameters, report);
    }

    VscConverterStation getStation() {
        return stationRef.get();
    }

    public void setHvdc(LfHvdc hvdc) {
        this.hvdc = hvdc;
    }

    @Override
    public double getTargetP() {
        if (hvdc == null) {
            // Because in case one node is not in the LfNetwork, the connectivity of that node is given by IIDM
            return hvdcDanglingInIidm ? 0 : super.getTargetP();
        } else {
            if (hvdc.isAcEmulation()) {
                if (hvdc.isDisabled()) {
                    return 0;
                }
                return switch (hvdc.getAcEmulationControl().getAcEmulationStatus()) {
                    // Because in case of AC emulation in saturated mode or frozen, active power target is specified in the target vector
                    case FROZEN, SATURATION_MODE_FROM_CS1_TO_CS2, SATURATION_MODE_FROM_CS2_TO_CS1 -> super.getTargetP();
                    // Because in case of AC emulation in linear mode active power is injected by HvdcAcEmulationSideXActiveFlowEquationTerm equations
                    case LINEAR_MODE -> 0;
                };
            }
            // Because in case of fixed set point, active power target is specified in the target vector
            return super.getTargetP();
        }
    }

    @Override
    public void setInitialTargetP(double initialTargetP) {
        // no-op
    }

    @Override
    public void setInitialTargetPToTargetP() {
        // no-op
    }

    @Override
    public double getLossFactor() {
        return lossFactor;
    }

    @Override
    public String getId() {
        return getStation().getId();
    }

    @Override
    public double getTargetQ() {
        // Check of reactive limits for targetQ of VSC is not supported (because minQ and maxQ can depend on AC emulation state which should be computed) so tanPhi mode is also not supported
        return  Networks.zeroIfNan(getStation().isRegulating() ? getStation().getRegulatingTargetQ() : getStation().getLocalTargetQ()) / PerUnit.SB;
    }

    @Override
    public double getMinP() {
        HvdcLine hvdcLine = getStation().getHvdcLine();
        return hvdcLine != null ? -hvdcLine.getMaxP() / PerUnit.SB : -Double.MAX_VALUE;
    }

    @Override
    public double getMaxP() {
        HvdcLine hvdcLine = getStation().getHvdcLine();
        return hvdcLine != null ? hvdcLine.getMaxP() / PerUnit.SB : Double.MAX_VALUE;
    }

    private double getComputedActivePower() {
        if (hvdc != null && hvdc.isAcEmulation() && !hvdc.isDisabled()) {
            LfHvdc.AcEmulationControl emulationControl = hvdc.getAcEmulationControl();
            emulationControl.computeAcEmulationActivePowerFlow();
            double targetP = hvdc.getConverterStation1() == this ? -emulationControl.getComputedAcEmulationP1() : -emulationControl.getComputedAcEmulationP2();
            if (!Double.isNaN(targetP)) { // if called before any computation (for example at network loading), targetP is NaN
                return targetP;
            }
        }
        return super.getTargetP();
    }

    @Override
    public double getMinQ() {
        return getMinQ(getComputedActivePower());
    }

    @Override
    public double getMaxQ() {
        return getMaxQ(getComputedActivePower());
    }

    @Override
    protected Optional<ReactiveLimits> getReactiveLimits() {
        return Optional.of(getStation().getReactiveLimits());
    }

    @Override
    public void updateState(LfNetworkStateUpdateParameters parameters) {
        var station = getStation();
        station.getTerminal()
                .setQ(Double.isNaN(calculatedQ) ? -getTargetQ() * PerUnit.SB : -calculatedQ * PerUnit.SB);
        if (hvdc == null || !hvdc.isAcEmulation()) { // because when AC emulation is activated, update of p is done in LFHvdcImpl
            station.getTerminal().setP(-getTargetP() * PerUnit.SB);
        }
    }

    @Override
    public int getReferencePriority() {
        // never selected
        return -1;
    }
}
