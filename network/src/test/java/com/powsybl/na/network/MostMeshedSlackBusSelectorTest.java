/**
 * Copyright (c) 2023, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.na.network.impl.Networks;
import com.powsybl.na.test.networks.EurostagFactory;
import com.powsybl.na.test.networks.NodeBreakerNetworkFactory;
import com.powsybl.na.test.networks.ZeroImpedanceNetworkFactory;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
class MostMeshedSlackBusSelectorTest {

    private static List<LfBus> loadAndGetSlackBuses(Network network, boolean breakers) {
        return loadAndGetSlackBuses(network, breakers, new MostMeshedSlackBusSelector());
    }

    private static List<LfBus> loadAndGetSlackBuses(Network network, boolean breakers, SlackBusSelector selector) {
        return loadAndGetSlackBuses(network, breakers, selector, 1);
    }

    private static List<LfBus> loadAndGetSlackBuses(Network network, boolean breakers, SlackBusSelector selector, int maxSlackBus) {
        LfNetworkParameters parameters = new LfNetworkParameters()
                .setSlackBusSelector(selector)
                .setBreakers(breakers)
                .setMaxSlackBusCount(maxSlackBus);
        var syncNetworks = Networks.load(network, parameters).getFirst()
                .getSynchronousNetworks();
        assertEquals(1, syncNetworks.size());
        return syncNetworks.getFirst().getSlackBuses();
    }

    @Test
    void test() {
        var network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        assertEquals("VLHV1_0", loadAndGetSlackBuses(network, false).getFirst().getId());
        var selector = new MostMeshedSlackBusSelector(50, Collections.emptySet(), LoadFlowModel.AC);
        assertEquals("VLLOAD_0", loadAndGetSlackBuses(network, false, selector).getFirst().getId());
    }

    @Test
    void testZeroImpedanceNetwork() {
        var network = ZeroImpedanceNetworkFactory.createWith7BusesNonImpedantSubNetwork();
        assertEquals("b3_vl_0", loadAndGetSlackBuses(network, false).getFirst().getId());
    }

    @Test
    void testMultipleZeroImpedanceSubNetworks() {
        var network = ZeroImpedanceNetworkFactory.createWith4Buses2NonImpedantSubNetworks();
        assertEquals("b1_vl_0", loadAndGetSlackBuses(network, false).getFirst().getId());
        List<LfBus> slackBuses = loadAndGetSlackBuses(network, false, new MostMeshedSlackBusSelector(), 2);
        // b1 and b2 are in the same zero impedance group, so only b1 or b2 can be returned, even if they are the two most meshed nodes
        assertEquals(List.of("b1_vl_0", "b3_vl_0"), slackBuses.stream().map(LfBus::getId).toList());
    }

    @Test
    void testSameSlackInBusViewAndInBusBreakerWithRetainedSwitches() {
        Network network = NodeBreakerNetworkFactory.createWith4Bars();
        network.getVoltageLevel("VL1").getNodeBreakerView().newBreaker()
                .setId("C2")
                .setNode1(0)
                .setNode2(1)
                .add();
        network.getVoltageLevel("VL1").getNodeBreakerView().newBreaker()
                .setId("C3")
                .setNode1(0)
                .setNode2(1)
                .add();

        // Bus view:
        //     /‾‾‾‾‾‾‾‾‾\
        //  VL1 -- VL2 -- VL3
        //     \__/   \__/
        // VL2 is selected as the most meshed node
        LfBus busViewSlack = loadAndGetSlackBuses(network, false).getFirst();
        assertEquals("VL2_0", busViewSlack.getId());

        network.getSwitches().forEach(s -> s.setRetained(true));
        // Bus breaker:
        // node 1 of VL1 is the most meshed (6 branches), but its zero impedance network degree is 3
        // node 0 of VL2 isn't the most meshed (5 branches), but its zero impedance network degree is 4
        LfBus retainedSwitchesSlack = loadAndGetSlackBuses(network, true).getFirst();
        assertEquals("VL2_0", retainedSwitchesSlack.getId());
    }
}
