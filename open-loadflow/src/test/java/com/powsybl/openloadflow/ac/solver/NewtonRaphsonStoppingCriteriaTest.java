/**
 * Copyright (c) 2023, Coreso SA (https://www.coreso.eu/) and TSCNET Services GmbH (https://www.tscnet.eu/)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.ac.solver;

import com.powsybl.commons.report.ReportNode;
import com.powsybl.commons.test.PowsyblTestReportResourceBundle;
import com.powsybl.iidm.network.Bus;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.Terminal;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.loadflow.LoadFlowRunParameters;
import com.powsybl.na.equations.EquationSystem;
import com.powsybl.na.equations.ac.AcEquationSystemCreator;
import com.powsybl.na.equations.ac.AcEquationType;
import com.powsybl.na.equations.ac.AcVariableType;
import com.powsybl.na.network.*;
import com.powsybl.na.network.impl.Networks;
import com.powsybl.na.test.CommonTestConfig;
import com.powsybl.na.test.ServiceParameterResolver;
import com.powsybl.na.test.networks.BoundaryFactory;
import com.powsybl.na.test.networks.EurostagFactory;
import com.powsybl.na.test.networks.ShuntNetworkFactory;
import com.powsybl.na.test.networks.VoltageControlNetworkFactory;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.OpenLoadFlowProvider;
import com.powsybl.openloadflow.ac.AsymmetricalLoadFlowTest;
import com.powsybl.openloadflow.lf.PowsyblOpenLoadFlowReportResourceBundle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.stream.Stream;

import static com.powsybl.na.test.LoadFlowAssert.assertAngleEquals;
import static com.powsybl.na.test.LoadFlowAssert.assertTxtReportEquals;
import static com.powsybl.na.test.LoadFlowAssert.assertVoltageEquals;
import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Alexandre Le Jean {@literal <alexandre.le-jean at artelys.com>}
 */
@ExtendWith(ServiceParameterResolver.class)
class NewtonRaphsonStoppingCriteriaTest {

    private final CommonTestConfig commonTestConfig;

    NewtonRaphsonStoppingCriteriaTest(CommonTestConfig commonTestConfig) {
        this.commonTestConfig = commonTestConfig;
    }

    private Network network;
    private LoadFlow.Runner loadFlowRunner;
    private LoadFlowParameters parameters;

    @BeforeEach
    void setUp() {
        network = BoundaryFactory.create();
        loadFlowRunner = new LoadFlow.Runner(new OpenLoadFlowProvider(commonTestConfig.matrixFactory()));
        parameters = new LoadFlowParameters();
    }

    @Test
    void testDefaultUniformCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.UNIFORM_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testConvergedUniformCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setNewtonRaphsonConvEpsPerEq(0.1)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.UNIFORM_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testDefaultPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testVoltageConvergedPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxVoltageMismatch(1)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testActivePowerConvergedPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxActivePowerMismatch(0.038)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testActivePowerMaxIterationPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxActivePowerMismatch(1E-15)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertFalse(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.MAX_ITERATION_REACHED, result.getComponentResults().getFirst().getStatus());
    }

    @Test
    void testReactivePowerConvergedPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxReactivePowerMismatch(1E-10)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(3, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testReactivePowerMaxIterationPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxReactivePowerMismatch(1E-15)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertFalse(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.MAX_ITERATION_REACHED, result.getComponentResults().getFirst().getStatus());
    }

    @Test
    void testAngleConvergedPerEquationCriteria() {
        OpenLoadFlowParameters.create(parameters)
                .setMaxAngleMismatch(1E-10)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());

        OpenLoadFlowParameters.create(parameters)
                .setMaxAngleMismatch(1E-10)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(2, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testRatioMaxIterationPerEquationCriteria() {
        network = VoltageControlNetworkFactory.createWithTransformerSharedRemoteControl();
        OpenLoadFlowParameters.create(parameters)
                .setTransformerVoltageControlMode(OpenLoadFlowParameters.TransformerVoltageControlMode.WITH_GENERATOR_VOLTAGE_CONTROL)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        parameters.setTransformerVoltageControlOn(true);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(4, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testSusceptanceMaxIterationPerEquationCriteria() {
        network = ShuntNetworkFactory.createWithTwoShuntCompensators();
        OpenLoadFlowParameters.create(parameters)
                .setShuntVoltageControlMode(OpenLoadFlowParameters.ShuntVoltageControlMode.INCREMENTAL_VOLTAGE_CONTROL)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        parameters.setShuntCompensatorVoltageControlOn(true);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, result.getComponentResults().getFirst().getStatus());
        assertEquals(4, result.getComponentResults().getFirst().getIterationCount());
    }

    @Test
    void testReactivePowerConvergedPerEquationCriteria2() {
        network = BoundaryFactory.createWithoutLoads();
        parameters.setUseReactiveLimits(true);
        OpenLoadFlowParameters.create(parameters)
                .setMaxReactivePowerMismatch(1E-2)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);
        LoadFlowResult result = loadFlowRunner.run(network, parameters);

        assertTrue(result.isFullyConverged());
        double b1Q = network.getBusBreakerView().getBus("b1")
                .getConnectedTerminalStream()
                .map(Terminal::getQ)
                .filter(d -> !Double.isNaN(d))
                .reduce(0.0, Double::sum);
        double b2Q = network.getBusBreakerView().getBus("b2")
                .getConnectedTerminalStream()
                .map(Terminal::getQ)
                .filter(d -> !Double.isNaN(d))
                .reduce(0.0, Double::sum);

        assertEquals(0.0, b1Q, 1E-2);
        assertEquals(0.0, b2Q, 1E-2);
    }

    @Test
    void fourNodesAsymTestPerEqStoppingCriteria() {
        network = AsymmetricalLoadFlowTest.fourNodescreate();
        parameters
                .setUseReactiveLimits(false)
                .setDistributedSlack(false);
        OpenLoadFlowParameters.create(parameters)
                .setSlackBusSelectionMode(SlackBusSelectionMode.FIRST)
                .setAsymmetrical(true)
                .setNewtonRaphsonStoppingCriteriaType(NewtonRaphsonStoppingCriteriaType.PER_EQUATION_TYPE_CRITERIA);

        LoadFlowResult result = loadFlowRunner.run(network, parameters);
        assertTrue(result.isFullyConverged());
        Bus bus1 = network.getBusBreakerView().getBus("B1");
        Bus bus2 = network.getBusBreakerView().getBus("B2");
        Bus bus3 = network.getBusBreakerView().getBus("B3");
        Bus bus4 = network.getBusBreakerView().getBus("B4");
        assertVoltageEquals(100., bus1);
        assertAngleEquals(0, bus1);
        assertVoltageEquals(99.7971047825933, bus2); // balanced = 99.79736062173895
        assertVoltageEquals(99.45937102112217, bus3); // balanced = 99.54462759204546
        assertVoltageEquals(99.2070528211056, bus4); // balanced = 99.29252809145005
    }

    private static Stream<NewtonRaphsonStoppingCriteria> provideStoppingCriteria() {
        return Stream.of(new DefaultNewtonRaphsonStoppingCriteria(),
                new PerEquationTypeStoppingCriteria(1e-4, 0.1, 0.1, 1e-4, 1e-5, 1e-5, 1e-4));
    }

    @ParameterizedTest
    @MethodSource("provideStoppingCriteria")
    void testDivergedStateIsNotConverged(NewtonRaphsonStoppingCriteria criteria) {
        // a diverged state (NaN or infinite mismatches) fails no mismatch comparison, but must not be taken as converged
        LfNetwork lfNetwork = Networks.load(EurostagFactory.fix(EurostagTutorialExample1Factory.create()), new FirstSlackBusSelector()).getFirst();
        EquationSystem<AcVariableType, AcEquationType> equationSystem = new AcEquationSystemCreator(lfNetwork).create();
        double[] fx = new double[equationSystem.getIndex().getColumnCount()];
        assertTrue(criteria.test(fx, equationSystem).isStop());
        fx[0] = Double.NaN;
        assertFalse(criteria.test(fx, equationSystem).isStop());
        fx[0] = Double.POSITIVE_INFINITY;
        assertFalse(criteria.test(fx, equationSystem).isStop());
    }

    @ParameterizedTest
    @EnumSource(NewtonRaphsonStoppingCriteriaType.class)
    void testDivergedLoadFlowFails(NewtonRaphsonStoppingCriteriaType stoppingCriteriaType) throws IOException {
        // an unrealistic load makes mismatches infinite: the solver must fail at once, not converge or iterate up to the limit
        Network eurostag = EurostagTutorialExample1Factory.create();
        eurostag.getLoad("LOAD").setP0(1e80);
        ReportNode reportNode = ReportNode.newRootReportNode()
                .withResourceBundles(PowsyblOpenLoadFlowReportResourceBundle.BASE_NAME, PowsyblTestReportResourceBundle.TEST_BASE_NAME)
                .withMessageTemplate("testEsgTutoReport")
                .build();
        OpenLoadFlowParameters.create(parameters)
                .setNewtonRaphsonStoppingCriteriaType(stoppingCriteriaType);
        LoadFlowResult result = loadFlowRunner.run(eurostag, new LoadFlowRunParameters().setParameters(parameters).setReportNode(reportNode));
        assertEquals(LoadFlowResult.ComponentResult.Status.FAILED, result.getComponentResults().getFirst().getStatus());
        String expectedReport = """
                + Test ESG tutorial report
                   + Load flow on network 'sim1'
                      + Network CC0 SC0
                         + Network info
                            Network has 4 buses and 4 branches
                            Network balance: active generation=607 MW, active load=\
                100000000000000000000000000000000000000000000000000000000000000000000000000000000 MW, \
                reactive generation=0 MVar, reactive load=200 MVar
                            Angle reference bus: VLHV1_0
                            Slack bus: VLHV1_0
                         Voltage initialization with method Uniform Values
                         Newton-Raphson error: diverged, mismatch norm is Infinity
                         AC load flow completed with error (solverStatus=SOLVER_FAILED, outerloopStatus=STABLE)
                """;
        assertTxtReportEquals(expectedReport, reportNode);
    }
}
