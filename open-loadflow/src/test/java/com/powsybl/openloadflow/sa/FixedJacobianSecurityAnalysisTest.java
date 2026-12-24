/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openloadflow.sa;

import com.powsybl.contingency.BranchContingency;
import com.powsybl.contingency.Contingency;
import com.powsybl.contingency.GeneratorContingency;
import com.powsybl.contingency.LoadContingency;
import com.powsybl.ieeecdf.converter.IeeeCdfNetworkFactory;
import com.powsybl.iidm.network.Identifiable;
import com.powsybl.iidm.network.Network;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.na.test.CommonTestConfig;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.security.SecurityAnalysisResult;
import com.powsybl.security.results.BranchResult;
import com.powsybl.security.results.BusResult;
import com.powsybl.security.results.NetworkResult;
import com.powsybl.security.results.PostContingencyResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Check that security analysis results do not depend on the {@code fixedJacobian} parameter.
 *
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
class FixedJacobianSecurityAnalysisTest extends AbstractOpenSecurityAnalysisTest {

    FixedJacobianSecurityAnalysisTest(CommonTestConfig commonTestConfig) {
        super(commonTestConfig);
    }

    private static List<Contingency> createContingencies(Network network) {
        List<Contingency> contingencies = new ArrayList<>();
        network.getBranchStream().map(Identifiable::getId).sorted()
                .forEach(id -> contingencies.add(new Contingency(id, new BranchContingency(id))));
        network.getGeneratorStream().map(Identifiable::getId).sorted()
                .forEach(id -> contingencies.add(new Contingency(id, new GeneratorContingency(id))));
        network.getLoadStream().map(Identifiable::getId).sorted()
                .forEach(id -> contingencies.add(new Contingency(id, new LoadContingency(id))));
        return contingencies;
    }

    private SecurityAnalysisResult run(Supplier<Network> networkSupplier, boolean fixedJacobian) {
        Network network = networkSupplier.get();
        LoadFlowParameters parameters = new LoadFlowParameters()
                .setUseReactiveLimits(true)
                .setDistributedSlack(true);
        OpenLoadFlowParameters.create(parameters)
                .setFixedJacobian(fixedJacobian);
        return runSecurityAnalysis(network, createContingencies(network), createNetworkMonitors(network), parameters);
    }

    private static void compare(NetworkResult expected, NetworkResult actual, String context) {
        assertEquals(expected.getBusResults().size(), actual.getBusResults().size(), context);
        for (BusResult expectedBusResult : expected.getBusResults()) {
            BusResult busResult = actual.getBusResult(expectedBusResult.getBusId());
            assertEquals(expectedBusResult.getV(), busResult.getV(), 1e-6, context);
            assertEquals(expectedBusResult.getAngle(), busResult.getAngle(), 1e-6, context);
        }
        assertEquals(expected.getBranchResults().size(), actual.getBranchResults().size(), context);
        for (BranchResult expectedBranchResult : expected.getBranchResults()) {
            BranchResult branchResult = actual.getBranchResult(expectedBranchResult.getBranchId());
            assertEquals(expectedBranchResult.getP1(), branchResult.getP1(), 1e-6, context);
            assertEquals(expectedBranchResult.getQ1(), branchResult.getQ1(), 1e-6, context);
        }
    }

    private void test(Supplier<Network> networkSupplier) {
        SecurityAnalysisResult expected = run(networkSupplier, false);
        SecurityAnalysisResult actual = run(networkSupplier, true);
        assertEquals(expected.getPreContingencyResult().getStatus(), actual.getPreContingencyResult().getStatus());
        compare(expected.getPreContingencyResult().getNetworkResult(), actual.getPreContingencyResult().getNetworkResult(), "pre-contingency");
        assertFalse(expected.getPostContingencyResults().isEmpty());
        assertEquals(expected.getPostContingencyResults().size(), actual.getPostContingencyResults().size());
        for (int i = 0; i < expected.getPostContingencyResults().size(); i++) {
            PostContingencyResult expectedPostContingencyResult = expected.getPostContingencyResults().get(i);
            PostContingencyResult postContingencyResult = actual.getPostContingencyResults().get(i);
            String contingencyId = expectedPostContingencyResult.getContingency().getId();
            assertEquals(contingencyId, postContingencyResult.getContingency().getId());
            assertEquals(expectedPostContingencyResult.getStatus(), postContingencyResult.getStatus(), contingencyId);
            assertEquals(expectedPostContingencyResult.getConnectivityResult().getDisconnectedElements(),
                         postContingencyResult.getConnectivityResult().getDisconnectedElements(), contingencyId);
            compare(expectedPostContingencyResult.getNetworkResult(), postContingencyResult.getNetworkResult(), contingencyId);
        }
    }

    @Test
    void testIeee14() {
        test(IeeeCdfNetworkFactory::create14);
    }

    @Test
    void testIeee118() {
        test(IeeeCdfNetworkFactory::create118);
    }
}
