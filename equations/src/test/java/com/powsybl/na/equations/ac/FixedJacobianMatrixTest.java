/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac;

import com.powsybl.commons.PowsyblException;
import com.powsybl.iidm.network.Generator;
import com.powsybl.iidm.network.Line;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.TwoSides;
import com.powsybl.iidm.network.regulation.RegulationMode;
import com.powsybl.iidm.network.test.EurostagTutorialExample1Factory;
import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.math.matrix.DenseMatrixFactory;
import com.powsybl.math.matrix.Matrix;
import com.powsybl.math.matrix.MatrixFactory;
import com.powsybl.math.matrix.SparseMatrixFactory;
import com.powsybl.na.equations.Equation;
import com.powsybl.na.equations.EquationSystem;
import com.powsybl.na.equations.FixedEquationSystemIndex;
import com.powsybl.na.equations.JacobianMatrix;
import com.powsybl.na.equations.Variable;
import com.powsybl.na.equations.ac.vector.AcVectorizedEquationSystemCreator;
import com.powsybl.na.network.*;
import com.powsybl.na.network.impl.LfNetworkLoaderImpl;
import com.powsybl.na.network.util.UniformValueVoltageInitializer;
import com.powsybl.na.test.networks.FourBusNetworkFactory;
import com.powsybl.na.test.networks.VoltageControlNetworkFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Check that an equation system with a fixed index gives the same linear systems as a classical one, whatever the
 * equations that are active, without changing the structure of its Jacobian matrix.
 *
 * <p>Each scenario is played on two identical networks, one with a classical equation system and one with a fixed
 * one. After each step, the same right hand side (indexed by equation) is solved with both Jacobian matrices and the
 * solutions (indexed by variable) are compared.</p>
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
class FixedJacobianMatrixTest {

    private static final class Context implements AutoCloseable {

        private final LfNetwork network;

        private final EquationSystem<AcVariableType, AcEquationType> equationSystem;

        private final JacobianMatrix<AcVariableType, AcEquationType> jacobianMatrix;

        private Context(LfNetwork network, boolean fixedJacobian, boolean vectorized, MatrixFactory matrixFactory) {
            this.network = network;
            var creationParameters = new AcEquationSystemCreationParameters(false, fixedJacobian);
            equationSystem = vectorized ? new AcVectorizedEquationSystemCreator(network, creationParameters).create()
                                        : new AcEquationSystemCreator(network, creationParameters).create();
            assertEquals(fixedJacobian, equationSystem.hasFixedIndex());
            jacobianMatrix = new JacobianMatrix<>(equationSystem, matrixFactory);
            AcStateVectorUtil.initStateVector(network, equationSystem, new UniformValueVoltageInitializer());
        }

        private static String getKey(Enum<?> type, int elementNum) {
            return type + "/" + elementNum;
        }

        /**
         * Solve a linear system with a right hand side that only depends on the type and on the element of the
         * equations, and get the solution by variable.
         */
        private Map<String, Double> solve() {
            AcStateVectorUtil.initStateVector(network, equationSystem, new UniformValueVoltageInitializer());
            var index = equationSystem.getIndex();
            double[] b = new double[index.getColumnCount()];
            int equationCount = 0;
            for (int column = 0; column < b.length; column++) {
                Equation<AcVariableType, AcEquationType> equation = index.getEquationAtColumn(column);
                if (equation != null) {
                    assertTrue(equation.isActive());
                    assertEquals(column, equation.getColumn());
                    b[column] = 1 + ((equation.getType().ordinal() * 31 + equation.getElementNum()) % 7) * 0.1;
                    equationCount++;
                }
            }
            assertEquals(index.getEquationToSolveCount(), equationCount);
            jacobianMatrix.solveTransposed(b);
            Map<String, Double> solution = new TreeMap<>();
            for (Variable<AcVariableType> variable : index.getSortedVariablesToFind()) {
                solution.put(getKey(variable.getType(), variable.getElementNum()), b[variable.getRow()]);
            }
            assertEquals(index.getEquationToSolveCount(), solution.size());
            return solution;
        }

        /**
         * Get the non-zero elements of the Jacobian matrix, by equation and by variable.
         */
        private Map<String, Double> getMatrixElements() {
            // size of the state vector depends on active variables with a classical index
            AcStateVectorUtil.initStateVector(network, equationSystem, new UniformValueVoltageInitializer());
            var index = equationSystem.getIndex();
            DenseMatrix matrix = jacobianMatrix.getMatrix().toDense();
            Map<String, Double> elements = new TreeMap<>();
            for (int column = 0; column < index.getColumnCount(); column++) {
                Equation<AcVariableType, AcEquationType> equation = index.getEquationAtColumn(column);
                if (equation != null) {
                    for (Variable<AcVariableType> variable : index.getSortedVariablesToFind()) {
                        double value = matrix.get(variable.getRow(), column);
                        if (value != 0) {
                            elements.put(getKey(equation.getType(), equation.getElementNum()) + " / " + getKey(variable.getType(), variable.getElementNum()), value);
                        }
                    }
                }
            }
            return elements;
        }

        @Override
        public void close() {
            jacobianMatrix.close();
        }
    }

    private int emptyColumnCount;

    private int multiColumnEquationCount;

    @SuppressWarnings("unchecked")
    private static FixedEquationSystemIndex<AcVariableType, AcEquationType> getFixedIndex(Context context) {
        return (FixedEquationSystemIndex<AcVariableType, AcEquationType>) context.equationSystem.getIndex();
    }

    private void compare(Context classical, Context fixed, Matrix fixedMatrix) {
        Map<String, Double> expectedElements = classical.getMatrixElements();
        Map<String, Double> elements = fixed.getMatrixElements();
        assertEquals(expectedElements.keySet(), elements.keySet());
        for (var e : expectedElements.entrySet()) {
            assertEquals(e.getValue(), elements.get(e.getKey()), 1e-12, e.getKey());
        }
        Map<String, Double> expectedSolution = classical.solve();
        Map<String, Double> solution = fixed.solve();
        assertEquals(expectedSolution.keySet(), solution.keySet());
        for (var e : expectedSolution.entrySet()) {
            assertEquals(e.getValue(), solution.get(e.getKey()), 1e-9, e.getKey());
        }
        // structure of the matrix has not changed
        assertSame(fixedMatrix, fixed.jacobianMatrix.getMatrix());
        var fixedIndex = getFixedIndex(fixed);
        fixedIndex.checkConsistency();
        assertEquals(fixedIndex.getRowCount(), fixedIndex.getColumnCount());
        assertEquals(classical.equationSystem.getIndex().getColumnCount(), fixedIndex.getEquationToSolveCount());
        assertEquals(fixedIndex.getColumnCount() - fixedIndex.getEquationToSolveCount(), fixedIndex.getEmptyColumns().length);
        emptyColumnCount = Math.max(emptyColumnCount, fixedIndex.getEmptyColumns().length);
    }

    /**
     * Play the same steps on a classical and on a fixed equation system and compare them after each step.
     */
    private void test(Supplier<LfNetwork> networkSupplier, List<Consumer<LfNetwork>> steps) {
        emptyColumnCount = 0;
        multiColumnEquationCount = 0;
        for (boolean vectorized : List.of(false, true)) {
            for (MatrixFactory matrixFactory : List.of(new DenseMatrixFactory(), new SparseMatrixFactory())) {
                try (Context classical = new Context(networkSupplier.get(), false, vectorized, matrixFactory);
                     Context fixed = new Context(networkSupplier.get(), true, vectorized, matrixFactory)) {
                    Matrix fixedMatrix = fixed.jacobianMatrix.getMatrix();
                    compare(classical, fixed, fixedMatrix);
                    for (Consumer<LfNetwork> step : steps) {
                        step.accept(classical.network);
                        step.accept(fixed.network);
                        compare(classical, fixed, fixedMatrix);
                    }
                    multiColumnEquationCount = getFixedIndex(fixed).getMultiColumnEquations().size();
                }
            }
        }
    }

    private static Supplier<LfNetwork> loader(Supplier<Network> networkSupplier, Consumer<LfNetworkParameters> parametersConfigurer) {
        return () -> {
            LfNetworkParameters parameters = new LfNetworkParameters()
                    .setSlackBusSelector(new FirstSlackBusSelector());
            parametersConfigurer.accept(parameters);
            return LfNetwork.load(networkSupplier.get(), new LfNetworkLoaderImpl(), parameters).get(0);
        };
    }

    /**
     * Generator voltage control of a bus is lost (or recovered), as when its generators are lost by a contingency.
     */
    private static Consumer<LfNetwork> disableGeneratorVoltageControl(String busId, boolean disabled) {
        return network -> {
            LfBus bus = network.getBusById(busId);
            bus.getGeneratorVoltageControl().orElseThrow().setDisabled(disabled);
            bus.setGeneratorVoltageControlEnabledAndRecomputeTargetQ(!disabled);
        };
    }

    private static Consumer<LfNetwork> switchPvPq(String busId, boolean pv) {
        return network -> network.getBusById(busId).setGeneratorVoltageControlEnabledAndRecomputeTargetQ(pv);
    }

    @Test
    void testLocalVoltageControl() {
        test(loader(EurostagTutorialExample1Factory::create, parameters -> { }),
             List.of(switchPvPq("VLGEN_0", false),
                     switchPvPq("VLGEN_0", true)));
        assertEquals(0, emptyColumnCount);
        assertEquals(0, multiColumnEquationCount);
    }

    @Test
    void testGeneratorSharedRemoteVoltageControl() {
        // g1, g2 and g3, respectively connected to vl1_0, vl2_0 and vl3_0, are controlling voltage of vl4_0
        test(loader(VoltageControlNetworkFactory::createWithGeneratorRemoteControl, parameters -> parameters.setGeneratorVoltageRemoteControl(true)),
             List.of(switchPvPq("vl1_0", false),
                     switchPvPq("vl3_0", false),
                     switchPvPq("vl2_0", false), // voltage is not controlled anymore
                     switchPvPq("vl3_0", true),
                     switchPvPq("vl1_0", true),
                     switchPvPq("vl2_0", true)));
        assertEquals(0, emptyColumnCount);
        // voltage target of the controlled bus is paired with voltage magnitude and with total reactive power
        assertEquals(1, multiColumnEquationCount);
    }

    private static <T extends LfElement> List<T> getControllerElements(LfNetwork network, java.util.function.Function<LfBus, java.util.Optional<? extends VoltageControl<T>>> getter) {
        return network.getBuses().stream()
                .flatMap(bus -> getter.apply(bus).stream())
                .findFirst().orElseThrow()
                .getMergedControllerElements();
    }

    private static Consumer<LfNetwork> switchTransformer(int controllerNum, boolean enabled) {
        return network -> getControllerElements(network, LfBus::getTransformerVoltageControl).get(controllerNum).setVoltageControlEnabled(enabled);
    }

    private static Consumer<LfNetwork> switchShunt(int controllerNum, boolean enabled) {
        return network -> getControllerElements(network, LfBus::getShuntVoltageControl).get(controllerNum).setVoltageControlEnabled(enabled);
    }

    @Test
    void testTransformerSharedVoltageControl() {
        test(loader(VoltageControlNetworkFactory::createWithTransformerSharedRemoteControl, parameters -> parameters.setTransformerVoltageControl(true)),
             List.of(switchTransformer(0, true),
                     switchTransformer(1, true),
                     switchTransformer(0, false),
                     switchTransformer(1, false),
                     switchTransformer(1, true)));
        assertEquals(1, multiColumnEquationCount);
    }

    @Test
    void testShuntSharedVoltageControl() {
        test(loader(VoltageControlNetworkFactory::createWithShuntSharedRemoteControl, parameters -> parameters.setShuntVoltageControl(true)),
             List.of(switchShunt(0, true),
                     switchShunt(1, true),
                     switchShunt(0, false),
                     switchShunt(1, false),
                     switchShunt(1, true)));
        assertEquals(1, multiColumnEquationCount);
    }

    private static Network createWithGeneratorSharedReactivePowerControl() {
        // g1 and g4 are both controlling reactive power of line l34
        // and g2 is controlling voltage
        Network network = FourBusNetworkFactory.create();
        Line l34 = network.getLine("l34");
        for (String generatorId : List.of("g1", "g4")) {
            Generator g = network.getGenerator(generatorId);
            g.setLocalTargetQ(0).getVoltageRegulation().setRegulating(false);
            g.newVoltageRegulation()
                    .withMode(RegulationMode.REACTIVE_POWER)
                    .withTargetValue(1.0)
                    .withTerminal(l34.getTerminal(TwoSides.TWO))
                    .build();
        }
        return network;
    }

    private static Consumer<LfNetwork> switchReactivePowerControl(int controllerNum, boolean enabled) {
        return network -> network.getBranchById("l34").getGeneratorReactivePowerControl().orElseThrow()
                .getControllerBuses().get(controllerNum).setGeneratorReactivePowerControlEnabled(enabled);
    }

    @Test
    void testGeneratorSharedReactivePowerControl() {
        test(loader(FixedJacobianMatrixTest::createWithGeneratorSharedReactivePowerControl, parameters -> parameters.setGeneratorReactivePowerRemoteControl(true)),
             List.of(switchReactivePowerControl(0, true),
                     switchReactivePowerControl(1, true),
                     switchReactivePowerControl(0, false),
                     switchReactivePowerControl(1, false), // reactive power is not controlled anymore
                     switchReactivePowerControl(0, true)));
    }

    private static Consumer<LfNetwork> disableBranch(String branchId, boolean disabled) {
        return network -> network.getBranchById(branchId).setDisabled(disabled);
    }

    private static Consumer<LfNetwork> disableBus(String busId, boolean disabled) {
        return network -> network.getBusById(busId).setDisabled(disabled);
    }

    @Test
    void testDisabledElements() {
        // b1 - b2 - b3 - b4 - b1 is a loop, b1 - b3 is a diagonal
        test(loader(FourBusNetworkFactory::create, parameters -> { }),
             List.of(disableBranch("l13", true),
                     disableBranch("l13", false),
                     // b4 is lost with its branches
                     disableBranch("l34", true).andThen(disableBranch("l14", true)).andThen(disableBus("b4_vl_0", true)),
                     disableBus("b4_vl_0", false).andThen(disableBranch("l14", false)).andThen(disableBranch("l34", false))));
        // angle and voltage magnitude of the lost bus are replaced by identity elements
        assertEquals(2, emptyColumnCount);
    }

    @Test
    void testReferenceBusWhichIsNotASlackBus() {
        // slack bus is a load bus and reference bus is a generator bus
        test(loader(FourBusNetworkFactory::create, parameters -> parameters.setSlackBusSelector(new NameSlackBusSelector("b3_vl_0"))
                                                                           .setReferenceBusSelector(new ReferenceBusGeneratorPrioritySelector())),
             List.of(switchPvPq("b4_vl_0", false),
                     switchPvPq("b4_vl_0", true)));
        // angle target of the reference bus is paired with the angle of the reference bus and with the one of the
        // slack bus
        assertEquals(1, multiColumnEquationCount);
    }

    @Test
    void testVoltageHeldByDifferentKindsOfEquipment() {
        // voltage of b3 is controlled by generator g3 and, when it is lost, by a shunt compensator
        Supplier<LfNetwork> networkSupplier = loader(VoltageControlNetworkFactory::createWithShuntAndGeneratorVoltageControl,
            parameters -> parameters.setShuntVoltageControl(true).setGeneratorVoltageRemoteControl(true));
        test(networkSupplier,
             List.of(switchShunt(0, true),
                     switchPvPq("b3_vl_0", false), // voltage is not controlled anymore
                     switchPvPq("b3_vl_0", true),
                     disableGeneratorVoltageControl("b3_vl_0", true), // voltage is controlled by the shunt compensator
                     disableGeneratorVoltageControl("b3_vl_0", false)));
        assertTrue(multiColumnEquationCount >= 1);

        // column of the voltage target changes with the equipment that is holding the voltage
        LfNetwork network = networkSupplier.get();
        EquationSystem<AcVariableType, AcEquationType> equationSystem = new AcEquationSystemCreator(network, new AcEquationSystemCreationParameters(false, true)).create();
        LfBus b3 = network.getBusById("b3_vl_0");
        Equation<AcVariableType, AcEquationType> vEq = equationSystem.getEquation(b3.getNum(), AcEquationType.BUS_TARGET_V).orElseThrow();
        var index = equationSystem.getIndex();
        index.getColumnCount();
        assertTrue(vEq.isActive());
        assertEquals(equationSystem.getVariable(b3.getNum(), AcVariableType.BUS_V).getRow(), vEq.getColumn());
        switchShunt(0, true).accept(network);
        disableGeneratorVoltageControl("b3_vl_0", true).accept(network);
        index.getColumnCount();
        assertTrue(vEq.isActive());
        assertEquals(equationSystem.getVariable(b3.getNum(), AcVariableType.BUS_COMMON_SHUNT_B).getRow(), vEq.getColumn());
        assertSame(vEq, index.getEquationAtColumn(vEq.getColumn()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testInconsistency(boolean vectorized) {
        LfNetwork network = loader(EurostagTutorialExample1Factory::create, parameters -> { }).get();
        try (Context fixed = new Context(network, true, vectorized, new DenseMatrixFactory())) {
            var fixedIndex = getFixedIndex(fixed);
            fixedIndex.checkConsistency();
            LfBus bus = network.getBusById("VLLOAD_0");
            // voltage target is activated without deactivating reactive power balance
            fixed.equationSystem.getEquation(bus.getNum(), AcEquationType.BUS_TARGET_V).orElseThrow().setActive(true);
            PowsyblException e = assertThrows(PowsyblException.class, fixedIndex::checkConsistency);
            assertTrue(e.getMessage().startsWith("Equation system cannot be solved with a fixed index: Equations "), e.getMessage());
            assertThrows(PowsyblException.class, fixed.jacobianMatrix::getMatrix);

            // a variable without any equation
            fixed.equationSystem.getEquation(bus.getNum(), AcEquationType.BUS_TARGET_V).orElseThrow().setActive(false);
            fixed.equationSystem.getEquation(bus.getNum(), AcEquationType.BUS_TARGET_Q).orElseThrow().setActive(false);
            e = assertThrows(PowsyblException.class, fixedIndex::checkConsistency);
            assertTrue(e.getMessage().contains("is not paired with any active equation"), e.getMessage());

            fixed.equationSystem.getEquation(bus.getNum(), AcEquationType.BUS_TARGET_Q).orElseThrow().setActive(true);
            fixedIndex.checkConsistency();

            assertThrows(PowsyblException.class, () -> fixedIndex.updateWithSeparation(type -> true, type -> true));
        }
    }

    @Test
    void testCreationParameters() {
        assertFalse(new AcEquationSystemCreationParameters().isFixedJacobian());
        assertEquals("AcEquationSystemCreationParameters(forceA1Var=false, fixedJacobian=true)",
                     new AcEquationSystemCreationParameters(false, true).toString());
    }
}
