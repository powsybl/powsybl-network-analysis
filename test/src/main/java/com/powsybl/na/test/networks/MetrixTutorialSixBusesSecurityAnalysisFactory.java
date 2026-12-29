/**
 * Copyright (c) 2023, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.test.networks;

import com.powsybl.iidm.network.Line;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.serde.test.MetrixTutorialSixBusesFactory;

import java.util.Set;

/**
 * @author Caio Luke {@literal <caio.luke at artelys.com>}
 * @author Bertrand Rix {@literal <bertrand.rix at artelys.com>}
 * @author Anne Tilloy {@literal <anne.tilloy at rte-france.com>}
 */
public class MetrixTutorialSixBusesSecurityAnalysisFactory extends AbstractLoadFlowNetworkFactory {

    public static Network createWithCurrentLimits() {
        Network network = MetrixTutorialSixBusesFactory.create();

        Set<String> lowLimitLines = Set.of("S_SO_1", "S_SO_2");
        network.getGenerator("SO_G2")
                .setTargetP(680.0);

        // change resistance
        for (Line line : network.getLines()) {
            line.setR(0.2);
            if (lowLimitLines.contains(line.getId())) {
                line.getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(350.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newCurrentLimits().setPermanentLimit(350.0).add();
            } else {
                line.getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(400.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newCurrentLimits().setPermanentLimit(400.0).add();
            }
        }

        network.getTwoWindingsTransformer("NE_NO_1").setR(0.1);
        return network;
    }

    public static Network createWithCurrentLimits2() {
        Network network = MetrixTutorialSixBusesFactory.create();
        network.getVoltageLevel("SE_poste").setLowVoltageLimit(375);

        Set<String> specialLimitLines = Set.of("S_SE_1", "S_SE_2", "SE_NE_1", "SE_NE_2");
        network.getGenerator("SO_G2")
                .setTargetP(120.0);
        network.getGenerator("N_G")
                .setTargetP(600.0)
                .removeVoltageRegulation();
        network.getGenerator("SE_G")
                .setTargetP(50.0)
                .removeVoltageRegulation();
        network.getLoad("SE_L1")
                .setP0(300.0);

        // change resistance
        for (Line line : network.getLines()) {
            if (specialLimitLines.contains(line.getId())) {
                line.setR(90.0);
                line.getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(2000.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newCurrentLimits().setPermanentLimit(2000.0).add();
            } else {
                line.setR(0.2);
                line.getOrCreateSelectedOperationalLimitsGroup1().newCurrentLimits().setPermanentLimit(1000.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newCurrentLimits().setPermanentLimit(1000.0).add();
            }
        }

        network.getTwoWindingsTransformer("NE_NO_1").setR(0.1);
        return network;
    }

    public static Network createWithActivePowerLimits() {
        Network network = MetrixTutorialSixBusesFactory.create();

        network.getGenerator("SO_G2")
                .setTargetP(680.0);
        Set<String> lowLimitLines = Set.of("S_SO_1", "S_SO_2");
        // change resistance and add limits to all lines
        for (Line line : network.getLines()) {
            line.setR(0.2);
            if (lowLimitLines.contains(line.getId())) {
                line.getOrCreateSelectedOperationalLimitsGroup1().newActivePowerLimits().setPermanentLimit(250.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newActivePowerLimits().setPermanentLimit(250.0).add();
            } else {
                line.getOrCreateSelectedOperationalLimitsGroup1().newActivePowerLimits().setPermanentLimit(300.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newActivePowerLimits().setPermanentLimit(300.0).add();
            }
        }
        network.getTwoWindingsTransformer("NE_NO_1")
                .setR(0.1);

        return network;
    }

    public static Network createWithApparentPowerLimits() {
        Network network = MetrixTutorialSixBusesFactory.create();

        network.getGenerator("SO_G2")
                .setTargetP(680.0);
        Set<String> lowLimitLines = Set.of("S_SO_1", "S_SO_2");

        for (Line line : network.getLines()) {
            line.setR(0.2);
            if (lowLimitLines.contains(line.getId())) {
                line.getOrCreateSelectedOperationalLimitsGroup1().newApparentPowerLimits().setPermanentLimit(250.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newApparentPowerLimits().setPermanentLimit(250.0).add();
            } else {
                line.getOrCreateSelectedOperationalLimitsGroup1().newApparentPowerLimits().setPermanentLimit(300.0).add();
                line.getOrCreateSelectedOperationalLimitsGroup2().newApparentPowerLimits().setPermanentLimit(300.0).add();
            }
        }
        network.getTwoWindingsTransformer("NE_NO_1")
                .setR(0.1);
        return network;
    }
}
