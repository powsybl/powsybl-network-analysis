/**
 * Copyright (c) 2024, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.test.networks;

import com.powsybl.iidm.network.*;
import com.powsybl.iidm.network.regulation.RegulationMode;

/**
 * @author Anne Tilloy {@literal <anne.tilloy at rte-france.com>}
 */
public class ZeroImpedanceNetworkFactory extends AbstractLoadFlowNetworkFactory {

    /**
     *
     * g0 (regulate b1)                     g4
     * |                                    | t34 (regulate b3)
     * b0 ----- b1 ===== b2 ===== b3 --OO-- b4
     *          |                 |
     *           ------- b5 ------
     *                   |
     *                   ld5
     */
    public static Network createWithVoltageControl() {
        Network network = Network.create("test", "code");
        Bus b0 = createBus(network, "s", "b0");
        Bus b1 = createBus(network, "s", "b1");
        Bus b2 = createBus(network, "s", "b2");
        Bus b3 = createBus(network, "s", "b3");
        Bus b4 = createBus(network, "s", "b4");
        Bus b5 = createBus(network, "s", "b5");
        Generator g0 = createGenerator(b0, "g0", 2, 1); // 1 kV
        createGenerator(b4, "g4", 2, 1.15); // 1.15 kV
        createLoad(b5, "ld5", 4);
        Line l01 = createLine(network, b0, b1, "l01", 0.1);
        createLine(network, b1, b2, "l12", 0.0);
        createLine(network, b2, b3, "l23", 0.0);
        createLine(network, b1, b5, "l15", 0.1);
        createLine(network, b5, b3, "l53", 0.1);
        g0.getVoltageRegulation().setTerminal(l01.getTerminal2(), g0.getRegulatingTargetV()); // remote
        TwoWindingsTransformer t34 = createTransformer(network, "s", b3, b4, "tr34", 0.15, 1);
        t34.newRatioTapChanger()
                .beginStep()
                .setRho(0.9)
                .endStep()
                .beginStep()
                .setRho(1)
                .endStep()
                .beginStep()
                .setRho(1.1)
                .endStep()
                .beginStep()
                .setRho(1.2)
                .endStep()
                .setTapPosition(1)
                .setLoadTapChangingCapabilities(true)
                .newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withTerminal(t34.getTerminal1())
                    .withTargetValue(1.1)
                    .withTargetDeadband(0.01)
                    .add()
                .add();
        return network;
    }

    /**
     * l1 --- b1 ---- b2 ==== b3 ---- b4 --- l4
     *                ||      ||
     *                  ||  ||
     *                    b5
     *                    |
     *                    |
     *                   b6
     *                   |
     *                  g6
     */
    public static Network createWith3BusesNonImpedantSubNetwork() {
        Network network = Network.create("test", "code");
        Bus b1 = createBus(network, "s", "b1");
        Bus b2 = createBus(network, "s", "b2");
        Bus b3 = createBus(network, "s", "b3");
        Bus b4 = createBus(network, "s", "b4");
        Bus b5 = createBus(network, "s", "b5");
        Bus b6 = createBus(network, "s", "b6");
        createGenerator(b6, "g6", 3, 1);
        createLoad(b1, "ld1", 2);
        createLoad(b4, "ld4", 1);
        createLine(network, b1, b2, "l12", 0.1);
        createLine(network, b2, b3, "l23", 0.0);
        createLine(network, b3, b4, "l34", 0.1);
        createLine(network, b2, b5, "l25", 0.0);
        createLine(network, b3, b5, "l35", 0.0);
        createLine(network, b5, b6, "l56", 0.1);
        return network;
    }

    /**
     * l1 --- b1 ---- b2 ==== b3 ---- b4 --- l4
     *                 |      |
     *                   T3WT
     *                     |
     *                    b5
     *                    |
     *                    |
     *                   b6
     *                   |
     *                  g6
     */
    public static Network createWithNonImpedantThreeWindingsTransformer() {
        Network network = Network.create("test", "code");
        Bus b1 = createBus(network, "s", "b1");
        Bus b2 = createBus(network, "s", "b2");
        Bus b3 = createBus(network, "s", "b3");
        Bus b4 = createBus(network, "s", "b4");
        Bus b5 = createBus(network, "s", "b5");
        Bus b6 = createBus(network, "s", "b6");
        createGenerator(b6, "g6", 3, 1);
        createLoad(b1, "ld1", 2);
        createLoad(b4, "ld4", 1);
        createLine(network, b1, b2, "l12", 0.1);
        createLine(network, b3, b4, "l34", 0.1);
        createLine(network, b5, b6, "l56", 0.1);
        createThreeWindingsTransformer(network, "s", b2, b3, b5, "t3wt", 0., 1., 0., 1., 0., 1.);
        return network;
    }

    /**
     * 400 kV network, g3 injects 600 MW through non impedant branch l23 and is limited to 100 MVar,
     * so that it is switched PQ by the reactive limits outer loop.
     *
     * g1                          g3
     * |                           |
     * b1 ---------- b2 ========== b3
     *               |
     *               ld2
     */
    public static Network createWithGeneratorBehindNonImpedantBranch() {
        Network network = Network.create("test", "code");
        Bus b1 = createBus(network, "s", "b1", 400);
        Bus b2 = createBus(network, "s", "b2", 400);
        Bus b3 = createBus(network, "s", "b3", 400);
        createGenerator(b1, "g1", 400, 400);
        createGenerator(b3, "g3", 600, 410)
                .newMinMaxReactiveLimits()
                    .setMinQ(-100)
                    .setMaxQ(100)
                    .add();
        createLoad(b2, "ld2", 1000, 400);
        createLine(network, b1, b2, "l12", 1, 20);
        createLine(network, b2, b3, "l23", 0, 0);
        return network;
    }

    /**
     *                          l7     l9
     *                          |      |
     *                l2       b7     b9
     *                |        |      |
     *               b2       b6 === b8
     *               |      //
     * l1 -- b1 --- b3 --- b5
     *               |      \\
     *               b4       b10 === b12
     *                |         |       |
     *                l4        b11     b13
     *                            |       |
     *                            l11     l13
     */
    public static Network createWith13BusesNonImpedantSubNetwork() {
        Network network = Network.create("test", "code");
        Bus b1 = createBus(network, "s", "b1");
        Bus b2 = createBus(network, "s", "b2");
        Bus b3 = createBus(network, "s", "b3");
        Bus b4 = createBus(network, "s", "b4");
        Bus b5 = createBus(network, "s", "b5");
        Bus b6 = createBus(network, "s", "b6");
        Bus b7 = createBus(network, "s", "b7");
        Bus b8 = createBus(network, "s", "b8");
        Bus b9 = createBus(network, "s", "b9");
        Bus b10 = createBus(network, "s", "b10");
        Bus b11 = createBus(network, "s", "b11");
        Bus b12 = createBus(network, "s", "b12");
        Bus b13 = createBus(network, "s", "b13");
        createLoad(b1, "ld1", 2);
        createLoad(b2, "ld2", 2);
        createLoad(b4, "ld4", 2);
        createLoad(b7, "ld7", 2);
        createLoad(b9, "ld9", 2);
        createLoad(b11, "ld11", 2);
        createLoad(b13, "ld13", 2);
        createLine(network, b1, b3, "l13", 0.1);
        createLine(network, b2, b3, "l23", 0.1);
        createLine(network, b3, b4, "l34", 0.1);
        createLine(network, b3, b5, "l35", 0.1);
        createLine(network, b5, b6, "l56", 0.0);
        createLine(network, b6, b7, "l67", 0.1);
        createLine(network, b6, b8, "l68", 0.0);
        createLine(network, b8, b9, "l89", 0.1);
        createLine(network, b5, b10, "l5-10", 0.0);
        createLine(network, b10, b11, "l10-11", 0.1);
        createLine(network, b10, b12, "l10-12", 0.0);
        createLine(network, b12, b13, "l12-13", 0.1);
        return network;
    }
}
