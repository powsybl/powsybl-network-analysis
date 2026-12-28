/*
 * Copyright (c) 2024-2025, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.sa;

import com.google.common.base.Stopwatch;
import com.powsybl.action.Action;
import com.powsybl.commons.report.ReportNode;
import com.powsybl.contingency.Contingency;
import com.powsybl.contingency.strategy.OperatorStrategy;
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.extensions.HvdcAngleDroopActivePowerControl;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.loadflow.LoadFlowResult;
import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.math.matrix.MatrixFactory;
import com.powsybl.na.commons.Indexed;
import com.powsybl.na.commons.PerUnit;
import com.powsybl.na.equations.StateVector;
import com.powsybl.na.equations.dc.DcVariableType;
import com.powsybl.na.graph.GraphConnectivityFactory;
import com.powsybl.na.network.*;
import com.powsybl.na.network.action.*;
import com.powsybl.na.network.impl.PropagatedContingency;
import com.powsybl.na.network.util.NetworkStateBranchFlows;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.dc.DcLoadFlowContext;
import com.powsybl.openloadflow.dc.DcLoadFlowParameters;
import com.powsybl.openloadflow.dc.fastdc.ComputedContingencyElement;
import com.powsybl.openloadflow.dc.fastdc.ComputedElement;
import com.powsybl.openloadflow.dc.fastdc.ConnectivityBreakAnalysis;
import com.powsybl.openloadflow.dc.fastdc.ConnectivityBreakAnalysis.ConnectivityAnalysisResult;
import com.powsybl.openloadflow.dc.fastdc.ConnectivityBreakAnalysis.ConnectivityBreakAnalysisResults;
import com.powsybl.openloadflow.dc.fastdc.WoodburyEngine;
import com.powsybl.openloadflow.lf.util.LfReports;
import com.powsybl.security.LimitViolationsResult;
import com.powsybl.security.PostContingencyComputationStatus;
import com.powsybl.security.SecurityAnalysisParameters;
import com.powsybl.security.SecurityAnalysisResult;
import com.powsybl.security.limitscaling.LimitScaling;
import com.powsybl.security.monitor.StateMonitor;
import com.powsybl.security.results.*;
import org.slf4j.event.Level;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.powsybl.na.network.impl.PropagatedContingency.cleanContingencies;
import static com.powsybl.openloadflow.dc.DcLoadFlowEngine.updateNetwork;

/**
 * @author Pierre Arvy {@literal <pierre.arvy at artelys.com>}
 */
public class WoodburyDcSecurityAnalysis extends DcSecurityAnalysis {

    /**
     * @param preContingencyStateVector the states before contingency, that must not be modified
     * @param actionElementsByLfAction the Woodbury elements modelling each action
     * @param actionsStates the states calculated with +1 -1 for the action elements
     */
    private record WoodburyContext(DcLoadFlowContext dcLoadFlowContext, TrackedDcNetworkState networkState, StateVector preContingencyStateVector,
                                   ConnectivityBreakAnalysisResults connectivityBreakAnalysisResults,
                                   Map<LfAction, List<ComputedElement>> actionElementsByLfAction, DenseMatrix actionsStates,
                                   Map<String, List<Indexed<OperatorStrategy>>> operatorStrategiesByContingencyId, Map<String, LfAction> lfActionById,
                                   boolean createResultExtension, SecurityAnalysisParameters.IncreasedViolationsParameters violationsParameters,
                                   List<LimitScaling> limitScalings, SecurityAnalysisParameters.ModifiedMonitoredElementsParameters modifiedMonitoredElementsParameters) {
    }

    private record SecurityAnalysisSimulationResults(PreContingencyNetworkResult preContingencyNetworkResult, LimitViolationManager preContingencyLimitViolationManager,
                                                     List<PostContingencyResult> postContingencyResults, List<OperatorStrategyResult> operatorStrategyResults) {
    }

    protected WoodburyDcSecurityAnalysis(Network network, MatrixFactory matrixFactory, GraphConnectivityFactory<LfBus, LfBranch> connectivityFactory,
                                         List<StateMonitor> stateMonitors, ReportNode reportNode) {
        super(network, matrixFactory, connectivityFactory, stateMonitors, reportNode);
        this.logLevel = Level.DEBUG;
    }

    @Override
    protected ReportNode createSaRootReportNode() {
        return LfReports.createWoodburyDcSecurityAnalysis(reportNode, network.getId());
    }

    @Override
    protected DcLoadFlowParameters createParameters(LoadFlowParameters lfParameters, OpenLoadFlowParameters lfParametersExt, boolean breakers, boolean areas) {
        DcLoadFlowParameters dcParameters = super.createParameters(lfParameters, lfParametersExt, breakers, areas);
        LfNetworkParameters lfNetworkParameters = dcParameters.getNetworkParameters();
        boolean hasDroopControl = lfNetworkParameters.isHvdcAcEmulation() && network.getHvdcLineStream().anyMatch(l -> {
            HvdcAngleDroopActivePowerControl droopControl = l.getExtension(HvdcAngleDroopActivePowerControl.class);
            return droopControl != null && droopControl.isEnabled();
        });
        if (hasDroopControl) {
            LfReports.reportAcEmulationDisabledInWoodburyDcSecurityAnalysis(reportNode);
        }
        lfNetworkParameters.setMinImpedance(true) // connectivity break analysis does not handle zero impedance lines
                           .setHvdcAcEmulation(false); // ac emulation is not yet supported
        // needed an equation to force angle to zero when a PST is lost
        dcParameters.getEquationSystemCreationParameters().setForcePhaseControlOffAndAddAngle1Var(true);
        return dcParameters;
    }

    /**
     * Calculate the states after a contingency and, if any, the actions of an operator strategy.
     * The pre-contingency states are the starting point, unless injections, phase shifts or connectivity are modified: a new
     * load flow is then needed.
     * The network is left in its pre-contingency state.
     */
    private double[] calculatePostContingencyAndOperatorStrategyStates(WoodburyContext woodburyContext, ConnectivityAnalysisResult connectivityAnalysisResult) {
        DcLoadFlowContext loadFlowContext = woodburyContext.dcLoadFlowContext;
        DcLoadFlowParameters parameters = loadFlowContext.getParameters();
        ConnectivityBreakAnalysisResults connectivityBreakAnalysisResults = woodburyContext.connectivityBreakAnalysisResults;
        PropagatedContingency contingency = connectivityAnalysisResult.getPropagatedContingency();
        Set<LfBus> disabledBuses = connectivityAnalysisResult.getDisabledBuses();
        Set<String> elementsToReconnect = connectivityAnalysisResult.getElementsToReconnect();
        List<LfAction> lfActions = connectivityAnalysisResult.getOperatorStrategy() != null ? connectivityAnalysisResult.getOperatorStrategy().getActions() : Collections.emptyList();

        List<ComputedContingencyElement> contingencyElements = contingency.getBranchIdsToOpen().keySet().stream()
                .filter(element -> !elementsToReconnect.contains(element))
                .map(connectivityBreakAnalysisResults.contingencyElementByBranch()::get)
                .toList();
        List<ComputedElement> actionElements = lfActions.stream()
                .map(woodburyContext.actionElementsByLfAction::get)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(actionElement -> !elementsToReconnect.contains(actionElement.getLfElement().getId()))
                .toList();

        boolean injectionLost = !contingency.getGeneratorIdsToLose().isEmpty()
                || !contingency.getLoadIdsToLose().isEmpty()
                || !connectivityAnalysisResult.getHvdcsWithoutPower().isEmpty();
        boolean phaseShifterLost = contingencyElements.stream().anyMatch(element -> element.getLfBranch().hasPhaseControllerCapability());

        double[] states;
        if (injectionLost || phaseShifterLost || !disabledBuses.isEmpty() || !lfActions.isEmpty()) {
            if (injectionLost) {
                // only process the power shifts due to the loss of loads, generators, and HVDCs
                // the loss of buses and phase shifts are taken into account by the load flow, with the disabled network
                connectivityAnalysisResult.toLfContingency()
                        .ifPresent(lfContingency -> lfContingency.processLostPowerChanges(parameters.getBalanceType(), false));
            }
            DisabledNetwork disabledNetwork = new DisabledNetwork(disabledBuses, getDisabledBranches(loadFlowContext.getNetwork(), connectivityAnalysisResult));
            states = WoodburyEngine.runDcLoadFlowWithModifiedTargetVector(loadFlowContext, disabledNetwork, lfActions, reportNode);
            // the load flow also modifies the network, to distribute the slack and to apply the actions on injections
            woodburyContext.networkState.restore();
        } else {
            states = woodburyContext.preContingencyStateVector.get().clone();
        }

        new WoodburyEngine(parameters.getEquationSystemCreationParameters(), contingencyElements, connectivityBreakAnalysisResults.contingenciesStates(),
                actionElements, woodburyContext.actionsStates)
                .toPostContingencyAndOperatorStrategyStates(states);
        return states;
    }

    /**
     * Get the branches disabled due to the contingency, the operator strategy or the connectivity loss.
     * Note that branches with one side opened are considered as disabled.
     */
    private static Set<LfBranch> getDisabledBranches(LfNetwork lfNetwork, ConnectivityAnalysisResult connectivityAnalysisResult) {
        Set<LfBranch> disabledBranches = connectivityAnalysisResult.getPropagatedContingency().getBranchIdsToOpen().keySet().stream()
                .map(lfNetwork::getBranchById)
                .collect(Collectors.toSet());
        disabledBranches.addAll(connectivityAnalysisResult.getPartialDisabledBranches());
        return disabledBranches;
    }

    /**
     * Update the network with calculated states, then apply the contingency.
     */
    private static void updateNetworkAndApplyContingency(WoodburyContext woodburyContext, double[] states, LfContingency lfContingency) {
        DcLoadFlowContext loadFlowContext = woodburyContext.dcLoadFlowContext;
        LfNetwork lfNetwork = loadFlowContext.getNetwork();
        loadFlowContext.getEquationSystem().getStateVector().set(states);
        // only update bus angles: phase shifts are fixed by the tap positions, as phase control is off in fast DC
        loadFlowContext.getEquationSystem().getIndex().getSortedVariablesToFind().stream()
                .filter(variable -> variable.getType() == DcVariableType.BUS_PHI)
                .forEach(variable -> lfNetwork.getBus(variable.getElementNum()).setAngle(states[variable.getRow()]));
        // AC quantities are not updated, as they are not used and not restored after each contingency
        lfContingency.apply(loadFlowContext.getParameters().getBalanceType(), false);
    }

    // no zero impedance branch in fast DC mode (min impedance enforced): only branch evaluables are read
    private static NetworkStateBranchFlows createNetworkStateBranchFlows(DcLoadFlowContext context) {
        return new NetworkStateBranchFlows(LoadFlowModel.DC, context.getParameters().getEquationSystemCreationParameters().getDcPowerFactor());
    }

    /**
     * Returns the post contingency result associated to given contingency and post contingency states.
     */
    private PostContingencyResult computePostContingencyResultFromPostContingencyStates(WoodburyContext woodburyContext, Contingency contingency, LfContingency lfContingency,
                                                                                        LimitViolationManager preContingencyLimitViolationManager,
                                                                                        PreContingencyNetworkResult preContingencyNetworkResult,
                                                                                        double[] postContingencyStates, Predicate<LfBranch> isBranchDisabledDueToContingency) {
        DcLoadFlowContext loadFlowContext = woodburyContext.dcLoadFlowContext;
        LfNetwork lfNetwork = loadFlowContext.getNetwork();

        // update network state with post contingency states
        updateNetworkAndApplyContingency(woodburyContext, postContingencyStates, lfContingency);

        // update post contingency network result
        var postContingencyNetworkResult = new PostContingencyNetworkResult(lfNetwork, monitorIndex, woodburyContext.createResultExtension,
                preContingencyNetworkResult, contingency, woodburyContext.modifiedMonitoredElementsParameters());
        NetworkStateBranchFlows branchFlows = createNetworkStateBranchFlows(loadFlowContext);
        postContingencyNetworkResult.update(isBranchDisabledDueToContingency, branchFlows);

        // detect violations
        var postContingencyLimitViolationManager = new LimitViolationManager(preContingencyLimitViolationManager, woodburyContext.limitScalings, woodburyContext.violationsParameters);
        postContingencyLimitViolationManager.detectViolations(lfNetwork, isBranchDisabledDueToContingency, branchFlows);

        // connectivity result due to the contingency
        var connectivityResult = new ConnectivityResult(
                lfContingency.getCreatedSynchronousComponentsCount(), 0,
                lfContingency.getDisconnectedLoadActivePower() * PerUnit.SB,
                lfContingency.getDisconnectedGenerationActivePower() * PerUnit.SB,
                lfContingency.getDisconnectedElementIds());

        return new PostContingencyResult(
                contingency,
                PostContingencyComputationStatus.CONVERGED,
                new LimitViolationsResult(postContingencyLimitViolationManager.getLimitViolations()),
                new NetworkResult(postContingencyNetworkResult.getBranchResults(),
                postContingencyNetworkResult.getBusResults(),
                postContingencyNetworkResult.getThreeWindingsTransformerResults()),
                connectivityResult,
                Double.NaN, // TODO: report distributed active power in Fast DC SA
                postContingencyNetworkResult.getChangedPhaseTapChangers().values().stream().toList()
        );
    }

    /**
     * Returns the operator strategy result associated to the given post contingency and post operator strategy states.
     */
    private OperatorStrategyResult computeOperatorStrategyResultFromPostContingencyAndOperatorStrategyStates(WoodburyContext woodburyContext,
                                                                                                             LfContingency lfContingency,
                                                                                                             OperatorStrategy operatorStrategy,
                                                                                                             List<LfAction> operatorStrategyLfActions,
                                                                                                             LimitViolationManager preContingencyLimitViolationManager,
                                                                                                             Contingency contingency,
                                                                                                             PreContingencyNetworkResult preContingencyNetworkResult,
                                                                                                             double[] postContingencyAndOperatorStrategyStates,
                                                                                                             Predicate<LfBranch> isBranchDisabledDueToContingency) {
        DcLoadFlowContext loadFlowContext = woodburyContext.dcLoadFlowContext;
        LfNetwork lfNetwork = loadFlowContext.getNetwork();

        // update network state with post contingency and post operator strategy states, and apply modifications to compute results
        updateNetworkAndApplyContingency(woodburyContext, postContingencyAndOperatorStrategyStates, lfContingency);
        LfActionUtils.applyListOfActions(operatorStrategyLfActions, lfNetwork, lfContingency, loadFlowContext.getParameters().getNetworkParameters());

        // update network result
        var postActionsNetworkResult = new PostContingencyNetworkResult(lfNetwork, monitorIndex, woodburyContext.createResultExtension,
                preContingencyNetworkResult, contingency, woodburyContext.modifiedMonitoredElementsParameters);
        NetworkStateBranchFlows branchFlows = createNetworkStateBranchFlows(loadFlowContext);
        postActionsNetworkResult.update(isBranchDisabledDueToContingency, branchFlows);

        // detect violations
        var postActionsViolationManager = new LimitViolationManager(preContingencyLimitViolationManager,
                woodburyContext.limitScalings, woodburyContext.violationsParameters);
        postActionsViolationManager.detectViolations(lfNetwork, isBranchDisabledDueToContingency, branchFlows);

        return new OperatorStrategyResult(operatorStrategy,
            List.of(
                new OperatorStrategyResult.ConditionalActionsResult(
                    operatorStrategy.getId(), PostContingencyComputationStatus.CONVERGED,
                    new LimitViolationsResult(postActionsViolationManager.getLimitViolations()),
                    new NetworkResult(postActionsNetworkResult.getBranchResults(),
                        postActionsNetworkResult.getBusResults(),
                        postActionsNetworkResult.getThreeWindingsTransformerResults()),
                    Double.NaN) // TODO: report distributed active power in Fast DC SA
            )
        );
    }

    /**
     * Add the post contingency and operator strategy results, associated to given connectivity analysis result, in given security analysis simulation results.
     *
     * @param woodburyContext the context in which the security analysis is conducted.
     */
    private void addPostContingencyAndOperatorStrategyResults(WoodburyContext woodburyContext, ConnectivityAnalysisResult connectivityAnalysisResult,
                                                              SecurityAnalysisSimulationResults securityAnalysisSimulationResults) {
        // process results only if contingency impacts the network
        connectivityAnalysisResult.toLfContingency()
            .ifPresent(lfContingency -> processContingency(woodburyContext, connectivityAnalysisResult, securityAnalysisSimulationResults, lfContingency));
    }

    private void processContingency(WoodburyContext woodburyContext, ConnectivityAnalysisResult connectivityAnalysisResult,
                                    SecurityAnalysisSimulationResults securityAnalysisSimulationResults,
                                    LfContingency lfContingency) {

        DcLoadFlowContext dcLoadFlowContext = woodburyContext.dcLoadFlowContext;
        LfNetwork lfNetwork = dcLoadFlowContext.getNetwork();

        Contingency contingency = connectivityAnalysisResult.getPropagatedContingency().getContingency();
        ReportNode postContSimReportNode = LfReports.createPostContingencySimulation(lfNetwork.getReportNode(), contingency.getId());
        lfNetwork.setReportNode(postContSimReportNode);

        // predicate to determine if a branch is disabled or not due to the contingency
        // note that branches with one side opened due to the contingency are considered as disabled
        Predicate<LfBranch> isBranchDisabled = branch -> lfContingency.getDisabledNetwork().getBranchesStatus().containsKey(branch);

        logPostContingencyStart(lfNetwork, lfContingency);
        Stopwatch stopwatch = Stopwatch.createStarted();

        double[] postContingencyStates = calculatePostContingencyAndOperatorStrategyStates(woodburyContext, connectivityAnalysisResult);
        PostContingencyResult postContingencyResult = computePostContingencyResultFromPostContingencyStates(woodburyContext, contingency, lfContingency,
            securityAnalysisSimulationResults.preContingencyLimitViolationManager, securityAnalysisSimulationResults.preContingencyNetworkResult, postContingencyStates, isBranchDisabled);

        stopwatch.stop();
        logPostContingencyEnd(lfNetwork, lfContingency, stopwatch);
        securityAnalysisSimulationResults.postContingencyResults.add(postContingencyResult);

        // restore pre contingency network state for next calculation
        woodburyContext.networkState.restore();

        List<Indexed<OperatorStrategy>> operatorStrategiesForThisContingency = woodburyContext.operatorStrategiesByContingencyId.get(contingency.getId());
        if (operatorStrategiesForThisContingency != null) {
            for (Indexed<OperatorStrategy> operatorStrategy : operatorStrategiesForThisContingency) {
                ReportNode osSimReportNode = LfReports.createOperatorStrategySimulation(postContSimReportNode, operatorStrategy.value().getId());
                lfNetwork.setReportNode(osSimReportNode);

                // get the actions associated to the operator strategy
                List<String> actionIds = checkCondition(operatorStrategy.value(), postContingencyResult.getLimitViolationsResult(), lfNetwork);
                List<LfAction> operatorStrategyLfActions = actionIds.stream()
                    .map(woodburyContext.lfActionById::get)
                    .filter(Objects::nonNull)
                    .toList();
                LfOperatorStrategy lfOperatorStrategy = new LfOperatorStrategy(operatorStrategy, operatorStrategyLfActions);

                logActionStart(lfNetwork, operatorStrategy.value());
                stopwatch = Stopwatch.createStarted();

                // operator strategy actions might have changed the post contingency connectivity results
                ConnectivityBreakAnalysisResults connectivityBreakAnalysisResults = woodburyContext.connectivityBreakAnalysisResults;
                ConnectivityAnalysisResult postContingencyAndOperatorStrategyConnectivityAnalysisResult = ConnectivityBreakAnalysis
                    .processPostContingencyAndPostOperatorStrategyConnectivityAnalysisResult(dcLoadFlowContext, connectivityAnalysisResult,
                        connectivityBreakAnalysisResults.contingencyElementByBranch(), connectivityBreakAnalysisResults.contingenciesStates(),
                        lfOperatorStrategy, woodburyContext.actionElementsByLfAction, woodburyContext.actionsStates);

                Set<LfBranch> disabledBranches = getDisabledBranches(lfNetwork, postContingencyAndOperatorStrategyConnectivityAnalysisResult);

                double[] postContingencyAndOperatorStrategyStates = calculatePostContingencyAndOperatorStrategyStates(woodburyContext,
                    postContingencyAndOperatorStrategyConnectivityAnalysisResult);
                OperatorStrategyResult operatorStrategyResult = computeOperatorStrategyResultFromPostContingencyAndOperatorStrategyStates(woodburyContext,
                    lfContingency, operatorStrategy.value(), operatorStrategyLfActions,
                    securityAnalysisSimulationResults.preContingencyLimitViolationManager, contingency, securityAnalysisSimulationResults.preContingencyNetworkResult,
                    postContingencyAndOperatorStrategyStates, disabledBranches::contains);
                securityAnalysisSimulationResults.operatorStrategyResults.add(operatorStrategyResult);

                stopwatch.stop();
                logActionEnd(lfNetwork, operatorStrategy.value(), stopwatch);

                // restore pre contingency network state for next calculation
                woodburyContext.networkState.restore();
            }
        }
    }

    @Override
    protected void checkSupportedActions(List<Action> actions) {
        Actions.checkWoodburySupported(network, actions);
    }

    @Override
    protected SecurityAnalysisResult runSimulations(LfNetwork lfNetwork, List<PropagatedContingency> propagatedContingencies, DcLoadFlowParameters dcParameters,
                                                    SecurityAnalysisParameters securityAnalysisParameters, List<OperatorStrategy> operatorStrategies,
                                                    List<Action> actions, List<LimitScaling> limitScalings, ContingencyActivePowerLossDistribution contingencyActivePowerLossDistribution) {
        // DC security analysis does not support AC-DC networks.
        // Therefore, we can also assume that lfNetwork contains only one synchronous network

        Map<String, Action> actionsById = Actions.indexById(actions);
        Map<String, List<Indexed<OperatorStrategy>>> operatorStrategiesByContingencyId =
                OperatorStrategies.indexByContingencyId(propagatedContingencies, operatorStrategies, actionsById, true);
        Set<Action> neededActions = OperatorStrategies.getNeededActions(operatorStrategiesByContingencyId, actionsById);
        Map<String, LfAction> lfActionById = LfActionUtils.createLfActions(lfNetwork, neededActions, network); // only convert needed actions

        OpenSecurityAnalysisParameters openSecurityAnalysisParameters = OpenSecurityAnalysisParameters.getOrDefault(securityAnalysisParameters);
        boolean createResultExtension = openSecurityAnalysisParameters.isCreateResultExtension();

        try (DcLoadFlowContext context = new DcLoadFlowContext(lfNetwork, dcParameters, false);
             TrackedDcNetworkState networkState = new TrackedDcNetworkState(lfNetwork)) {
            ReportNode networkReportNode = lfNetwork.getReportNode();
            ReportNode preContSimReportNode = LfReports.createPreContingencySimulation(networkReportNode);
            lfNetwork.setReportNode(preContSimReportNode);

            // prepare contingencies for connectivity analysis and Woodbury engine
            // note that contingencies on branches connected only on one side are removed,
            // this is a difference with dc security analysis
            cleanContingencies(lfNetwork, propagatedContingencies);

            // compute the pre-contingency states
            double[] preContingencyStates = WoodburyEngine.runDcLoadFlowWithModifiedTargetVector(context, new DisabledNetwork(), reportNode);
            // set pre contingency angle states as state vector of equation system
            context.getEquationSystem().getStateVector().set(preContingencyStates);

            // Update network voltages with pre contingency states
            updateNetwork(lfNetwork, context.getEquationSystem(), preContingencyStates);
            if (context.getParameters().isSetVToNan()) {
                for (LfBus bus : lfNetwork.getBuses()) {
                    bus.setV(Double.NaN);
                }
            }

            // update network result
            var preContingencyNetworkResult = new PreContingencyNetworkResult(lfNetwork, monitorIndex, createResultExtension);
            NetworkStateBranchFlows branchFlows = createNetworkStateBranchFlows(context);
            preContingencyNetworkResult.update(branchFlows);

            // detect violations
            var preContingencyLimitViolationManager = new LimitViolationManager(limitScalings);
            preContingencyLimitViolationManager.detectViolations(lfNetwork, branchFlows);

            // compute states with +1 -1 to model the contingencies and run connectivity analysis
            ConnectivityBreakAnalysisResults connectivityBreakAnalysisResults = ConnectivityBreakAnalysis.run(context, propagatedContingencies);

            // the map is indexed by lf actions as different kind of actions can be given on the same branch
            Map<LfAction, List<ComputedElement>> actionElementsIndexByLfAction = ComputedElement.createActionElementsIndexByLfAction(lfActionById, context.getEquationSystem(),
                    context.getParameters().getEquationSystemCreationParameters());

            // compute states with +1 -1 to model the actions in Woodbury engine
            // note that the number of columns in the matrix depends on the number of distinct branches affected by the action elements
            DenseMatrix actionsStates = ComputedElement.calculateElementsStates(context, actionElementsIndexByLfAction.values().stream().flatMap(Collection::stream).toList());

            // save base state for later restoration after each contingency/action
            // only modified elements are restored, as restoring the whole network takes longer than calculating the states
            networkState.save();

            WoodburyContext woodburyContext = new WoodburyContext(context, networkState, new StateVector(preContingencyStates), connectivityBreakAnalysisResults,
                    actionElementsIndexByLfAction, actionsStates, operatorStrategiesByContingencyId, lfActionById, createResultExtension,
                    securityAnalysisParameters.getIncreasedViolationsParameters(), limitScalings,
                    securityAnalysisParameters.getModifiedMonitoredElementsParameters());

            List<PostContingencyResult> postContingencyResults = new ArrayList<>();
            List<OperatorStrategyResult> operatorStrategyResults = new ArrayList<>();
            SecurityAnalysisSimulationResults securityAnalysisSimulationResults = new SecurityAnalysisSimulationResults(preContingencyNetworkResult,
                preContingencyLimitViolationManager, postContingencyResults, operatorStrategyResults);

            LOGGER.info("Processing post contingency results for contingencies with no connectivity break");
            connectivityBreakAnalysisResults.nonBreakingConnectivityAnalysisResults().forEach(connectivityAnalysisResult ->
                addPostContingencyAndOperatorStrategyResults(woodburyContext, connectivityAnalysisResult, securityAnalysisSimulationResults));

            LOGGER.info("Processing post contingency results for contingencies breaking connectivity");
            connectivityBreakAnalysisResults.connectivityBreakingAnalysisResults().forEach(connectivityAnalysisResult ->
                addPostContingencyAndOperatorStrategyResults(woodburyContext, connectivityAnalysisResult, securityAnalysisSimulationResults));

            // calculated angles have not been restored after each contingency
            networkState.restoreAll();

            return new SecurityAnalysisResult(
                    new PreContingencyResult(LoadFlowResult.ComponentResult.Status.CONVERGED,
                            new LimitViolationsResult(preContingencyLimitViolationManager.getLimitViolations()),
                            new NetworkResult(preContingencyNetworkResult.getBranchResults(), preContingencyNetworkResult.getBusResults(),
                            preContingencyNetworkResult.getThreeWindingsTransformerResults()),
                            Double.NaN), // TODO: report distributed active power in Fast DC SA
                            postContingencyResults, operatorStrategyResults);
        }
    }
}
