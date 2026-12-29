/**
 * Copyright (c) 2023, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.ac;

import com.powsybl.iidm.network.Load;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.VoltageLevel;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.na.test.CommonTestConfig;
import com.powsybl.na.test.ServiceParameterResolver;
import com.powsybl.na.test.networks.EurostagFactory;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.OpenLoadFlowProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.powsybl.na.test.LoadFlowAssert.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
@ExtendWith(ServiceParameterResolver.class)
class LoadModelTest {

    private final CommonTestConfig commonTestConfig;

    LoadModelTest(CommonTestConfig commonTestConfig) {
        this.commonTestConfig = commonTestConfig;
    }

    private LoadFlow.Runner loadFlowRunner;
    private LoadFlowParameters parameters;
    private OpenLoadFlowParameters parametersExt;

    @BeforeEach
    void setUp() {
        loadFlowRunner = new LoadFlow.Runner(new OpenLoadFlowProvider(commonTestConfig.matrixFactory()));
        parameters = new LoadFlowParameters();
        parametersExt = OpenLoadFlowParameters.create(parameters)
                .setUseLoadModel(true);
    }

    @Test
    void zipLoadModelTest() {
        Network network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        Load load = network.getLoad("LOAD");
        VoltageLevel vlload = network.getVoltageLevel("VLLOAD");
        Load zipLoad = vlload.newLoad()
                .setId("ZIPLOAD")
                .setBus("NLOAD")
                .setP0(50)
                .setQ0(30)
                .newZipModel()
                    .setC0p(0.5)
                    .setC0q(0.55)
                    .setC1p(0.3)
                    .setC1q(0.35)
                    .setC2p(0.2)
                    .setC2q(0.1)
                    .add()
                .add();
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertSame(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().get(0).getStatus());
        assertActivePowerEquals(48.786, zipLoad.getTerminal());
        assertReactivePowerEquals(29.425, zipLoad.getTerminal());
        assertActivePowerEquals(600, load.getTerminal());
        assertReactivePowerEquals(200, load.getTerminal());
    }

    @ParameterizedTest
    @CsvSource({
        "0.8, 0.9, 144.775",
        "2,   2,   144.885",
        "2,   0,   144.749",
        "0,   2,   144.824",
        "0,   0,   144.684"
    })
    void expLoadModelTest(double np, double nq, double expectedV) {
        Network network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        Load load = network.getLoad("LOAD");
        VoltageLevel vlload = network.getVoltageLevel("VLLOAD");
        Load expLoad = vlload.newLoad()
                .setId("EXPLOAD")
                .setBus("NLOAD")
                .setP0(50)
                .setQ0(30)
                .newExponentialModel()
                    .setNp(np)
                    .setNq(nq)
                .add()
                .add();
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertSame(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().get(0).getStatus());
        assertEquals(150, vlload.getNominalV(), 0);
        var bus = expLoad.getTerminal().getBusView().getBus();
        assertVoltageEquals(expectedV, bus);
        double v = bus.getV() / vlload.getNominalV();
        assertActivePowerEquals(expLoad.getP0() * Math.pow(v, np), expLoad.getTerminal());
        assertReactivePowerEquals(expLoad.getQ0() * Math.pow(v, nq), expLoad.getTerminal());
        assertActivePowerEquals(600, load.getTerminal());
        assertReactivePowerEquals(200, load.getTerminal());
        assertLoadBusPowerBalance(network);
    }

    private static void assertLoadBusPowerBalance(Network network) {
        var secondary = network.getTwoWindingsTransformer("NHV2_NLOAD").getTerminal2();
        var vl = network.getVoltageLevel("VLLOAD");
        assertActivePowerEquals(-vl.getLoadStream().mapToDouble(l -> l.getTerminal().getP()).sum(), secondary);
        assertReactivePowerEquals(-vl.getLoadStream().mapToDouble(l -> l.getTerminal().getQ()).sum(), secondary);
    }

    @Test
    void zipAndExpLoadModelTest() {
        Network network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        Load load = network.getLoad("LOAD");
        VoltageLevel vlload = network.getVoltageLevel("VLLOAD");
        Load zipLoad = vlload.newLoad()
                .setId("ZIPLOAD")
                .setBus("NLOAD")
                .setP0(50)
                .setQ0(30)
                .newZipModel()
                    .setC0p(0.5)
                    .setC0q(0.55)
                    .setC1p(0.3)
                    .setC1q(0.35)
                    .setC2p(0.2)
                    .setC2q(0.1)
                    .add()
                .add();
        Load expLoad = vlload.newLoad()
                .setId("EXPLOAD")
                .setBus("NLOAD")
                .setP0(50)
                .setQ0(30)
                .newExponentialModel()
                    .setNp(0.8)
                    .setNq(0.9)
                .add()
                .add();
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertSame(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().get(0).getStatus());
        assertActivePowerEquals(48.116, zipLoad.getTerminal());
        assertReactivePowerEquals(29.107, zipLoad.getTerminal());
        assertActivePowerEquals(47.800, expLoad.getTerminal());
        assertReactivePowerEquals(28.519, expLoad.getTerminal());
        assertActivePowerEquals(600, load.getTerminal());
        assertReactivePowerEquals(200, load.getTerminal());
        assertLoadBusPowerBalance(network);
    }

    @Test
    void dummyZipLoadModelTest() {
        Network network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        Load load = network.getLoad("LOAD");
        load.remove();
        VoltageLevel vlload = network.getVoltageLevel("VLLOAD");
        Load zipLoad = vlload.newLoad()
                .setId("ZIPLOAD")
                .setBus("NLOAD")
                .setP0(600.0)
                .setQ0(200.0)
                .newZipModel()
                    .setC0p(1)
                    .setC0q(1)
                    .add()
                .add();
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertSame(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().get(0).getStatus());
        assertActivePowerEquals(600, zipLoad.getTerminal());
        assertReactivePowerEquals(200, zipLoad.getTerminal());
    }

    @Test
    void zipLoadModelAndDistributedSlackOnLoadTest() {
        Network network = EurostagFactory.fix(EurostagTutorialExample1Factory.create());
        Load load = network.getLoad("LOAD");
        VoltageLevel vlload = network.getVoltageLevel("VLLOAD");
        Load zipLoad = vlload.newLoad()
                .setId("ZIPLOAD")
                .setBus("NLOAD")
                .setP0(50)
                .setQ0(30)
                .newZipModel()
                .setC0p(0.5)
                .setC0q(0.55)
                .setC1p(0.3)
                .setC1q(0.35)
                .setC2p(0.2)
                .setC2q(0.1)
                .add()
                .add();
        parameters.setBalanceType(LoadFlowParameters.BalanceType.PROPORTIONAL_TO_LOAD);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertSame(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().get(0).getStatus());
        assertActivePowerEquals(45.326, zipLoad.getTerminal());
        assertReactivePowerEquals(29.519, zipLoad.getTerminal());
        assertActivePowerEquals(555.193, load.getTerminal());
        assertReactivePowerEquals(200, load.getTerminal());
    }
}
