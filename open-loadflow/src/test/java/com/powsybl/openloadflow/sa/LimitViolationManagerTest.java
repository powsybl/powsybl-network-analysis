/**
 * Copyright (c) 2026, Artelys (https://www.artelys.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.sa;

import com.powsybl.iidm.criteria.duration.EqualityTemporaryDurationCriterion;
import com.powsybl.iidm.network.LimitType;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.TwoSides;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.network.LfBranch;
import com.powsybl.na.network.LfNetwork;
import com.powsybl.na.network.LfNetworkParameters;
import com.powsybl.na.network.LoadFlowModel;
import com.powsybl.na.network.impl.Networks;
import com.powsybl.na.network.util.NetworkStateBranchFlows;
import com.powsybl.security.limitscaling.LimitScaling;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.powsybl.na.test.networks.ZeroImpedanceNetworkFactory.createWith3BusesNonImpedantSubNetwork;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/**
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
class LimitViolationManagerTest {

    @Test
    void testBranchFlowsOnlyQueriedForZeroImpedanceBranchesWithLimits() {
        Network network = createWith3BusesNonImpedantSubNetwork();
        network.getLine("l25").getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(100).add();
        network.getLine("l12").getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(100).add();
        LfNetwork lfNetwork = Networks.load(network, new LfNetworkParameters()).getFirst();
        LfBranch l25 = lfNetwork.getBranchById("l25");
        LfBranch l12 = lfNetwork.getBranchById("l12");
        assertTrue(l25.isZeroImpedance(LoadFlowModel.AC));
        assertFalse(l12.isZeroImpedance(LoadFlowModel.AC));

        // no load flow run: only the calls made by detection are checked, not the flow values
        NetworkStateBranchFlows branchFlows = spy(new NetworkStateBranchFlows(LoadFlowModel.AC, 1.0));
        new LimitViolationManager(network, lfNetwork, List.of()).detectViolations(lfNetwork, branchFlows);

        verify(branchFlows).isZeroImpedance(l25);
        verify(branchFlows).getFlows(l25);
        // impedant branch evaluables are read directly
        verify(branchFlows).isZeroImpedance(l12);
        // branches without limits are never queried, so they never trigger a zero impedance flows computation
        verifyNoMoreInteractions(branchFlows);
    }

    @Test
    void testSensibleLimitsAreMinimumScaledLimitsPerSideAndType() {
        Network network = createWith3BusesNonImpedantSubNetwork();
        var line = network.getLine("l12");
        line.getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits()
                .setPermanentLimit(500)
                .beginTemporaryLimit().setName("600").setAcceptableDuration(600).setValue(800).endTemporaryLimit()
                .beginTemporaryLimit().setName("60").setAcceptableDuration(60).setValue(600).endTemporaryLimit()
                .add();
        line.getOrCreateSelectedOperationalLimitsGroup1("SECOND").newCurrentLimits().setPermanentLimit(450).add();
        line.getOrCreateSelectedOperationalLimitsGroup1().newActivePowerLimits().setPermanentLimit(50).add();
        line.getOrCreateSelectedOperationalLimitsGroup1("SECOND").newActivePowerLimits().setPermanentLimit(40).add();
        line.getOrCreateSelectedOperationalLimitsGroup1().newApparentPowerLimits().setPermanentLimit(60).add();
        line.addSelectedOperationalLimitsGroups(TwoSides.ONE, "DEFAULT", "SECOND");

        LfNetwork lfNetwork = Networks.load(network, new LfNetworkParameters()).getFirst();
        LfBranch branch = lfNetwork.getBranchById("l12");
        LimitScaling scaling = LimitScaling.builder(LimitType.CURRENT, 0.5)
                .withLimitDurationCriteria(new EqualityTemporaryDurationCriterion(600))
                .build();
        new LimitViolationManager(network, lfNetwork, List.of(scaling));

        double nominalV = line.getTerminal1().getVoltageLevel().getNominalV();
        assertEquals(400.0, branch.getSensibleLimit1().current() * PerUnit.ib(nominalV), 1e-9);
        assertEquals(40.0 / PerUnit.SB, branch.getSensibleLimit1().activePower(), 1e-9);
        assertEquals(60.0 / PerUnit.SB, branch.getSensibleLimit1().apparentPower(), 1e-9);
        assertTrue(branch.getSensibleLimit2().isEmpty());
    }

    @Test
    void testIidmLimitsAreReadOnlyAfterSensibleLimitIsExceeded() {
        Network network = createWith3BusesNonImpedantSubNetwork();
        network.getLine("l12").getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(100).add();
        LfNetwork lfNetwork = Networks.load(network, new LfNetworkParameters()).getFirst();
        LfBranch branch = lfNetwork.getBranchById("l12");
        branch.setI1(() -> 0.0);
        branch.setI2(() -> 0.0);
        NetworkStateBranchFlows branchFlows = new NetworkStateBranchFlows(LoadFlowModel.AC, 1.0);
        Network spyNetwork = spy(network);
        LimitViolationManager manager = new LimitViolationManager(spyNetwork, lfNetwork, List.of());

        manager.detectViolations(lfNetwork, branchFlows);

        verify(spyNetwork, never()).getLine(anyString());
        assertTrue(manager.getLimitViolations().isEmpty());

        branch.setI1(() -> 1.0);
        manager.detectViolations(lfNetwork, branchFlows);

        verify(spyNetwork).getLine("l12");
        assertEquals(1, manager.getLimitViolations().size());
    }
}
