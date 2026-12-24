/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.ac;

import com.powsybl.ieeecdf.converter.IeeeCdfNetworkFactory;
import com.powsybl.iidm.network.Bus;
import com.powsybl.iidm.network.Network;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.math.matrix.DenseMatrixFactory;
import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixFactory;
import com.powsybl.math.matrix.SparseMatrixFactory;
import com.powsybl.na.graph.dtree.DTreeGraphConnectivityFactory;
import com.powsybl.na.network.LfNetwork;
import com.powsybl.na.network.ReferenceBusSelectionMode;
import com.powsybl.na.network.impl.LfNetworkLoaderImpl;
import com.powsybl.na.test.networks.AcDcNetworkFactory;
import com.powsybl.na.test.networks.PhaseControlFactory;
import com.powsybl.na.test.networks.VoltageControlNetworkFactory;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.OpenLoadFlowProvider;
import com.powsybl.openloadflow.ac.solver.FastDecoupledFactory;
import com.powsybl.openloadflow.ac.solver.NewtonKrylovFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Check that load flow results do not depend on the {@code fixedJacobian} parameter, and that the Jacobian matrix
 * is built only once when it is activated.
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
class FixedJacobianTest {

    /**
     * Count the matrices that are created: with a uniform voltage initialization, only the Jacobian matrix is, each
     * time its structure changes.
     */
    private static final class CountingMatrixFactory implements MatrixFactory {

        private final MatrixFactory delegate;

        private int count = 0;

        private CountingMatrixFactory(MatrixFactory delegate) {
            this.delegate = delegate;
        }

        @Override
        public Matrix create(int rowCount, int columnCount, int estimatedValueCount) {
            count++;
            return delegate.create(rowCount, columnCount, estimatedValueCount);
        }
    }

    private record RunResult(LoadFlowResult.ComponentResult componentResult, Map<String, double[]> busStates, int matrixCount) {
    }

    private static RunResult run(Supplier<Network> networkSupplier, Consumer<LoadFlowParameters> parametersConfigurer,
                                 boolean fixedJacobian, MatrixFactory matrixFactory) {
        Network network = networkSupplier.get();
        LoadFlowParameters parameters = new LoadFlowParameters()
                .setUseReactiveLimits(true);
        OpenLoadFlowParameters.create(parameters);
        parametersConfigurer.accept(parameters);
        OpenLoadFlowParameters.get(parameters).setFixedJacobian(fixedJacobian);
        CountingMatrixFactory countingMatrixFactory = new CountingMatrixFactory(matrixFactory);
        LoadFlowResult result = new LoadFlow.Runner(new OpenLoadFlowProvider(countingMatrixFactory)).run(network, parameters);
        Map<String, double[]> busStates = new TreeMap<>();
        for (Bus bus : network.getBusBreakerView().getBuses()) {
            busStates.put(bus.getId(), new double[] {bus.getV(), bus.getAngle()});
        }
        return new RunResult(result.getComponentResults().get(0), busStates, countingMatrixFactory.count);
    }

    private static OpenLoadFlowParameters ext(LoadFlowParameters parameters) {
        return OpenLoadFlowParameters.get(parameters);
    }

    static Stream<Arguments> provideCases() {
        return Stream.of(
            Arguments.of("IEEE 14", (Supplier<Network>) IeeeCdfNetworkFactory::create14,
                         (Consumer<LoadFlowParameters>) parameters -> { }, false),
            Arguments.of("IEEE 118", (Supplier<Network>) IeeeCdfNetworkFactory::create118,
                         (Consumer<LoadFlowParameters>) parameters -> { }, true),
            Arguments.of("IEEE 300", (Supplier<Network>) IeeeCdfNetworkFactory::create300,
                         (Consumer<LoadFlowParameters>) parameters -> { }, true),
            Arguments.of("IEEE 118 with 3 slack buses", (Supplier<Network>) IeeeCdfNetworkFactory::create118,
                         (Consumer<LoadFlowParameters>) parameters -> ext(parameters).setMaxSlackBusCount(3), true),
            Arguments.of("IEEE 118 with a reference bus which is not the slack bus", (Supplier<Network>) IeeeCdfNetworkFactory::create118,
                         (Consumer<LoadFlowParameters>) parameters -> ext(parameters).setReferenceBusSelectionMode(ReferenceBusSelectionMode.GENERATOR_REFERENCE_PRIORITY), true),
            Arguments.of("Generator shared remote voltage control", (Supplier<Network>) VoltageControlNetworkFactory::createWithGeneratorRemoteControl,
                         (Consumer<LoadFlowParameters>) parameters -> ext(parameters).setVoltageRemoteControl(true), false),
            Arguments.of("Transformer shared voltage control", (Supplier<Network>) VoltageControlNetworkFactory::createWithTransformerSharedRemoteControl,
                         (Consumer<LoadFlowParameters>) parameters -> {
                             parameters.setTransformerVoltageControlOn(true);
                             ext(parameters).setTransformerVoltageControlMode(OpenLoadFlowParameters.TransformerVoltageControlMode.WITH_GENERATOR_VOLTAGE_CONTROL);
                         }, true),
            Arguments.of("Transformer shared voltage control after generator voltage control", (Supplier<Network>) VoltageControlNetworkFactory::createWithTransformerSharedRemoteControl,
                         (Consumer<LoadFlowParameters>) parameters -> {
                             parameters.setTransformerVoltageControlOn(true);
                             ext(parameters).setTransformerVoltageControlMode(OpenLoadFlowParameters.TransformerVoltageControlMode.AFTER_GENERATOR_VOLTAGE_CONTROL);
                         }, true),
            Arguments.of("Shunt shared voltage control", (Supplier<Network>) VoltageControlNetworkFactory::createWithShuntSharedRemoteControl,
                         (Consumer<LoadFlowParameters>) parameters -> {
                             parameters.setShuntCompensatorVoltageControlOn(true);
                             ext(parameters).setShuntVoltageControlMode(OpenLoadFlowParameters.ShuntVoltageControlMode.WITH_GENERATOR_VOLTAGE_CONTROL);
                         }, true),
            Arguments.of("Shunt and generator voltage controls on the same bus", (Supplier<Network>) VoltageControlNetworkFactory::createWithShuntAndGeneratorVoltageControl,
                         (Consumer<LoadFlowParameters>) parameters -> {
                             parameters.setShuntCompensatorVoltageControlOn(true);
                             ext(parameters).setShuntVoltageControlMode(OpenLoadFlowParameters.ShuntVoltageControlMode.WITH_GENERATOR_VOLTAGE_CONTROL)
                                     .setVoltageRemoteControl(true);
                         }, false),
            Arguments.of("Phase control", (Supplier<Network>) FixedJacobianTest::createNetworkWithPhaseControl,
                         (Consumer<LoadFlowParameters>) parameters -> {
                             parameters.setPhaseShifterRegulationOn(true);
                             ext(parameters).setPhaseShifterControlMode(OpenLoadFlowParameters.PhaseShifterControlMode.CONTINUOUS_WITH_DISCRETISATION);
                         }, true));
    }

    private static Network createNetworkWithPhaseControl() {
        Network network = PhaseControlFactory.createNetworkWithT2wt();
        network.getTwoWindingsTransformer("PS1").getPhaseTapChanger()
                .setRegulationMode(com.powsybl.iidm.network.PhaseTapChanger.RegulationMode.ACTIVE_POWER_CONTROL)
                .setTargetDeadband(1)
                .setRegulating(true)
                .setTapPosition(1)
                .setRegulationTerminal(network.getTwoWindingsTransformer("PS1").getTerminal1())
                .setRegulationValue(83);
        return network;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("provideCases")
    void test(String name, Supplier<Network> networkSupplier, Consumer<LoadFlowParameters> parametersConfigurer, boolean switched) {
        for (MatrixFactory matrixFactory : new MatrixFactory[] {new DenseMatrixFactory(), new SparseMatrixFactory()}) {
            RunResult classical = run(networkSupplier, parametersConfigurer, false, matrixFactory);
            RunResult fixed = run(networkSupplier, parametersConfigurer, true, matrixFactory);
            compare(classical, fixed);
            // Jacobian matrix is built only once, whatever the number of equations that are switched
            assertEquals(1, fixed.matrixCount);
            assertEquals(switched, classical.matrixCount > 1);
        }
    }

    private static void compare(RunResult classical, RunResult fixed) {
        assertEquals(LoadFlowResult.ComponentResult.Status.CONVERGED, classical.componentResult.getStatus());
        assertEquals(classical.componentResult.getStatus(), fixed.componentResult.getStatus());
        assertEquals(classical.componentResult.getIterationCount(), fixed.componentResult.getIterationCount());
        assertEquals(classical.busStates.keySet(), fixed.busStates.keySet());
        for (var e : classical.busStates.entrySet()) {
            assertArrayEquals(e.getValue(), fixed.busStates.get(e.getKey()), 1e-6, e.getKey());
        }
    }

    @Test
    void testNewtonKrylov() {
        Consumer<LoadFlowParameters> parametersConfigurer = parameters -> ext(parameters).setAcSolverType(NewtonKrylovFactory.NAME);
        RunResult classical = run(IeeeCdfNetworkFactory::create118, parametersConfigurer, false, new SparseMatrixFactory());
        RunResult fixed = run(IeeeCdfNetworkFactory::create118, parametersConfigurer, true, new SparseMatrixFactory());
        compare(classical, fixed);
    }

    private static boolean hasFixedIndex(Network network, LoadFlowParameters parameters) {
        OpenLoadFlowParameters parametersExt = OpenLoadFlowParameters.get(parameters);
        AcLoadFlowParameters acParameters = OpenLoadFlowParameters.createAcParameters(network, parameters, parametersExt,
                new DenseMatrixFactory(), new DTreeGraphConnectivityFactory<>());
        LfNetwork lfNetwork = LfNetwork.load(network, new LfNetworkLoaderImpl(), acParameters.getNetworkParameters()).get(0);
        try (AcLoadFlowContext context = new AcLoadFlowContext(lfNetwork, acParameters)) {
            return context.getEquationSystem().hasFixedIndex();
        }
    }

    @Test
    void testParameter() {
        LoadFlowParameters parameters = new LoadFlowParameters();
        OpenLoadFlowParameters parametersExt = OpenLoadFlowParameters.create(parameters);
        assertFalse(parametersExt.isFixedJacobian());
        assertFalse(hasFixedIndex(IeeeCdfNetworkFactory.create14(), parameters));

        parametersExt.setFixedJacobian(true);
        assertTrue(hasFixedIndex(IeeeCdfNetworkFactory.create14(), parameters));
        assertTrue(OpenLoadFlowParameters.clone(parametersExt).isFixedJacobian());
        LoadFlowParameters otherParameters = new LoadFlowParameters();
        OpenLoadFlowParameters otherParametersExt = OpenLoadFlowParameters.create(otherParameters);
        assertFalse(OpenLoadFlowParameters.equals(parameters, otherParameters));
        otherParametersExt.setFixedJacobian(true);
        assertTrue(OpenLoadFlowParameters.equals(parameters, otherParameters));
        assertEquals("true", parametersExt.toMap().get(OpenLoadFlowParameters.FIXED_JACOBIAN_PARAM_NAME).toString());
        assertTrue(new OpenLoadFlowParameters().update(Map.of(OpenLoadFlowParameters.FIXED_JACOBIAN_PARAM_NAME, "true")).isFixedJacobian());
    }

    @Test
    void testNotSupported() {
        // a classical Jacobian matrix is used when a fixed one is not supported
        LoadFlowParameters parameters = new LoadFlowParameters();
        OpenLoadFlowParameters.create(parameters)
                .setFixedJacobian(true)
                .setAcSolverType(FastDecoupledFactory.NAME);
        parameters.setHvdcAcEmulation(false);
        assertFalse(hasFixedIndex(IeeeCdfNetworkFactory.create14(), parameters));

        parameters = new LoadFlowParameters();
        OpenLoadFlowParameters.create(parameters)
                .setFixedJacobian(true)
                .setAsymmetrical(true);
        assertFalse(hasFixedIndex(IeeeCdfNetworkFactory.create14(), parameters));

        parameters = new LoadFlowParameters();
        OpenLoadFlowParameters.create(parameters)
                .setFixedJacobian(true)
                .setAcDcNetwork(true);
        assertFalse(hasFixedIndex(AcDcNetworkFactory.createAcDcNetwork1(), parameters));
    }
}
