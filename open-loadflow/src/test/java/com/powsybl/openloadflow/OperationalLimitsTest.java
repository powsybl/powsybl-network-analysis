/**
 * Copyright (c) 2020, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow;

import com.powsybl.iidm.network.*;
import com.powsybl.iidm.network.test.BoundaryLineNetworkFactory;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.iidm.network.test.ThreeWindingsTransformerNetworkFactory;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.graph.dtree.DTreeGraphConnectivityFactory;
import com.powsybl.na.network.*;
import com.powsybl.na.network.impl.Networks;
import com.powsybl.na.test.CommonTestConfig;
import com.powsybl.na.test.ServiceParameterResolver;
import com.powsybl.na.test.networks.AbstractLoadFlowNetworkFactory;
import com.powsybl.na.test.networks.EurostagFactory;
import com.powsybl.openloadflow.ac.AcLoadFlowContext;
import com.powsybl.openloadflow.ac.AcLoadFlowEngine;
import com.powsybl.openloadflow.ac.AcLoadFlowParameters;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Anne Tilloy {@literal <anne.tilloy at rte-france.com>}
 */
@ExtendWith(ServiceParameterResolver.class)
class OperationalLimitsTest extends AbstractLoadFlowNetworkFactory {

    private final CommonTestConfig commonTestConfig;

    OperationalLimitsTest(CommonTestConfig commonTestConfig) {
        this.commonTestConfig = commonTestConfig;
    }

    private Network network;

    private LoadFlowParameters parameters;

    private OpenLoadFlowParameters parametersExt;

    public static final double DELTA = 10E-3;

    @BeforeEach
    void setUp() {
        parameters = new LoadFlowParameters();
        parametersExt = OpenLoadFlowParameters.create(parameters);
    }

    @Test
    void testLineCurrentLimits() {
        network = EurostagFactory.fix(EurostagTutorialExample1Factory.createWithFixedCurrentLimits());
        List<LfNetwork> lfNetworks = Networks.load(network, new MostMeshedSlackBusSelector());
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch1 = lfNetwork.getBranchById("NHV1_NHV2_1");
        assertTrue(branch1.getI1().eval() < getLimitValueFromAcceptableDuration(branch1, Integer.MAX_VALUE, TwoSides.ONE, LimitType.CURRENT));
        LfBranch branch2 = lfNetwork.getBranchById("NHV1_NHV2_2");
        assertTrue(branch2.getI2().eval() < getLimitValueFromAcceptableDuration(branch2, Integer.MAX_VALUE, TwoSides.TWO, LimitType.CURRENT));
        LfBranch branch3 = lfNetwork.getBranchById("NGEN_NHV1");
        assertEquals(Double.NaN, getLimitValueFromAcceptableDuration(branch3, Integer.MAX_VALUE, TwoSides.ONE, LimitType.CURRENT));
        assertEquals(6.329, branch3.getI1().eval(), DELTA);
        LfBranch branch4 = lfNetwork.getBranchById("NHV2_NLOAD");
        assertEquals(Double.NaN, getLimitValueFromAcceptableDuration(branch4, Integer.MAX_VALUE, TwoSides.TWO, LimitType.CURRENT));
        assertEquals(6.428324, branch4.getI2().eval(), DELTA);
        assertEquals(7.239972, getLimitValueFromAcceptableDuration(branch2, 1200, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertEquals(7.898151, getLimitValueFromAcceptableDuration(branch2, 60, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertEquals(9.872689, getLimitValueFromAcceptableDuration(branch1, 0, TwoSides.TWO, LimitType.CURRENT), DELTA);
        assertEquals(7.239972, getLimitValueFromAcceptableDuration(branch1, 600, TwoSides.TWO, LimitType.CURRENT), DELTA);
        assertEquals(7.898151, getLimitValueFromAcceptableDuration(branch1, 60, TwoSides.TWO, LimitType.CURRENT), DELTA);
        assertEquals(9.872689, getLimitValueFromAcceptableDuration(branch1, 0, TwoSides.TWO, LimitType.CURRENT), DELTA);
    }

    private double getLimitValueFromAcceptableDuration(LfBranch branch, int acceptableDuration, TwoSides side, LimitType type) {
        branch.initializeSensibleLimits(null);
        LoadingLimits loadingLimits = getLoadingLimits(branch, side, type);
        LfBus bus = side == TwoSides.ONE ? branch.getBus1() : branch.getBus2();
        if (loadingLimits == null || bus == null) {
            return Double.NaN;
        }
        double toPerUnit = type == LimitType.CURRENT ? 1.0 / PerUnit.ib(bus.getNominalV()) : 1.0 / PerUnit.SB;
        List<LoadingLimits.TemporaryLimit> temporaryLimits = new ArrayList<>(loadingLimits.getTemporaryLimits());
        int previousDuration = 0;
        boolean hasTemporaryLimit = false;
        for (int i = temporaryLimits.size() - 1; i >= 0; i--) {
            LoadingLimits.TemporaryLimit temporaryLimit = temporaryLimits.get(i);
            if (temporaryLimit.getAcceptableDuration() != 0) {
                if (previousDuration == acceptableDuration) {
                    return temporaryLimit.getValue() * toPerUnit;
                }
                previousDuration = temporaryLimit.getAcceptableDuration();
                hasTemporaryLimit = true;
            }
        }
        int permanentDuration = hasTemporaryLimit ? previousDuration : Integer.MAX_VALUE;
        return permanentDuration == acceptableDuration ? loadingLimits.getPermanentLimit() * toPerUnit : Double.NaN;
    }

    private LoadingLimits getLoadingLimits(LfBranch branch, TwoSides side, LimitType type) {
        for (OperationalLimitsGroup group : getOperationalLimitsGroups(branch, side)) {
            var limits = group.getLoadingLimits(type);
            if (limits.isPresent()) {
                return limits.get();
            }
        }
        return null;
    }

    private List<OperationalLimitsGroup> getOperationalLimitsGroups(LfBranch branch, TwoSides side) {
        String id = branch.getMainOriginalId();
        return switch (branch.getBranchType()) {
            case LINE -> network.getLine(id).getAllSelectedOperationalLimitsGroups(side);
            case TRANSFO_2 -> network.getTwoWindingsTransformer(id).getAllSelectedOperationalLimitsGroups(side);
            case TRANSFO_3_LEG_1, TRANSFO_3_LEG_2, TRANSFO_3_LEG_3 -> side == TwoSides.ONE ? network.getThreeWindingsTransformer(id)
                    .getLeg(branch.getOriginalSide().orElseThrow()).getAllSelectedOperationalLimitsGroups() : List.of();
            case BOUNDARY_LINE -> side == TwoSides.ONE ? network.getBoundaryLine(id).getAllSelectedOperationalLimitsGroups() : List.of();
            case TIE_LINE -> {
                TieLine tieLine = network.getTieLine(id);
                yield (side == TwoSides.ONE ? tieLine.getBoundaryLine1() : tieLine.getBoundaryLine2()).getAllSelectedOperationalLimitsGroups();
            }
            case SWITCH -> List.of();
        };
    }

    @Test
    void testBoundaryLineCurrentLimits() {
        network = BoundaryLineNetworkFactory.create();
        List<LfNetwork> lfNetworks = Networks.load(network, new MostMeshedSlackBusSelector());
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch = lfNetwork.getBranchById("BL");
        assertEquals(0.626, branch.getI1().eval(), DELTA);
        assertEquals(0.618, branch.getI2().eval(), DELTA);
        assertEquals(Double.NaN, getLimitValueFromAcceptableDuration(branch, Integer.MAX_VALUE, TwoSides.TWO, LimitType.CURRENT), DELTA);
        assertEquals(0.173205, getLimitValueFromAcceptableDuration(branch, 1200, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertEquals(0.207846, getLimitValueFromAcceptableDuration(branch, 600, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertEquals(0.242487, getLimitValueFromAcceptableDuration(branch, 0, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertTrue(branch.getSensibleLimit2().isEmpty());
    }

    @Test
    void testLegCurrentLimits() {
        network = ThreeWindingsTransformerNetworkFactory.create();
        List<LfNetwork> lfNetworks = Networks.load(network, new NameSlackBusSelector("VL_33_0"));
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch1 = lfNetwork.getBranchById("3WT_leg_1");
        assertEquals(1.144, branch1.getI1().eval(), DELTA);
        assertEquals(0.117, branch1.getI2().eval(), DELTA);
        assertEquals(Double.NaN, getLimitValueFromAcceptableDuration(branch1, Integer.MAX_VALUE, TwoSides.ONE, LimitType.CURRENT), DELTA);
        assertEquals(Double.NaN, getLimitValueFromAcceptableDuration(branch1, Integer.MAX_VALUE, TwoSides.TWO, LimitType.CURRENT), DELTA);
        assertTrue(branch1.getSensibleLimit1().isEmpty());
        assertTrue(branch1.getSensibleLimit2().isEmpty());
    }

    @Test
    void testLineActivePowerLimits() {
        network = EurostagFactory.fix(EurostagTutorialExample1Factory.createWithFixedLimits());
        List<LfNetwork> lfNetworks = Networks.load(network, new MostMeshedSlackBusSelector());
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch1 = lfNetwork.getBranchById("NHV1_NHV2_1");
        assertEquals(302.444, branch1.getP1().eval() * PerUnit.SB, 10E-3);
        LfBranch branch2 = lfNetwork.getBranchById("NHV1_NHV2_2");
        assertEquals(-300.434, branch2.getP2().eval() * PerUnit.SB, 10E-3);
        assertEquals(11, getLimitValueFromAcceptableDuration(branch1, 600, TwoSides.TWO, LimitType.ACTIVE_POWER), DELTA);
        assertEquals(12, getLimitValueFromAcceptableDuration(branch1, 60, TwoSides.TWO, LimitType.ACTIVE_POWER), DELTA);
        assertEquals(15, getLimitValueFromAcceptableDuration(branch1, 0, TwoSides.TWO, LimitType.ACTIVE_POWER), DELTA);
    }

    @Test
    void testLineApparentPowerLimits() {
        network = EurostagFactory.fix(EurostagTutorialExample1Factory.createWithFixedLimits());
        List<LfNetwork> lfNetworks = Networks.load(network, new MostMeshedSlackBusSelector());
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch1 = lfNetwork.getBranchById("NHV1_NHV2_1");
        assertEquals(302.444, branch1.getP1().eval() * PerUnit.SB, 10E-3);
        LfBranch branch2 = lfNetwork.getBranchById("NHV1_NHV2_2");
        assertEquals(-300.434, branch2.getP2().eval() * PerUnit.SB, 10E-3);
        assertEquals(11, getLimitValueFromAcceptableDuration(branch1, 600, TwoSides.TWO, LimitType.APPARENT_POWER), DELTA);
        assertEquals(12, getLimitValueFromAcceptableDuration(branch1, 60, TwoSides.TWO, LimitType.APPARENT_POWER), DELTA);
        assertEquals(15, getLimitValueFromAcceptableDuration(branch1, 0, TwoSides.TWO, LimitType.APPARENT_POWER), DELTA);
    }

    @Test
    void testBoundaryLineActivePowerLimits() {
        //FIXME: to be completed with new operational limits design.
        network = BoundaryLineNetworkFactory.create();
        List<LfNetwork> lfNetworks = Networks.load(network, new MostMeshedSlackBusSelector());
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch = lfNetwork.getBranchById("BL");
        assertEquals(54.815, branch.getP1().eval() * PerUnit.SB, 10E-3);
        assertEquals(-50.0, branch.getP2().eval() * PerUnit.SB, 10E-3);
    }

    @Test
    void testLegActivePowerLimits() {
        //FIXME: to be completed with new operational limits design.
        network = ThreeWindingsTransformerNetworkFactory.create();
        List<LfNetwork> lfNetworks = Networks.load(network, new NameSlackBusSelector("VL_33_0"));
        assertEquals(1, lfNetworks.size());
        LfNetwork lfNetwork = lfNetworks.get(0);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt, commonTestConfig.matrixFactory(),
            new DTreeGraphConnectivityFactory<>());
        try (var context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            new AcLoadFlowEngine(context)
                    .run();
        }
        LfBranch branch1 = lfNetwork.getBranchById("3WT_leg_1");
        assertEquals(116.251, branch1.getP1().eval() * PerUnit.SB, DELTA);
        assertEquals(-11.5153, branch1.getP2().eval() * PerUnit.SB, DELTA);
    }
}
