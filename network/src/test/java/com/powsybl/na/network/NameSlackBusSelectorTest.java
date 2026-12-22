/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
class NameSlackBusSelectorTest {

    private Network network;

    @BeforeEach
    void setUp() {
        network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
    }

    @Test
    void test() {
        List<LfNetwork> lfNetworks = Networks.load(network, new NameSlackBusSelector("VLGEN_0"));
        LfNetwork lfNetwork = lfNetworks.get(0);
        assertEquals("VLGEN_0", lfNetwork.getSynchronousNetworks().getFirst().getSlackBuses().getFirst().getId());

        lfNetworks = Networks.load(network, new NameSlackBusSelector("VLLOAD_0"));
        lfNetwork = lfNetworks.get(0);

        assertEquals("VLLOAD_0", lfNetwork.getSynchronousNetworks().getFirst().getSlackBuses().getFirst().getId());
    }

    @Test
    void voltageLevelIdTest() {
        List<LfNetwork> lfNetworks = Networks.load(network, new NameSlackBusSelector("VLGEN"));
        LfNetwork lfNetwork = lfNetworks.get(0);
        assertEquals("VLGEN_0", lfNetwork.getSynchronousNetworks().getFirst().getSlackBuses().getFirst().getId());

        // test with multiple buses
        var vlgen = network.getVoltageLevel("VLGEN");
        vlgen.getBusBreakerView().newBus()
                .setId("NEW_BUS")
                .add();
        vlgen.getBusBreakerView().newSwitch()
                .setId("NEW_SWITCH")
                .setBus1("NGEN")
                .setBus2("NEW_BUS")
                .setOpen(false)
                .add();
        vlgen.newLoad()
                .setId("NEW_LOAD")
                .setConnectableBus("NEW_BUS")
                .setBus("NEW_BUS")
                .setP0(10)
                .setQ0(10)
                .add();
        LfNetworkParameters parameters = new LfNetworkParameters()
                .setSlackBusSelector(new NameSlackBusSelector("VLGEN"))
                .setBreakers(true);
        lfNetworks = Networks.load(network, parameters);
        lfNetwork = lfNetworks.get(0);
        assertEquals("NGEN", lfNetwork.getSynchronousNetworks().get(0).getSlackBuses().get(0).getId());
    }

    private static SlackBusSelector fromMode(SlackBusSelectionMode mode, String... busesOrVoltageLevelsIds) {
        return SlackBusSelector.fromMode(mode, List.of(busesOrVoltageLevelsIds),
                LfNetworkParameters.PLAUSIBLE_ACTIVE_POWER_LIMIT_DEFAULT_VALUE, MostMeshedSlackBusSelector.MAX_NOMINAL_VOLTAGE_PERCENTILE_DEFAULT_VALUE, Set.of());
    }

    private String selectSlackBus(SlackBusSelector selector) {
        List<LfNetwork> lfNetworks = Networks.load(network, selector);
        return lfNetworks.getFirst().getSynchronousNetworks().getFirst().getSlackBuses().getFirst().getId();
    }

    @Test
    void testNameThenMostMeshed() {
        // VLHV1_0 has 3 incident branches, whereas VLGEN_0 has 1 incident branch
        assertEquals("VLHV1_0", selectSlackBus(fromMode(SlackBusSelectionMode.NAME, "VLGEN_0", "VLHV1_0")));
    }

    @Test
    void testNameThenFirst() {
        assertEquals("VLGEN_0", selectSlackBus(fromMode(SlackBusSelectionMode.NAME_THEN_FIRST, "VLGEN_0", "VLHV1_0")));
        assertEquals("VLHV1_0", selectSlackBus(fromMode(SlackBusSelectionMode.NAME_THEN_FIRST, "VLHV1_0", "VLGEN_0")));
    }

    @Test
    void testFallback() {
        // no matching ID: fallback to the first bus of the network instead of the most meshed one
        assertEquals("VLGEN_0", selectSlackBus(fromMode(SlackBusSelectionMode.NAME_THEN_FIRST, "NOT_EXISTING")));
        assertEquals("VLHV1_0", selectSlackBus(fromMode(SlackBusSelectionMode.NAME, "NOT_EXISTING")));
    }
}
