/**
 * Copyright (c) 2026, Elia Group (https://www.eliagroup.eu)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openstateestimation.util;

import com.powsybl.commons.report.ReportNode;
import com.powsybl.commons.report.ReportNodeAdder;
import com.powsybl.commons.report.TypedValue;
import com.powsybl.stateestimation.StateEstimationResult.ComponentResult.Status;

/**
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
public final class StateEstimationReports {

    private static final String BUS_COUNT = "busCount";

    private static final String COUNT = "count";

    private static final String ISLAND_NUMBER = "islandNumber";

    private static final String STATUS = "status";

    private static final String ITERATION_COUNT = "iterationCount";

    private static final String OBJECTIVE_FUNCTION_VALUE = "objectiveFunctionValue";

    private StateEstimationReports() {
    }

    public static ReportNode createStateEstimationReporter(ReportNode reportNode, String networkId) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimation")
                .withUntypedValue("networkId", networkId)
                .add();
    }

    public static ReportNode createObservabilityAnalysisReporter(ReportNode reportNode, String networkId) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.observabilityAnalysis")
                .withUntypedValue("networkId", networkId)
                .add();
    }

    public static ReportNode reportMeasurementAggregation(ReportNode reportNode, int lfMeasurementCount, int iidmMeasurementCount) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationMeasurementAggregation")
                .withUntypedValue("lfMeasurementCount", lfMeasurementCount)
                .withUntypedValue("iidmMeasurementCount", iidmMeasurementCount)
                .withSeverity(TypedValue.INFO_SEVERITY)
                .add();
    }

    public static void reportIgnoredMeasurements(ReportNode reportNode, int count, String reason) {
        newCountReportNode(reportNode, "olf.stateEstimationIgnoredMeasurements", count, TypedValue.WARN_SEVERITY)
                .withUntypedValue("reason", reason)
                .add();
    }

    public static void reportMergedMeasurements(ReportNode reportNode, int count) {
        newCountReportNode(reportNode, "olf.stateEstimationMergedMeasurements", count, TypedValue.INFO_SEVERITY).add();
    }

    public static void reportMeasurementsSummedIntoBusInjections(ReportNode reportNode, int count) {
        newCountReportNode(reportNode, "olf.stateEstimationMeasurementsSummedIntoBusInjections", count, TypedValue.INFO_SEVERITY).add();
    }

    public static void reportZeroInjections(ReportNode reportNode, int count) {
        newCountReportNode(reportNode, "olf.stateEstimationZeroInjections", count, TypedValue.INFO_SEVERITY).add();
    }

    private static ReportNodeAdder newCountReportNode(ReportNode reportNode, String messageTemplate, int count, TypedValue severity) {
        return reportNode.newReportNode()
                .withMessageTemplate(messageTemplate)
                .withUntypedValue(COUNT, count)
                .withSeverity(severity);
    }

    public static ReportNode reportIteration(ReportNode reportNode, int iteration, double objectiveFunctionValue,
                                             double largestStateChange, String variableType, String busId) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationIteration")
                .withUntypedValue("iteration", iteration)
                .withUntypedValue(OBJECTIVE_FUNCTION_VALUE, objectiveFunctionValue)
                .withUntypedValue("largestStateChange", largestStateChange)
                .withUntypedValue("variableType", variableType)
                .withUntypedValue("busId", busId)
                .withSeverity(TypedValue.TRACE_SEVERITY)
                .add();
    }

    public static ReportNode reportObservability(ReportNode reportNode, int observableBusCount, int busCount, int observableIslandCount,
                                                 int unobservableBranchCount, boolean fullyObservable) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationObservability")
                .withUntypedValue("observableBusCount", observableBusCount)
                .withUntypedValue(BUS_COUNT, busCount)
                .withUntypedValue("observableIslandCount", observableIslandCount)
                .withUntypedValue("unobservableBranchCount", unobservableBranchCount)
                .withSeverity(fullyObservable ? TypedValue.INFO_SEVERITY : TypedValue.WARN_SEVERITY)
                .add();
    }

    public static void reportMeasurementsNotUsed(ReportNode reportNode, int count) {
        newCountReportNode(reportNode, "olf.stateEstimationMeasurementsNotUsed", count, TypedValue.WARN_SEVERITY).add();
    }

    public static ReportNode reportObservableIsland(ReportNode reportNode, int islandNumber, int busCount) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationObservableIsland")
                .withUntypedValue(ISLAND_NUMBER, islandNumber)
                .withUntypedValue(BUS_COUNT, busCount)
                .withSeverity(TypedValue.TRACE_SEVERITY)
                .add();
    }

    public static void reportIslandNotEstimated(ReportNode reportNode, int islandNumber, int busCount, String status, String statusText) {
        ReportNode islandNode = reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationIslandNotEstimated")
                .withUntypedValue(ISLAND_NUMBER, islandNumber)
                .withUntypedValue(BUS_COUNT, busCount)
                .withUntypedValue(STATUS, status)
                .withSeverity(TypedValue.WARN_SEVERITY)
                .add();
        if (!statusText.isEmpty()) {
            islandNode.newReportNode()
                    .withMessageTemplate("olf.stateEstimationStatusText")
                    .withUntypedValue("statusText", statusText)
                    .withSeverity(TypedValue.WARN_SEVERITY)
                    .add();
        }
    }

    public static ReportNode reportSynchronousComponent(ReportNode reportNode, int synchronousComponentNumber) {
        return reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationSynchronousComponent")
                .withUntypedValue("synchronousComponentNumber", synchronousComponentNumber)
                .withSeverity(TypedValue.INFO_SEVERITY)
                .add();
    }

    public static void reportStepSize(ReportNode reportNode, double stepSize, double maxStep) {
        reportNode.newReportNode()
                .withMessageTemplate("olf.stateEstimationStepSize")
                .withUntypedValue("stepSize", stepSize)
                .withUntypedValue("maxStep", maxStep)
                .withSeverity(TypedValue.INFO_SEVERITY)
                .add();
    }

    public static ReportNode reportStateEstimationCompletion(ReportNode reportNode, Status status, int iterationCount,
                                                       double objectiveFunctionValue, String statusText) {
        boolean estimated = status == Status.ESTIMATED;
        TypedValue severity = estimated ? TypedValue.INFO_SEVERITY : TypedValue.ERROR_SEVERITY;
        ReportNodeAdder adder = reportNode.newReportNode()
                .withMessageTemplate(estimated ? "olf.stateEstimationCompleteWithSuccess" : "olf.stateEstimationCompleteWithError")
                .withUntypedValue(STATUS, status.name())
                .withUntypedValue(ITERATION_COUNT, iterationCount)
                .withSeverity(severity);
        if (estimated) {
            // the state of a run with another status is not an estimate, so its objective function value is not reported
            adder.withUntypedValue(OBJECTIVE_FUNCTION_VALUE, objectiveFunctionValue);
        }
        ReportNode completionReportNode = adder.add();
        if (!statusText.isEmpty()) {
            completionReportNode.newReportNode()
                    .withMessageTemplate("olf.stateEstimationStatusText")
                    .withUntypedValue("statusText", statusText)
                    .withSeverity(severity)
                    .add();
        }
        return completionReportNode;
    }
}
