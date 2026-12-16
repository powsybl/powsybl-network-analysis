/**
 * Copyright (c) 2026, Elia Group (https://www.eliagroup.eu)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.test.networks;

import com.powsybl.ieeecdf.converter.IeeeCdfNetworkFactory;
import com.powsybl.iidm.network.Line;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.ShuntCompensator;
import com.powsybl.iidm.network.ShuntCompensatorNonLinearModel;
import com.powsybl.iidm.network.TopologyKind;
import com.powsybl.iidm.network.VoltageLevel;

/**
 * Networks for the tests of the state estimation.
 *
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
public final class StateEstimationNetworkFactory {

    /** The line that the variants of the IEEE 14 bus network modify. */
    public static final String IEEE14_MODIFIED_LINE_ID = "L1-2-1";

    private StateEstimationNetworkFactory() {
    }

    /**
     * The IEEE 14 bus network, with a line that has no impedance and no shunt admittance.
     */
    public static Network createIeee14WithLineWithoutImpedance() {
        Network network = IeeeCdfNetworkFactory.create14();
        network.getLine(IEEE14_MODIFIED_LINE_ID).setR(0).setX(0).setG1(0).setB1(0).setG2(0).setB2(0);
        return network;
    }

    /**
     * The IEEE 14 bus network, with a line that is open at side 2.
     *
     * @param charging whether the line keeps its shunt admittance. With it, the line draws a charging
     *                 current at side 1. Without it, the line carries no current
     * @return the network
     */
    public static Network createIeee14WithLineOpenAtSide2(boolean charging) {
        Network network = IeeeCdfNetworkFactory.create14();
        Line line = network.getLine(IEEE14_MODIFIED_LINE_ID);
        if (!charging) {
            line.setG1(0).setB1(0).setG2(0).setB2(0);
        }
        line.getTerminal2().disconnect();
        return network;
    }

    /**
     * The network of {@link ShuntNetworkFactory}, with one section of the shunt compensator in
     * service. The section has a conductance, so the shunt compensator also consumes active power.
     */
    public static Network createShuntWithLossySection() {
        Network network = ShuntNetworkFactory.create();
        ShuntCompensator shunt = network.getShuntCompensator("SHUNT");
        shunt.setSectionCount(1);
        ((ShuntCompensatorNonLinearModel) shunt.getModel()).getAllSections().getFirst().setG(1e-5);
        return network;
    }

    /**
     * One bus with one load and no branch.
     */
    public static Network createSingleBus() {
        Network network = Network.create("one-bus", "test");
        VoltageLevel vl = network.newSubstation().setId("S").add()
                .newVoltageLevel().setId("VL").setNominalV(100).setTopologyKind(TopologyKind.BUS_BREAKER).add();
        vl.getBusBreakerView().newBus().setId("B").add();
        vl.newLoad().setId("L").setBus("B").setConnectableBus("B").setP0(10).setQ0(0).add();
        return network;
    }
}
