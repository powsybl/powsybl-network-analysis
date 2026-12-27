/*
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.ac;

import com.powsybl.iidm.network.*;
import com.powsybl.iidm.network.regulation.RegulationMode;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.math.matrix.DenseMatrixFactory;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.OpenLoadFlowProvider;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.powsybl.na.test.LoadFlowAssert.assertReactivePowerEquals;
import static com.powsybl.na.test.LoadFlowAssert.assertVoltageEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Transformer T regulates the voltage of bus B3, on which is connected generator G2 that regulates another bus (B2)
 * remotely. The 2 voltage controls do not have the same controlled bus, so none of them should hide the other one.
 *
 * <pre>
 * G1 -- B1 ----L12---- B2 ----T---- B3 -- G2
 *      225 kV        225 kV        20 kV
 *                      |             |
 *                      L2            L3
 * </pre>
 *
 * @author Benjamin Donnot {@literal <benjamin.donnot at rte-france.com>}
 */
class HiddenTransformerVoltageControlTest {

    private static Bus createBus(Substation s, String num, double nominalV) {
        return s.newVoltageLevel()
                .setId("VL" + num)
                .setNominalV(nominalV)
                .setTopologyKind(TopologyKind.BUS_BREAKER)
                .add()
                .getBusBreakerView().newBus().setId("B" + num).add();
    }

    private static Load createLoad(Bus b, String id, double p0, double q0) {
        return b.getVoltageLevel().newLoad().setId(id).setBus(b.getId()).setP0(p0).setQ0(q0).add();
    }

    private static Generator createRemoteGenerator(Bus b, String id, double targetP, double targetV, Terminal regulatingTerminal, double maxQ) {
        Generator g = b.getVoltageLevel().newGenerator()
                .setId(id)
                .setBus(b.getId())
                .setMinP(0)
                .setMaxP(100)
                .setTargetP(targetP)
                .setLocalTargetV(b.getVoltageLevel().getNominalV())
                .setLocalTargetQ(maxQ)
                .newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withTargetValue(targetV)
                    .withTerminal(regulatingTerminal)
                    .withRegulating(true)
                    .add()
                .add();
        g.newMinMaxReactiveLimits().setMinQ(-maxQ).setMaxQ(maxQ).add();
        return g;
    }

    private static TwoWindingsTransformer createTransformer(Substation s, String id, Bus b1, Bus b2) {
        return s.newTwoWindingsTransformer()
                .setId(id)
                .setBus1(b1.getId())
                .setBus2(b2.getId())
                .setRatedU1(225)
                .setRatedU2(20)
                .setR(0.01)
                .setX(0.4)
                .add();
    }

    private static Network createNetwork(double transformerTargetV, double g2TargetV, double g2MaxQ) {
        Network network = Network.create("hidden-transformer-voltage-control", "test");
        Substation s1 = network.newSubstation().setId("S1").add();
        Substation s2 = network.newSubstation().setId("S2").add();
        Bus b1 = createBus(s1, "1", 225);
        Bus b2 = createBus(s2, "2", 225);
        Bus b3 = createBus(s2, "3", 20);
        Load l2 = createLoad(b2, "L2", 150, 60);
        createLoad(b3, "L3", 10, 5);
        b1.getVoltageLevel().newGenerator()
                .setId("G1")
                .setBus("B1")
                .setMinP(0)
                .setMaxP(500)
                .setTargetP(100)
                .setLocalTargetV(228)
                .newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withRegulating(true)
                    .add()
                .add();
        createRemoteGenerator(b3, "G2", 60, g2TargetV, l2.getTerminal(), g2MaxQ);
        network.newLine().setId("L12").setBus1("B1").setBus2("B2").setR(2).setX(20).add();
        TwoWindingsTransformer t = createTransformer(s2, "T", b2, b3);
        RatioTapChangerAdder rtcAdder = t.newRatioTapChanger()
                .setLowTapPosition(0)
                .setTapPosition(8)
                .setLoadTapChangingCapabilities(true);
        for (int i = 0; i < 17; i++) {
            rtcAdder.beginStep().setRho(0.9 + 0.0125 * i).endStep();
        }
        rtcAdder.newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withTargetValue(transformerTargetV)
                    .withTargetDeadband(0.1)
                    .withTerminal(t.getTerminal2())
                    .withRegulating(true)
                    .add()
                .add();
        return network;
    }

    private static void runLoadFlow(Network network, OpenLoadFlowParameters.TransformerVoltageControlMode mode) {
        LoadFlowParameters parameters = new LoadFlowParameters()
                .setDistributedSlack(false)
                .setUseReactiveLimits(true)
                .setTransformerVoltageControlOn(true);
        OpenLoadFlowParameters.create(parameters)
                .setTransformerVoltageControlMode(mode);
        LoadFlowResult result = new LoadFlow.Runner(new OpenLoadFlowProvider(new DenseMatrixFactory())).run(network, parameters);
        assertTrue(result.isFullyConverged());
    }

    private static void assertTap(int expectedTap, Network network) {
        assertEquals(expectedTap, network.getTwoWindingsTransformer("T").getRatioTapChanger().getSolvedTapPosition());
    }

    @ParameterizedTest
    @EnumSource(OpenLoadFlowParameters.TransformerVoltageControlMode.class)
    void testTransformerRegulatesToItsOwnTarget(OpenLoadFlowParameters.TransformerVoltageControlMode mode) {
        Network network = createNetwork(20, 226, 200);
        runLoadFlow(network, mode);
        assertVoltageEquals(226, network.getBusBreakerView().getBus("B2"));
        assertVoltageEquals(19.933, network.getBusBreakerView().getBus("B3"));
        assertTap(3, network);

        // the result does not depend on the per unit target of the generator, which is for B2
        network = createNetwork(21, 230, 200);
        runLoadFlow(network, mode);
        assertVoltageEquals(230, network.getBusBreakerView().getBus("B2"));
        assertVoltageEquals(20.970, network.getBusBreakerView().getBus("B3"));
        assertTap(2, network);
    }

    @ParameterizedTest
    @EnumSource(OpenLoadFlowParameters.TransformerVoltageControlMode.class)
    void testGeneratorSwitchedToPq(OpenLoadFlowParameters.TransformerVoltageControlMode mode) {
        // G2 is switched PV -> PQ because of its reactive limits
        Network network = createNetwork(20.5, 226, 20);
        runLoadFlow(network, mode);
        assertReactivePowerEquals(-20, network.getGenerator("G2").getTerminal());
        assertVoltageEquals(20.581, network.getBusBreakerView().getBus("B3"));
        assertTap(10, network);

        // same result as if G2 was PQ from the start
        network = createNetwork(20.5, 226, 20);
        network.getGenerator("G2").getVoltageRegulation().setRegulating(false);
        runLoadFlow(network, mode);
        assertReactivePowerEquals(-20, network.getGenerator("G2").getTerminal());
        assertVoltageEquals(20.581, network.getBusBreakerView().getBus("B3"));
        assertTap(10, network);
    }

    /**
     * The remote voltage control of G2 is shared with G4, through a zero impedance line at controlled side (B2 - B2P).
     * The zero impedance line at controller side (B3 - B3P) should not have any impact on this sharing.
     */
    @ParameterizedTest
    @EnumSource(OpenLoadFlowParameters.TransformerVoltageControlMode.class)
    void testMergedRemoteControlWithZeroImpedanceLineAtControllerBus(OpenLoadFlowParameters.TransformerVoltageControlMode mode) {
        Network network = createNetwork(20.5, 226, 400);
        Substation s2 = network.getSubstation("S2");
        Bus b2p = createBus(s2, "2P", 225);
        createBus(s2, "3P", 20);
        Bus b4 = createBus(s2, "4", 20);
        Load l2p = createLoad(b2p, "L2P", 10, 5);
        network.newLine().setId("L22P").setBus1("B2").setBus2("B2P").setR(0).setX(0).add();
        network.newLine().setId("L33P").setBus1("B3").setBus2("B3P").setR(0).setX(0).add();
        createRemoteGenerator(b4, "G4", 20, 226, l2p.getTerminal(), 400);
        createTransformer(s2, "T4", b2p, b4);

        runLoadFlow(network, mode);
        assertVoltageEquals(226, network.getBusBreakerView().getBus("B2"));
        // both generators have the same reactive range so they contribute equally, loads apart
        double q2 = -network.getGenerator("G2").getTerminal().getQ();
        double q4 = -network.getGenerator("G4").getTerminal().getQ();
        assertTrue(q2 > 20, "G2 should contribute to voltage control, Q = " + q2);
        assertTrue(q4 > 20, "G4 should contribute to voltage control, Q = " + q4);
        assertEquals(q2, q4, 6);
    }
}
