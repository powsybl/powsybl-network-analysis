/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.sensi;

import com.powsybl.action.Action;
import com.powsybl.action.GeneratorActionBuilder;
import com.powsybl.action.TerminalsConnectionAction;
import com.powsybl.contingency.BranchContingency;
import com.powsybl.contingency.BusContingency;
import com.powsybl.contingency.Contingency;
import com.powsybl.contingency.ContingencyContext;
import com.powsybl.contingency.LoadContingency;
import com.powsybl.contingency.strategy.OperatorStrategy;
import com.powsybl.contingency.strategy.condition.TrueCondition;
import com.powsybl.iidm.network.Line;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.TwoSides;
import com.powsybl.loadflow.LoadFlowParameters.ComponentMode;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.na.test.CommonTestConfig;
import com.powsybl.na.test.LoadFlowAssert;
import com.powsybl.na.test.networks.ConnectedComponentNetworkFactory;
import com.powsybl.na.test.networks.FourBusNetworkFactory;
import com.powsybl.na.test.networks.HvdcNetworkFactory;
import com.powsybl.openloadflow.NetworkCache;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.sensitivity.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Multi components sensitivity analysis test in AC and DC
 * @author Bertrand Rix {@literal <bertrand.rix at artelys.com>}
 */
class MultiComponentsSensitivityAnalysisTest extends AbstractSensitivityAnalysisTest {

    private static final List<String> MAIN_LINES = List.of("l12", "l13", "l23", "l17", "l37");
    private static final List<String> SECOND_LINES = List.of("l45", "l46", "l56");
    private static final List<String> ALL_LINES = Stream.concat(MAIN_LINES.stream(), SECOND_LINES.stream()).toList();

    private static final LoadFlowResult.ComponentResult.Status CONVERGED = LoadFlowResult.ComponentResult.Status.CONVERGED;
    private static final LoadFlowResult.ComponentResult.Status NO_CALCULATION = LoadFlowResult.ComponentResult.Status.NO_CALCULATION;
    private static final LoadFlowResult.ComponentResult.Status FAILED = LoadFlowResult.ComponentResult.Status.FAILED;
    private static final LoadFlowResult.ComponentResult.Status MAX_ITERATION_REACHED = LoadFlowResult.ComponentResult.Status.MAX_ITERATION_REACHED;

    MultiComponentsSensitivityAnalysisTest(CommonTestConfig commonTestConfig) {
        super(commonTestConfig);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------------------

    private static SensitivityAnalysisParameters createParameters(boolean dc, ComponentMode componentMode) {
        SensitivityAnalysisParameters parameters = createParameters(dc);
        parameters.getLoadFlowParameters().setComponentMode(componentMode);
        return parameters;
    }

    private static List<SensitivityFactor> createFactors(List<String> variableIds, List<String> functionIds) {
        return variableIds.stream()
                .flatMap(variableId -> functionIds.stream().map(functionId -> createBranchFlowPerInjectionIncrease(functionId, variableId)))
                .toList();
    }

    private SensitivityAnalysisResult run(Network network, List<SensitivityFactor> factors, SensitivityAnalysisParameters parameters,
                                          List<Contingency> contingencies) {
        return run(network, factors, parameters, contingencies, Collections.emptyList(), Collections.emptyList());
    }

    private SensitivityAnalysisResult run(Network network, List<SensitivityFactor> factors, SensitivityAnalysisParameters parameters,
                                          List<Contingency> contingencies, List<OperatorStrategy> operatorStrategies, List<Action> actions) {
        return sensiRunner.run(network, factors, new SensitivityAnalysisRunParameters()
                .setParameters(parameters)
                .setContingencies(contingencies)
                .setOperatorStrategies(operatorStrategies)
                .setActions(actions));
    }

    private void assertStatusEqual(SensitivityStateStatus.ComponentStatus resultStatus, int numCC, int numSC, LoadFlowResult.ComponentResult.Status status) {
        assertEquals(numCC, resultStatus.connectedComponentNum());
        assertEquals(numSC, resultStatus.synchronousComponentNum());
        assertEquals(status, resultStatus.status());
    }

    private static SensitivityState stateOf(SensitivityAnalysisResult result, SensitivityValue value) {
        String contingencyId = value.getContingencyIndex() < 0 ? null : result.getContingencyIds().get(value.getContingencyIndex());
        String operatorStrategyId = value.getOperatorStrategyIndex() < 0 ? null : result.getOperatorStrategyIds().get(value.getOperatorStrategyIndex());
        return new SensitivityState(contingencyId, operatorStrategyId);
    }

    /**
     * Checks that every value of the expected result is found, with the same sensitivity and function reference, in
     * the actual result.
     */
    private static void assertContainsSameValues(SensitivityAnalysisResult expected, SensitivityAnalysisResult actual) {
        assertContainsSameValues(expected, actual, UnaryOperator.identity(), functionId -> true);
    }

    private static void assertContainsSameValues(SensitivityAnalysisResult expected, SensitivityAnalysisResult actual,
                                                 Predicate<String> functionIdFilter) {
        assertContainsSameValues(expected, actual, UnaryOperator.identity(), functionIdFilter);
    }

    /**
     * Same as {@link #assertContainsSameValues(SensitivityAnalysisResult, SensitivityAnalysisResult)}, a value of the
     * expected result in a state being compared to the value of the actual result in the mapped state.
     */
    private static void assertContainsSameValues(SensitivityAnalysisResult expected, SensitivityAnalysisResult actual,
                                                 UnaryOperator<SensitivityState> stateMapper, Predicate<String> functionIdFilter) {
        Map<String, SensitivityValue> actualValues = indexValues(actual);
        int checked = 0;
        for (SensitivityValue value : expected.getValues()) {
            SensitivityFactor factor = expected.getFactors().get(value.getFactorIndex());
            if (!functionIdFilter.test(factor.getFunctionId())) {
                continue;
            }
            SensitivityState actualState = stateMapper.apply(stateOf(expected, value));
            String message = "factor " + factor.getVariableId() + " -> " + factor.getFunctionId() + " in " + actualState;
            SensitivityValue actualValue = actualValues.get(key(factor, actualState));
            assertNotNull(actualValue, "missing value for " + message);
            assertEquals(value.getValue(), actualValue.getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE, "sensitivity of " + message);
            assertEquals(value.getFunctionReference(), actualValue.getFunctionReference(), LoadFlowAssert.DELTA_POWER, "function reference of " + message);
            checked++;
        }
        assertTrue(checked > 0, "no value compared");
    }

    private static String key(SensitivityFactor factor, SensitivityState state) {
        return factor.getFunctionType() + "/" + factor.getFunctionId() + "/" + factor.getVariableType() + "/" + factor.getVariableId()
                + "/" + factor.isVariableSet() + "@" + state.contingencyId() + "/" + state.operatorStrategyId();
    }

    private static Map<String, SensitivityValue> indexValues(SensitivityAnalysisResult result) {
        Map<String, SensitivityValue> values = new HashMap<>();
        for (SensitivityValue value : result.getValues()) {
            values.put(key(result.getFactors().get(value.getFactorIndex()), stateOf(result, value)), value);
        }
        return values;
    }

    /**
     * The value of the injection to branch active power factor, unambiguous even when several factors share a function.
     */
    private static SensitivityValue valueOf(SensitivityAnalysisResult result, SensitivityState state, String variableId, String functionId) {
        SensitivityValue value = indexValues(result).get(key(createBranchFlowPerInjectionIncrease(functionId, variableId), state));
        assertNotNull(value, "missing value for factor " + variableId + " -> " + functionId + " in " + state);
        return value;
    }

    /**
     * Checks that in the given state, the values of the factors on the given functions are the pre-contingency ones:
     * the state has no impact on the component of these functions.
     */
    private static void assertSameValuesAsPreContingency(SensitivityAnalysisResult result, SensitivityState state, List<String> functionIds) {
        Map<String, SensitivityValue> values = indexValues(result);
        int checked = 0;
        for (SensitivityValue preContingencyValue : result.getValues()) {
            SensitivityFactor factor = result.getFactors().get(preContingencyValue.getFactorIndex());
            if (!stateOf(result, preContingencyValue).equals(SensitivityState.PRE_CONTINGENCY) || !functionIds.contains(factor.getFunctionId())) {
                continue;
            }
            String message = "factor " + factor.getVariableId() + " -> " + factor.getFunctionId() + " in " + state;
            SensitivityValue value = values.get(key(factor, state));
            assertNotNull(value, "missing value for " + message);
            assertEquals(preContingencyValue.getValue(), value.getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE, "sensitivity of " + message);
            assertEquals(preContingencyValue.getFunctionReference(), value.getFunctionReference(), LoadFlowAssert.DELTA_POWER, "function reference of " + message);
            checked++;
        }
        assertTrue(checked > 0, "no value compared");
    }

    /**
     * Checks that each factor has at most one value per state.
     */
    private static void assertAtMostOneValuePerFactorAndState(SensitivityAnalysisResult result) {
        Set<String> keys = new HashSet<>();
        for (SensitivityValue value : result.getValues()) {
            String key = value.getFactorIndex() + "/" + value.getContingencyIndex() + "/" + value.getOperatorStrategyIndex();
            assertTrue(keys.add(key), "duplicated value " + key);
        }
    }

    private static void assertNaN(SensitivityValue value) {
        assertTrue(Double.isNaN(value.getValue()));
        assertTrue(Double.isNaN(value.getFunctionReference()));
    }

    private static boolean hasValue(SensitivityAnalysisResult result, SensitivityState state, String functionId) {
        return result.getValues().stream()
                .anyMatch(v -> stateOf(result, v).equals(state) && result.getFactors().get(v.getFactorIndex()).getFunctionId().equals(functionId));
    }

    // ------------------------------------------------------------------------------------------------------------
    // 1. Which components are computed
    // ------------------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testComponentModes(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), ALL_LINES);

        SensitivityAnalysisResult mainConnected = run(network, factors, createParameters(dc, ComponentMode.MAIN_CONNECTED), List.of());
        SensitivityAnalysisResult mainSynchronous = run(network, factors, createParameters(dc, ComponentMode.MAIN_SYNCHRONOUS), List.of());
        SensitivityAnalysisResult allConnected = run(network, factors, createParameters(dc, ComponentMode.ALL_CONNECTED), List.of());

        // every factor is written once, whatever the number of components computed
        for (SensitivityAnalysisResult result : List.of(mainConnected, mainSynchronous, allConnected)) {
            assertEquals(factors.size(), result.getValues().size());
            assertAtMostOneValuePerFactorAndState(result);
        }

        assertStatusEqual(mainConnected.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(mainSynchronous.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(allConnected.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(allConnected.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 1, 1, CONVERGED);

        // the main component is computed the same way in every mode, as if it were alone
        SensitivityAnalysisResult mainAlone = run(ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc(), createFactors(List.of("g2"), MAIN_LINES),
                createParameters(dc, ComponentMode.ALL_CONNECTED), List.of());
        assertContainsSameValues(mainAlone, mainConnected);
        assertContainsSameValues(mainAlone, mainSynchronous);
        assertContainsSameValues(mainAlone, allConnected);

        // the second component is only computed in ALL_CONNECTED mode
        SensitivityAnalysisResult secondAlone = run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), createFactors(List.of("g6"), SECOND_LINES),
                createParameters(dc, ComponentMode.ALL_CONNECTED), List.of());
        assertContainsSameValues(secondAlone, allConnected);

        SensitivityState pre = SensitivityState.PRE_CONTINGENCY;
        double l12Reference = valueOf(mainAlone, pre, "g2", "l12").getFunctionReference();
        double l45Reference = valueOf(secondAlone, pre, "g6", "l45").getFunctionReference();
        for (SensitivityAnalysisResult result : List.of(mainConnected, mainSynchronous)) {
            // variable computed, function outside: sensitivity is zero, function reference is unknown
            assertEquals(0d, valueOf(result, pre, "g2", "l45").getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
            assertTrue(Double.isNaN(valueOf(result, pre, "g2", "l45").getFunctionReference()));
            // function computed, variable outside: sensitivity is zero, function reference is known
            assertEquals(0d, valueOf(result, pre, "g6", "l12").getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
            assertEquals(l12Reference, valueOf(result, pre, "g6", "l12").getFunctionReference(), LoadFlowAssert.DELTA_POWER);
            // variable and function outside: skipped
            assertTrue(Double.isNaN(valueOf(result, pre, "g6", "l45").getValue()));
            assertTrue(Double.isNaN(valueOf(result, pre, "g6", "l45").getFunctionReference()));
        }

        // variable and function in different computed components: sensitivity is zero, function reference is known
        assertEquals(0d, valueOf(allConnected, pre, "g2", "l45").getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertEquals(l45Reference, valueOf(allConnected, pre, "g2", "l45").getFunctionReference(), LoadFlowAssert.DELTA_POWER);
        assertEquals(0d, valueOf(allConnected, pre, "g6", "l12").getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertEquals(l12Reference, valueOf(allConnected, pre, "g6", "l12").getFunctionReference(), LoadFlowAssert.DELTA_POWER);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testSynchronousComponentsLinkedByHvdc(boolean dc) {
        // b1, b2, b3 and b4, b5, b6 are two synchronous components of the same connected component, linked by hvdc34
        Network network = HvdcNetworkFactory.createTwoCcLinkedByAHvdcWithGenerators();
        List<SensitivityFactor> factors = List.of(
                createBranchFlowPerInjectionIncrease("l12", "g1"),
                createHvdcInjection("l12", "hvdc34", TwoSides.ONE),
                createHvdcInjection("l45", "hvdc34", TwoSides.ONE));

        // g6 is the only generator of the second synchronous component and cannot absorb the whole slack: in AC, the
        // slack distribution fails with the default FAIL behavior
        SensitivityAnalysisParameters mainConnectedParameters = createParameters(dc, ComponentMode.MAIN_CONNECTED);
        SensitivityAnalysisParameters mainSynchronousParameters = createParameters(dc, ComponentMode.MAIN_SYNCHRONOUS);
        for (SensitivityAnalysisParameters parameters : List.of(mainConnectedParameters, mainSynchronousParameters)) {
            OpenLoadFlowParameters.get(parameters.getLoadFlowParameters())
                    .setSlackDistributionFailureBehavior(OpenLoadFlowParameters.SlackDistributionFailureBehavior.LEAVE_ON_SLACK_BUS);
        }
        SensitivityAnalysisResult mainConnected = run(network, factors, mainConnectedParameters, List.of());
        SensitivityAnalysisResult mainSynchronous = run(network, factors, mainSynchronousParameters, List.of());

        // MAIN_CONNECTED computes both synchronous components of the main connected component
        assertStatusEqual(mainConnected.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(mainConnected.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 0, 1, CONVERGED);
        assertStatusEqual(mainSynchronous.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertEquals(factors.size(), mainConnected.getValues().size());
        assertEquals(factors.size(), mainSynchronous.getValues().size());

        // the main synchronous component is computed the same way in both modes
        assertContainsSameValues(mainSynchronous, mainConnected, "l12"::equals);

        // each side of the HVDC line is computed by its own synchronous component
        double hvdcOnL45 = mainConnected.getSensitivityValue("hvdc34", "l45", SensitivityFunctionType.BRANCH_ACTIVE_POWER_1, SensitivityVariableType.HVDC_LINE_ACTIVE_POWER);
        assertFalse(Double.isNaN(hvdcOnL45));
        assertNotEquals(0d, hvdcOnL45, LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertFalse(Double.isNaN(mainConnected.getBranchFlow1FunctionReferenceValue("l45")));
        // in MAIN_SYNCHRONOUS mode, l45 is outside the computed component
        assertEquals(0d, mainSynchronous.getSensitivityValue("hvdc34", "l45", SensitivityFunctionType.BRANCH_ACTIVE_POWER_1, SensitivityVariableType.HVDC_LINE_ACTIVE_POWER),
                LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertTrue(Double.isNaN(mainSynchronous.getBranchFlow1FunctionReferenceValue("l45")));
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testDefaultComponentModeComputesAllSynchronousComponentsOfMainComponent(boolean dc) {
        // the default component mode is MAIN_CONNECTED: before multi-component support, sensitivity analysis was
        // forced to MAIN_SYNCHRONOUS, the synchronous component on the other side of hvdc23 is now also computed
        Network network = HvdcNetworkFactory.createLccWithBiggerComponents();
        SensitivityAnalysisParameters defaultParameters = createParameters(dc);
        assertEquals(ComponentMode.MAIN_CONNECTED, defaultParameters.getLoadFlowParameters().getComponentMode());

        List<SensitivityFactor> factors = List.of(
                createBranchFlowPerInjectionIncrease("l12", "g1"),
                createBranchFlowPerInjectionIncrease("l56", "g6"));

        SensitivityAnalysisResult byDefault = run(network, factors, defaultParameters, List.of());
        SensitivityAnalysisResult mainSynchronous = run(network, factors, createParameters(dc, ComponentMode.MAIN_SYNCHRONOUS), List.of());

        assertStatusEqual(byDefault.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(byDefault.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 0, 1, CONVERGED);
        assertStatusEqual(mainSynchronous.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertContainsSameValues(mainSynchronous, byDefault, "l12"::equals);
        assertFalse(Double.isNaN(byDefault.getBranchFlow1FunctionReferenceValue("l56")));
        assertTrue(Double.isNaN(mainSynchronous.getBranchFlow1FunctionReferenceValue("l56")));
    }

    // ------------------------------------------------------------------------------------------------------------
    // 2. Contingencies
    // ------------------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testContingencyInEachComponent(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED);
        SensitivityAnalysisResult result = run(network, createFactors(List.of("g2", "g6"), ALL_LINES), parameters,
                List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("l45", new BranchContingency("l45"))));

        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l12")).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l12")).getLast(), 1, 1, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l45")).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l45")).getLast(), 1, 1, CONVERGED);
        assertAtMostOneValuePerFactorAndState(result);

        // the component losing the line is computed as if it were alone
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc(),
                createFactors(List.of("g2"), MAIN_LINES), parameters,
                List.of(new Contingency("l12", new BranchContingency("l12")))), result);
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(),
                createFactors(List.of("g6"), SECOND_LINES), parameters,
                List.of(new Contingency("l45", new BranchContingency("l45")))), result);

        // the other component is not impacted
        assertSameValuesAsPreContingency(result, SensitivityState.postContingency("l45"), MAIN_LINES);
        assertSameValuesAsPreContingency(result, SensitivityState.postContingency("l12"), SECOND_LINES);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testContingencySpanningBothComponents(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED);
        String contingencyId = "l12+l45";
        List<Contingency> contingencies = List.of(new Contingency(contingencyId, new BranchContingency("l12"), new BranchContingency("l45")));
        SensitivityAnalysisResult result = run(network, createFactors(List.of("g2", "g6"), ALL_LINES), parameters, contingencies);

        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency(contingencyId)).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency(contingencyId)).getLast(), 1, 1, CONVERGED);

        // each component applies its own part of the contingency
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc(), createFactors(List.of("g2"), MAIN_LINES), parameters,
                List.of(new Contingency(contingencyId, new BranchContingency("l12")))), result);
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), createFactors(List.of("g6"), SECOND_LINES), parameters,
                List.of(new Contingency(contingencyId, new BranchContingency("l45")))), result);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testSpecificContingencyContextInOtherComponent(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        List<SensitivityFactor> factors = List.of(
                createBranchFlowPerInjectionIncrease("l13", "g2", "l45"), // factor in main component, contingency in second one
                createBranchFlowPerInjectionIncrease("l46", "g6", "l12"), // factor in second component, contingency in main one
                createBranchFlowPerInjectionIncrease("l13", "g2"),
                createBranchFlowPerInjectionIncrease("l46", "g6"));
        SensitivityAnalysisResult result = run(network, factors, createParameters(dc, ComponentMode.ALL_CONNECTED),
                List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("l45", new BranchContingency("l45"))));

        assertAtMostOneValuePerFactorAndState(result);
        // a factor with a specific contingency context has exactly one value, in the state of its contingency
        assertEquals(1, result.getValues().stream().filter(v -> v.getFactorIndex() == 0).count());
        assertEquals(1, result.getValues().stream().filter(v -> v.getFactorIndex() == 1).count());

        // the contingency has no impact on the component of the factor: same values as pre-contingency
        SensitivityState l45 = SensitivityState.postContingency("l45");
        SensitivityState l12 = SensitivityState.postContingency("l12");
        assertEquals(result.getBranchFlow1SensitivityValue("g2", "l13", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                result.getSensitivityValue(l45, "g2", "l13", SensitivityFunctionType.BRANCH_ACTIVE_POWER_1, SensitivityVariableType.INJECTION_ACTIVE_POWER),
                LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertEquals(result.getBranchFlow1SensitivityValue("g6", "l46", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                result.getSensitivityValue(l12, "g6", "l46", SensitivityFunctionType.BRANCH_ACTIVE_POWER_1, SensitivityVariableType.INJECTION_ACTIVE_POWER),
                LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testContingencyOutsideComputedComponents(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        // l45 is in the second component, which is not computed in MAIN_CONNECTED mode
        SensitivityAnalysisResult result = run(network, createFactors(List.of("g2"), MAIN_LINES),
                createParameters(dc, ComponentMode.MAIN_CONNECTED), List.of(new Contingency("l45", new BranchContingency("l45"))));

        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l45")).getFirst(), 0, 0, NO_CALCULATION);
        assertEquals(2 * MAIN_LINES.size(), result.getValues().size());
        assertSameValuesAsPreContingency(result, SensitivityState.postContingency("l45"), MAIN_LINES);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testBusContingencyInOtherComponent(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisResult result = run(network, createFactors(List.of("g2", "g6"), ALL_LINES), createParameters(dc, ComponentMode.ALL_CONNECTED),
                List.of(new Contingency("b5", new BusContingency("b5"))));

        SensitivityState b5 = SensitivityState.postContingency("b5");
        assertStatusEqual(result.getStateComponentStatuses(b5).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(b5).getLast(), 1, 1, CONVERGED);
        assertSameValuesAsPreContingency(result, b5, MAIN_LINES);
    }

    @ParameterizedTest(name = "dc={0}, {1}")
    @CsvSource({"false, MAIN_CONNECTED", "true, MAIN_CONNECTED", "false, ALL_CONNECTED", "true, ALL_CONNECTED"})
    void testContingencyOnFunctionWithVariableInOtherComponent(boolean dc, ComponentMode componentMode) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisResult result = run(network, createFactors(List.of("g6"), List.of("l23")), createParameters(dc, componentMode),
                List.of(new Contingency("l23", new BranchContingency("l23"))));

        SensitivityValue preContingencyValue = valueOf(result, SensitivityState.PRE_CONTINGENCY, "g6", "l23");
        assertEquals(0, preContingencyValue.getValue());
        assertFalse(Double.isNaN(preContingencyValue.getFunctionReference()));
        assertNaN(valueOf(result, SensitivityState.postContingency("l23"), "g6", "l23"));
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testContingencyStatusOfComponentWithoutFactor(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        // no factor in the second component for the contingencies
        SensitivityAnalysisResult result = run(network, List.of(createBranchFlowPerInjectionIncrease("l23", "g2")), createParameters(dc, ComponentMode.ALL_CONNECTED),
                List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("l45", new BranchContingency("l45"))));

        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l12")).getLast(), 1, 1, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.postContingency("l45")).getLast(), 1, 1, CONVERGED);
    }

    // ------------------------------------------------------------------------------------------------------------
    // 3. Factors and variables
    // ------------------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testGlskAcrossComponents(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        // one injection of the GLSK in each component
        List<SensitivityVariableSet> variableSets = List.of(new SensitivityVariableSet("glsk",
                List.of(new WeightedSensitivityVariable("g2", 1f), new WeightedSensitivityVariable("g6", 3f))));
        List<SensitivityFactor> factors = List.of(
                createBranchFlowPerLinearGlsk("l13", "glsk"),
                createBranchFlowPerLinearGlsk("l46", "glsk"),
                createBranchFlowPerInjectionIncrease("l13", "g2"),
                createBranchFlowPerInjectionIncrease("l46", "g6"));
        SensitivityAnalysisResult result = sensiRunner.run(network, factors, new SensitivityAnalysisRunParameters()
                .setParameters(createParameters(dc, ComponentMode.ALL_CONNECTED))
                .setVariableSets(variableSets));

        assertEquals(factors.size(), result.getValues().size());
        // each component only sees its own part of the GLSK, renormalized: here a single injection
        assertEquals(result.getBranchFlow1SensitivityValue("g2", "l13", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                result.getBranchFlow1SensitivityValue("glsk", "l13", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
        assertEquals(result.getBranchFlow1SensitivityValue("g6", "l46", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                result.getBranchFlow1SensitivityValue("glsk", "l46", SensitivityVariableType.INJECTION_ACTIVE_POWER),
                LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
    }

    @Test
    void testBusVoltageInSecondComponent() {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.ALL_CONNECTED);
        List<SensitivityFactor> factors = List.of(
                createBusVoltagePerTargetV("b5", "g6"),
                createBusVoltagePerTargetV("b5", "g4"),
                createBusVoltagePerTargetV("b1", "g2"),
                createBusVoltagePerTargetV("b1", "g6")); // variable and function in different components
        SensitivityAnalysisResult result = run(network, factors, parameters, List.of());

        assertEquals(factors.size(), result.getValues().size());
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), factors.subList(0, 2), parameters, List.of()), result);
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc(), factors.subList(2, 3), parameters, List.of()), result);
        assertEquals(0d, result.getBusVoltageSensitivityValue("g6", "b1", SensitivityVariableType.BUS_TARGET_VOLTAGE), LoadFlowAssert.DELTA_V);
    }

    // ------------------------------------------------------------------------------------------------------------
    // 4. Operator strategies
    // ------------------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testPreventiveOperatorStrategyInSecondComponent(boolean dc) {
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        List<Action> actions = List.of(new TerminalsConnectionAction("open l46", "l46", true));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.none(), new TrueCondition(), List.of("open l46")));
        SensitivityAnalysisResult result = run(ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent(), createFactors(List.of("g2", "g6"), ALL_LINES), parameters,
                List.of(), operatorStrategies, actions);

        SensitivityState osState = new SensitivityState(null, "os");
        assertAtMostOneValuePerFactorAndState(result);

        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), createFactors(List.of("g6"), SECOND_LINES), parameters,
                List.of(), operatorStrategies, actions), result);
        assertSameValuesAsPreContingency(result, osState, MAIN_LINES);

        // the operator strategy has no action in the main component
        assertStatusEqual(result.getStateComponentStatuses(osState).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(osState).getLast(), 1, 1, CONVERGED);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testPreventiveOperatorStrategyWithoutImpactAndPreContingencyFactor(boolean dc) {
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.MAIN_SYNCHRONOUS)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        // the factor is only defined for the pre-contingency state, and the action is not in the computed component
        List<SensitivityFactor> factors = List.of(new SensitivityFactor(SensitivityFunctionType.BRANCH_ACTIVE_POWER_1, "l12",
                SensitivityVariableType.INJECTION_ACTIVE_POWER, "g2", false, ContingencyContext.none()));
        SensitivityAnalysisResult result = run(ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent(), factors, parameters, List.of(),
                List.of(new OperatorStrategy("os", ContingencyContext.none(), new TrueCondition(), List.of("open l46"))),
                List.of(new TerminalsConnectionAction("open l46", "l46", true)));

        SensitivityState osState = new SensitivityState(null, "os");
        assertStatusEqual(result.getStateComponentStatuses(osState).getFirst(), 0, 0, NO_CALCULATION);
        assertEquals(2, result.getValues().size());
        assertSameValuesAsPreContingency(result, osState, List.of("l12"));
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testCurativeOperatorStrategyInSecondComponent(boolean dc) {
        Network n = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);

        List<Action> actions = List.of(new GeneratorActionBuilder().withId("g6 up").withGeneratorId("g6")
                .withActivePowerRelativeValue(true).withActivePowerValue(1).build());

        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.specificContingency("l45"),
                new TrueCondition(), List.of("g6 up")));

        List<Contingency> contingencies = List.of(new Contingency("l45", new BranchContingency("l45")));
        SensitivityAnalysisResult result = run(n, createFactors(List.of("g2", "g6"), ALL_LINES), parameters,
                contingencies, operatorStrategies, actions);

        SensitivityState osState = new SensitivityState("l45", "os");
        assertAtMostOneValuePerFactorAndState(result);

        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), createFactors(List.of("g6"), SECOND_LINES), parameters,
                contingencies, operatorStrategies, actions), result);
        assertSameValuesAsPreContingency(result, osState, MAIN_LINES);

        // neither the contingency nor the operator strategy has an element in the main component
        assertStatusEqual(result.getStateComponentStatuses(osState).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(osState).getLast(), 1, 1, CONVERGED);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testOperatorStrategyReconnectingDisabledBranchInSecondComponent(boolean dc) {
        // l46 is disconnected in the network and reconnected by the operator strategy: in AC, the second component keeps
        // the factors on l46 although they are invalid in the base case
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        List<Action> actions = List.of(new TerminalsConnectionAction("close l46", "l46", false));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.none(), new TrueCondition(), List.of("close l46")));

        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        disconnect(network.getLine("l46"));
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), ALL_LINES);
        SensitivityAnalysisResult result = run(network, factors, parameters, List.of(), operatorStrategies, actions);

        SensitivityState osState = new SensitivityState(null, "os");
        // every factor is written once in each state, even the ones on l46 that are invalid in the base case
        assertAtMostOneValuePerFactorAndState(result);
        assertEquals(2 * factors.size(), result.getValues().size());

        Network secondComponent = ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc();
        disconnect(secondComponent.getLine("l46"));
        assertContainsSameValues(run(secondComponent, createFactors(List.of("g6"), SECOND_LINES), parameters,
                List.of(), operatorStrategies, actions), result);
        assertSameValuesAsPreContingency(result, osState, MAIN_LINES);

        // once reconnected, l46 is computed as in a network where it is connected
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createSecondComponentOfTwoUnconnectedCc(), createFactors(List.of("g6"), SECOND_LINES), parameters, List.of()),
                result, s -> osState, SECOND_LINES::contains);

        // the operator strategy has no action in the main component
        assertStatusEqual(result.getStateComponentStatuses(osState).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(osState).getLast(), 1, 1, CONVERGED);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testOperatorStrategyStatusOfComponentWithoutFactor(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        List<Action> actions = List.of(new TerminalsConnectionAction("open l46", "l46", true), new TerminalsConnectionAction("open l37", "l37", true));
        List<OperatorStrategy> operatorStrategies = List.of(
                new OperatorStrategy("os second", ContingencyContext.specificContingency("l12"), new TrueCondition(), List.of("open l46")),
                new OperatorStrategy("os main", ContingencyContext.specificContingency("l12"), new TrueCondition(), List.of("open l37")));
        // no factor in the second component
        List<SensitivityFactor> factors = List.of(createBranchFlowPerInjectionIncrease("l23", "g2"));
        List<Contingency> contingencies = List.of(new Contingency("l12", new BranchContingency("l12")));
        SensitivityAnalysisResult result = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        List<SensitivityStateStatus.ComponentStatus> osSecond = result.getStateComponentStatuses(new SensitivityState("l12", "os second"));
        assertEquals(2, osSecond.size());
        assertStatusEqual(osSecond.getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(osSecond.getLast(), 1, 1, CONVERGED);
        List<SensitivityStateStatus.ComponentStatus> osMain = result.getStateComponentStatuses(new SensitivityState("l12", "os main"));
        assertEquals(2, osMain.size());
        assertStatusEqual(osMain.getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(osMain.getLast(), 1, 1, NO_CALCULATION);

        // the state of the contingency alone is not computed in ONLY_OPERATOR_STRATEGIES mode: no component has a status for it
        parameters.setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.ONLY_OPERATOR_STRATEGIES);
        SensitivityAnalysisResult onlyOperatorStrategies = run(network, factors, parameters, contingencies, operatorStrategies, actions);
        Set<SensitivityState> states = onlyOperatorStrategies.getStateStatuses().stream().map(SensitivityStateStatus::getState).collect(Collectors.toSet());
        assertEquals(Set.of(SensitivityState.PRE_CONTINGENCY, new SensitivityState("l12", "os second"), new SensitivityState("l12", "os main")), states);
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testStatesOfFactorsOutsideComputedComponents(boolean dc) {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        // l23 is in the computed component, l45 is not
        List<SensitivityFactor> factors = createFactors(List.of("g2"), List.of("l23", "l45"));
        List<Contingency> contingencies = List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("l37", new BranchContingency("l37")));
        List<Action> actions = List.of(new TerminalsConnectionAction("open l13", "l13", true));
        List<OperatorStrategy> operatorStrategies = List.of(
                new OperatorStrategy("preventive", ContingencyContext.none(), new TrueCondition(), List.of("open l13")),
                new OperatorStrategy("curative", ContingencyContext.specificContingency("l12"), new TrueCondition(), List.of("open l13")));

        // both factors are written in the same states, whatever the calculation mode
        Map<SensitivityOperatorStrategiesCalculationMode, Integer> stateCountByMode = Map.of(
                SensitivityOperatorStrategiesCalculationMode.NONE, 3,
                SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES, 5,
                SensitivityOperatorStrategiesCalculationMode.ONLY_OPERATOR_STRATEGIES, 2);
        stateCountByMode.forEach((mode, stateCount) -> {
            SensitivityAnalysisResult result = run(network, factors, createParameters(dc, ComponentMode.MAIN_CONNECTED).setOperatorStrategiesCalculationMode(mode),
                    contingencies, operatorStrategies, actions);
            assertAtMostOneValuePerFactorAndState(result);
            for (int factorIndex = 0; factorIndex < factors.size(); factorIndex++) {
                int index = factorIndex;
                assertEquals((long) stateCount, result.getValues().stream().filter(v -> v.getFactorIndex() == index).count());
            }
        });
    }

    @ParameterizedTest(name = "dc={0}")
    @ValueSource(booleans = {false, true})
    void testComponentReconnectableByAnAction(boolean dc) {
        // the second component can be reconnected to the main one by an action: both are loaded as a single network, in
        // which the second component is out of service as long as it is not reconnected
        Network network = createTwoCcWithTie();
        disconnect(network.getLine("tie"));
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        List<Action> actions = List.of(new TerminalsConnectionAction("close tie", "tie", false));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.none(), new TrueCondition(), List.of("close tie")));
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), List.of("l23", "l45"));
        List<Contingency> contingencies = List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("d3", new LoadContingency("d3")));

        SensitivityAnalysisResult result = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        assertAtMostOneValuePerFactorAndState(result);
        assertEquals(4 * factors.size(), result.getValues().size());
        for (SensitivityState state : List.of(SensitivityState.PRE_CONTINGENCY, SensitivityState.postContingency("l12"), SensitivityState.postContingency("d3"))) {
            assertNaN(valueOf(result, state, "g6", "l45"));
            assertTrue(Double.isNaN(valueOf(result, state, "g2", "l45").getFunctionReference()));
        }
        // the main component is computed as if it were alone
        assertContainsSameValues(run(ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc(), createFactors(List.of("g2"), List.of("l23")),
                createParameters(dc, ComponentMode.ALL_CONNECTED), contingencies), result);
        // once reconnected, the second component is computed
        assertFalse(Double.isNaN(valueOf(result, new SensitivityState(null, "os"), "g6", "l45").getValue()));
    }

    @Test
    void testCurativeActionReconnectingComponentInAc() {
        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), List.of("l23", "l45"));
        List<Contingency> contingencies = List.of(new Contingency("l12", new BranchContingency("l12")));
        List<Action> actions = List.of(new TerminalsConnectionAction("close tie", "tie", false));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.specificContingency("l12"),
                new TrueCondition(), List.of("close tie")));

        Network network = createTwoCcWithTie();
        disconnect(network.getLine("tie"));
        SensitivityAnalysisResult result = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        // once the second component is energized, same results as if it had always been connected
        SensitivityState l12 = SensitivityState.postContingency("l12");
        SensitivityState osState = new SensitivityState("l12", "os");
        assertStatusEqual(result.getStateComponentStatuses(osState).getFirst(), 0, 0, CONVERGED);
        SensitivityAnalysisResult connected = run(createTwoCcWithTie(), factors, parameters, contingencies);
        for (SensitivityFactor factor : factors) {
            SensitivityValue expected = valueOf(connected, l12, factor.getVariableId(), factor.getFunctionId());
            SensitivityValue actual = valueOf(result, osState, factor.getVariableId(), factor.getFunctionId());
            assertEquals(expected.getValue(), actual.getValue(), LoadFlowAssert.DELTA_SENSITIVITY_VALUE);
            assertEquals(expected.getFunctionReference(), actual.getFunctionReference(), LoadFlowAssert.DELTA_POWER);
        }
    }

    private static Network createTwoCcWithTie() {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        network.newLine().setId("tie").setBus1("b3").setConnectableBus1("b3").setBus2("b4").setConnectableBus2("b4").setR(0).setX(0.1).add();
        return network;
    }

    private static void disconnect(Line line) {
        line.getTerminal1().disconnect();
        line.getTerminal2().disconnect();
    }

    // ------------------------------------------------------------------------------------------------------------
    // 5. Failures
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void testBaseCaseFailureInOneComponent() {
        // without lc12, the AC load flow of the second component (c1, c2) does not converge
        Network network = FourBusNetworkFactory.createWithTwoScs();
        disconnect(network.getLine("lc12"));
        List<String> mainBranches = List.of("l14", "l12", "l23", "l34", "l13");
        List<SensitivityFactor> factors = createFactors(List.of("g1", "g4", "gc1"), Stream.concat(mainBranches.stream(), Stream.of("lc12Bis")).toList());

        SensitivityAnalysisResult result = run(network, factors, createParameters(false, ComponentMode.ALL_CONNECTED), List.of());

        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 1, 1, MAX_ITERATION_REACHED);
        // the main component is not impacted by the failure of the second one
        assertContainsSameValues(run(network, factors, createParameters(false, ComponentMode.MAIN_CONNECTED), List.of()), result, mainBranches::contains);
        assertFalse(hasValue(result, SensitivityState.PRE_CONTINGENCY, "lc12Bis"));
    }

    @Test
    void testStatesOfComponentWithBaseCaseFailure() {
        // without lc12, the AC load flow of the second component (c1, c2) does not converge
        Network network = FourBusNetworkFactory.createWithTwoScs();
        disconnect(network.getLine("lc12"));
        List<SensitivityFactor> factors = createFactors(List.of("g1", "gc1"), List.of("l12", "lc12Bis"));
        List<Contingency> contingencies = List.of(new Contingency("l14", new BranchContingency("l14")));
        List<Action> actions = List.of(new TerminalsConnectionAction("open l13", "l13", true));
        List<OperatorStrategy> operatorStrategies = List.of(
                new OperatorStrategy("preventive", ContingencyContext.none(), new TrueCondition(), List.of("open l13")),
                new OperatorStrategy("curative", ContingencyContext.specificContingency("l14"), new TrueCondition(), List.of("open l13")));
        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);

        SensitivityAnalysisResult result = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        // the states depending on the base case of the second component are not run: they have a status but no value
        assertStatusEqual(result.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 1, 1, MAX_ITERATION_REACHED);
        assertFalse(hasValue(result, SensitivityState.PRE_CONTINGENCY, "lc12Bis"));
        for (SensitivityState state : List.of(new SensitivityState(null, "preventive"), SensitivityState.postContingency("l14"), new SensitivityState("l14", "curative"))) {
            assertEquals(2, result.getStateComponentStatuses(state).size());
            assertStatusEqual(result.getStateComponentStatuses(state).getFirst(), 0, 0, CONVERGED);
            assertStatusEqual(result.getStateComponentStatuses(state).getLast(), 1, 1, FAILED);
            assertTrue(hasValue(result, state, "l12"));
            assertFalse(hasValue(result, state, "lc12Bis"));
        }
    }

    @ParameterizedTest(name = "dc={0}, threadCount={1}, cache={2}")
    @CsvSource({"false, 1, false", "false, 2, false", "true, 1, false", "true, 1, true"})
    void testNoValidComponent(boolean dc, int threadCount, boolean cache) {
        // no generator in the main component: it cannot be computed
        NetworkCache.DC_SENSI_INSTANCE.clear();
        Network network = ConnectedComponentNetworkFactory.createMainComponentOfTwoUnconnectedCc();
        network.getGenerator("g2").remove();
        network.getGenerator("g7").remove();
        List<SensitivityFactor> factors = createFactors(List.of("d1"), MAIN_LINES);
        List<Contingency> contingencies = List.of(new Contingency("l12", new BranchContingency("l12")), new Contingency("l37", new BranchContingency("l37")));
        SensitivityAnalysisParameters parameters = createParameters(dc, ComponentMode.MAIN_CONNECTED);
        OpenLoadFlowParameters.get(parameters.getLoadFlowParameters()).setNetworkCacheEnabled(cache);
        parameters.addExtension(OpenSensitivityAnalysisParameters.class,
                OpenSensitivityAnalysisParameters.getOrDefault(parameters).setThreadCount(threadCount));

        SensitivityAnalysisResult result = run(network, factors, parameters, contingencies);

        // no state can be computed: they all have a status but no value
        assertTrue(result.getValues().isEmpty());
        for (SensitivityState state : List.of(SensitivityState.PRE_CONTINGENCY, SensitivityState.postContingency("l12"), SensitivityState.postContingency("l37"))) {
            assertEquals(1, result.getStateComponentStatuses(state).size());
            assertStatusEqual(result.getStateComponentStatuses(state).getFirst(), -1, -1, FAILED);
        }
        NetworkCache.DC_SENSI_INSTANCE.clear();
    }

    @Test
    void testPostContingencyFailureInOneComponent() {
        // without lc12, the AC load flow of the second component (c1, c2) does not converge
        Network network = FourBusNetworkFactory.createWithTwoScs();
        List<String> mainBranches = List.of("l14", "l12", "l23", "l34", "l13");
        List<SensitivityFactor> factors = createFactors(List.of("g1", "gc1"), Stream.concat(mainBranches.stream(), Stream.of("lc12Bis")).toList());

        List<Action> actions = List.of(new TerminalsConnectionAction("open l13", "l13", true));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os", ContingencyContext.specificContingency("lc12"),
                new TrueCondition(), List.of("open l13")));
        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        SensitivityAnalysisResult result = run(network, factors, parameters,
                List.of(new Contingency("lc12", new BranchContingency("lc12"))), operatorStrategies, actions);

        SensitivityState lc12 = SensitivityState.postContingency("lc12");
        assertStatusEqual(result.getStateComponentStatuses(lc12).getFirst(), 0, 0, NO_CALCULATION);
        assertStatusEqual(result.getStateComponentStatuses(lc12).getLast(), 1, 1, MAX_ITERATION_REACHED);
        assertSameValuesAsPreContingency(result, lc12, mainBranches);

        // the operator strategy only acts on the main component: the second one still fails
        SensitivityState os = new SensitivityState("lc12", "os");
        assertStatusEqual(result.getStateComponentStatuses(os).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(result.getStateComponentStatuses(os).getLast(), 1, 1, MAX_ITERATION_REACHED);

        // no value is written for the states that failed
        assertAtMostOneValuePerFactorAndState(result);
        assertTrue(hasValue(result, SensitivityState.PRE_CONTINGENCY, "lc12Bis"));
        assertFalse(hasValue(result, lc12, "lc12Bis"));
        assertFalse(hasValue(result, os, "lc12Bis"));
    }

    // ------------------------------------------------------------------------------------------------------------
    // 6. Execution paths
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void testMultiThreading() {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        List<Contingency> contingencies = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            for (String lineId : ALL_LINES) {
                contingencies.add(new Contingency(lineId + "-" + i, new BranchContingency(lineId)));
            }
        }
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), ALL_LINES);

        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.ALL_CONNECTED);
        SensitivityAnalysisResult singleThread = run(network, factors, parameters, contingencies);

        SensitivityAnalysisParameters mtParameters = createParameters(false, ComponentMode.ALL_CONNECTED);
        mtParameters.addExtension(OpenSensitivityAnalysisParameters.class,
                OpenSensitivityAnalysisParameters.getOrDefault(mtParameters).setThreadCount(2));
        SensitivityAnalysisResult multiThread = run(network, factors, mtParameters, contingencies);

        // pre-contingency status written once per component, although every thread computes the base case
        assertStatusEqual(multiThread.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(multiThread.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 1, 1, CONVERGED);
        assertEquals(contingencies.size() + 1, multiThread.getStateStatuses().size());
        for (Contingency contingency : contingencies) {
            assertEquals(2, multiThread.getStateComponentStatuses(SensitivityState.postContingency(contingency.getId())).size());
        }
        assertAtMostOneValuePerFactorAndState(multiThread);
        assertEquals(singleThread.getValues().size(), multiThread.getValues().size());
        assertContainsSameValues(singleThread, multiThread);
    }

    @Test
    void testMultiThreadingWithPreventiveOperatorStrategies() {
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        List<SensitivityFactor> factors = createFactors(List.of("g2"), List.of("l23", "l45"));
        List<Contingency> contingencies = Stream.of("l12", "l37").map(id -> new Contingency(id, new BranchContingency(id))).toList();
        List<Action> actions = List.of(new TerminalsConnectionAction("open l13", "l13", true), new TerminalsConnectionAction("open l17", "l17", true));
        List<OperatorStrategy> operatorStrategies = List.of(
                new OperatorStrategy("os1", ContingencyContext.none(), new TrueCondition(), List.of("open l13")),
                new OperatorStrategy("os2", ContingencyContext.none(), new TrueCondition(), List.of("open l17")));
        SensitivityAnalysisParameters parameters = createParameters(false, ComponentMode.MAIN_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        SensitivityAnalysisResult singleThread = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        parameters.addExtension(OpenSensitivityAnalysisParameters.class,
                OpenSensitivityAnalysisParameters.getOrDefault(parameters).setThreadCount(2));
        SensitivityAnalysisResult multiThread = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        assertAtMostOneValuePerFactorAndState(multiThread);
        assertEquals(singleThread.getValues().size(), multiThread.getValues().size());
        assertContainsSameValues(singleThread, multiThread);
    }

    @Test
    void testDcNetworkCache() {
        NetworkCache.DC_SENSI_INSTANCE.clear();
        Network network = ConnectedComponentNetworkFactory.createTwoUnconnectedCcWithMainComponent();
        List<SensitivityFactor> factors = createFactors(List.of("g2", "g6"), ALL_LINES);
        List<Contingency> contingencies = Arrays.stream(new String[]{"l12", "l45"}).map(id -> new Contingency(id, new BranchContingency(id))).toList();

        SensitivityAnalysisResult withoutCache = run(network, factors, createParameters(true, ComponentMode.ALL_CONNECTED), contingencies);

        SensitivityAnalysisParameters cacheParameters = createParameters(true, ComponentMode.ALL_CONNECTED);
        OpenLoadFlowParameters.get(cacheParameters.getLoadFlowParameters()).setNetworkCacheEnabled(true);
        SensitivityAnalysisResult firstRun = run(network, factors, cacheParameters, contingencies);
        SensitivityAnalysisResult secondRun = run(network, factors, cacheParameters, contingencies);
        assertEquals(1, NetworkCache.DC_SENSI_INSTANCE.getEntryCount());

        for (SensitivityAnalysisResult result : List.of(firstRun, secondRun)) {
            assertEquals(withoutCache.getValues().size(), result.getValues().size());
            assertContainsSameValues(withoutCache, result);
            for (SensitivityState state : List.of(SensitivityState.PRE_CONTINGENCY, SensitivityState.postContingency("l12"), SensitivityState.postContingency("l45"))) {
                List<SensitivityStateStatus.ComponentStatus> expectedStatuses = withoutCache.getStateComponentStatuses(state);
                List<SensitivityStateStatus.ComponentStatus> actualStatuses = result.getStateComponentStatuses(state);
                assertEquals(expectedStatuses.size(), actualStatuses.size());
                for (int i = 0; i < expectedStatuses.size(); i++) {
                    SensitivityStateStatus.ComponentStatus expectedStatus = expectedStatuses.get(i);
                    assertStatusEqual(actualStatuses.get(i), expectedStatus.connectedComponentNum(), expectedStatus.synchronousComponentNum(), expectedStatus.status());
                }
            }
        }
        NetworkCache.DC_SENSI_INSTANCE.clear();
    }

    @Test
    void testDcNetworkCacheWithReconnectableBranches() {
        // l35 and l46 are disconnected and reconnected by an operator strategy: they are kept in the cached network
        // and modeled as permanent contingencies. Each component must use the permanent contingencies of its own.
        NetworkCache.DC_SENSI_INSTANCE.clear();
        Network network = FourBusNetworkFactory.createWithTwoRadialBusesReconnectableByOneBranchEach();
        ConnectedComponentNetworkFactory.addIsolatedComponent(network, "x");

        List<SensitivityFactor> factors = List.of(
                createBranchFlowPerInjectionIncrease("l13", "g2"),
                createBranchFlowPerInjectionIncrease("l23", "g2"),
                createBranchFlowPerInjectionIncrease("xl12", "xd2"));
        List<Contingency> contingencies = Arrays.stream(new String[]{"l12", "xl12"}).map(id -> new Contingency(id, new BranchContingency(id))).toList();
        List<Action> actions = List.of(new TerminalsConnectionAction("close l35", "l35", false),
                new TerminalsConnectionAction("close l46", "l46", false));
        List<OperatorStrategy> operatorStrategies = List.of(new OperatorStrategy("os",
                ContingencyContext.all(), new TrueCondition(), List.of("close l35", "close l46")));

        SensitivityAnalysisParameters parameters = createParameters(true, ComponentMode.ALL_CONNECTED)
                .setOperatorStrategiesCalculationMode(SensitivityOperatorStrategiesCalculationMode.CONTINGENCIES_AND_OPERATOR_STRATEGIES);
        SensitivityAnalysisResult withoutCache = run(network, factors, parameters,
                contingencies, operatorStrategies, actions);

        OpenLoadFlowParameters.get(parameters.getLoadFlowParameters()).setNetworkCacheEnabled(true);
        SensitivityAnalysisResult firstRun = run(network, factors, parameters, contingencies, operatorStrategies, actions);
        SensitivityAnalysisResult secondRun = run(network, factors, parameters, contingencies, operatorStrategies, actions);

        for (SensitivityAnalysisResult result : List.of(firstRun, secondRun)) {
            assertEquals(withoutCache.getValues().size(), result.getValues().size());
            assertContainsSameValues(withoutCache, result);
        }
        // the isolated component is computed
        assertStatusEqual(withoutCache.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getFirst(), 0, 0, CONVERGED);
        assertStatusEqual(withoutCache.getStateComponentStatuses(SensitivityState.PRE_CONTINGENCY).getLast(), 1, 1, CONVERGED);
        NetworkCache.DC_SENSI_INSTANCE.clear();
    }
}
