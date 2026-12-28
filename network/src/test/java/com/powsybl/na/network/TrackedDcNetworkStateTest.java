/*
 * Copyright (c) 2026, Artelys (https://www.artelys.com/)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.serde.test.MetrixTutorialSixBusesFactory;
import com.powsybl.na.network.impl.Networks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.StringWriter;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
class TrackedDcNetworkStateTest {

    private LfNetwork lfNetwork;

    private TrackedDcNetworkState state;

    @BeforeEach
    void setUp() {
        lfNetwork = Networks.load(MetrixTutorialSixBusesFactory.create(), new MostMeshedSlackBusSelector()).getFirst();
        state = new TrackedDcNetworkState(lfNetwork);
    }

    @AfterEach
    void tearDown() {
        state.close();
    }

    private static String toJson(LfNetwork lfNetwork) {
        StringWriter writer = new StringWriter();
        lfNetwork.writeJson(writer);
        return writer.toString();
    }

    @Test
    void testRestoreOnlyModifiedElements() {
        state.save();
        LfGenerator generator = lfNetwork.getGeneratorById("SO_G1");
        LfBus modifiedBus = generator.getBus();
        LfBus otherBus = lfNetwork.getBuses().stream().filter(bus -> bus != modifiedBus).findFirst().orElseThrow();
        double targetP = generator.getTargetP();
        double angle = otherBus.getAngle();

        generator.setTargetP(targetP + 1);
        otherBus.setAngle(angle + 1);

        state.restore();
        assertEquals(targetP, generator.getTargetP(), 0);
        assertEquals(angle + 1, otherBus.getAngle(), 0); // angles are not tracked

        state.restoreAll();
        assertEquals(angle, otherBus.getAngle(), 0);
    }

    private static Stream<Arguments> modifications() {
        return Stream.<Map.Entry<String, Consumer<LfNetwork>>>of(
                Map.entry("generator initial target P", n -> n.getGeneratorById("SO_G1").setInitialTargetP(1)),
                Map.entry("generator participation", n -> n.getGeneratorById("SO_G1").setParticipating(false)),
                Map.entry("generator disabling", n -> n.getGeneratorById("SO_G1").setDisabled(true)),
                Map.entry("load variable target P", n -> getLoad(n).setAbsVariableTargetP(1)),
                Map.entry("original load disabling", n -> getLoad(n).setOriginalLoadDisabled("SO_L", true)),
                Map.entry("tap position", n -> n.getBranchById("NE_NO_1").getPiModel().setTapPosition(5))
        ).map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    private static LfLoad getLoad(LfNetwork lfNetwork) {
        return lfNetwork.getBuses().stream().flatMap(bus -> bus.getLoads().stream())
                .filter(load -> load.getOriginalIds().contains("SO_L")).findFirst().orElseThrow();
    }

    /**
     * Each attribute modified alone must be notified, otherwise it would not be restored.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("modifications")
    void testRestoreAttributeModifiedAlone(String name, Consumer<LfNetwork> modification) {
        state.save();
        String base = toJson(lfNetwork);
        modification.accept(lfNetwork);
        assertNotEquals(base, toJson(lfNetwork));
        state.restore();
        assertEquals(base, toJson(lfNetwork));
    }
}
