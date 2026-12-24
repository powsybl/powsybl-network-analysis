/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.network.Country;
import org.apache.commons.math3.stat.descriptive.rank.Percentile;
import org.jgrapht.Graph;

import java.util.*;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public class MostMeshedSlackBusSelector extends AbstractSlackBusSelector {

    // representative of a zero impedance network: highest nominal V, then smallest id
    private static final Comparator<LfBus> REPRESENTATIVE_ORDER = Comparator.comparingDouble(LfBus::getNominalV)
            .reversed()
            .thenComparing(LfBus::getId);

    public static final double MAX_NOMINAL_VOLTAGE_PERCENTILE_DEFAULT_VALUE = 95;

    private final double maxNominalVoltagePercentile;

    private final LoadFlowModel loadFlowModel;

    public MostMeshedSlackBusSelector() {
        this(MAX_NOMINAL_VOLTAGE_PERCENTILE_DEFAULT_VALUE, Collections.emptySet(), LoadFlowModel.AC);
    }

    public MostMeshedSlackBusSelector(double maxNominalVoltagePercentile, Set<Country> countries) {
        this(maxNominalVoltagePercentile, countries, LoadFlowModel.AC);
    }

    public MostMeshedSlackBusSelector(double maxNominalVoltagePercentile, Set<Country> countries, LoadFlowModel loadFlowModel) {
        super(countries);
        this.maxNominalVoltagePercentile = maxNominalVoltagePercentile;
        this.loadFlowModel = Objects.requireNonNull(loadFlowModel);
    }

    /**
     * Filter the input list to retain only buses that are non-fictitious
     * and inside the country set (if non-empty).
     * Buses that are inside a zero impedance network are grouped together,
     * and only one of them is retained (the one with the highest nominal voltage).
     *
     * @param buses initial candidates buses.
     * @return filtered candidates buses.
     */
    private List<LfBus> getCandidateBuses(List<LfBus> buses) {
        // create zero impedance networks if needed
        buses.getFirst().getNetwork().getZeroImpedanceNetworks(loadFlowModel);

        // store for each zero impedance network, the bus with the highest nominal V
        Map<LfZeroImpedanceNetwork, LfBus> representatives = new HashMap<>();
        List<LfBus> candidates = new ArrayList<>();
        for (LfBus bus : buses) {
            if (bus.isFictitious() || !filterByCountry(bus)) {
                continue;
            }

            LfZeroImpedanceNetwork zin = bus.getZeroImpedanceNetwork(loadFlowModel);
            if (zin == null) {
                candidates.add(bus);
            } else {
                representatives.merge(zin, bus, BinaryOperator.minBy(REPRESENTATIVE_ORDER));
            }
        }
        candidates.addAll(representatives.values());

        return candidates;
    }

    /**
     * The degree of a zero impedance network is the number of impedant branches connected at
     * both sides with exactly one endpoint in the zero impedance network.
     *
     * @param zin the zero impedance network whose degree is to be returned.
     * @return the degree of network.
     */
    private int getZeroImpedanceNetworkDegree(LfZeroImpedanceNetwork zin) {
        Graph<LfBus, LfBranch> graph = zin.getGraph();
        long size = graph.vertexSet().stream()
                .flatMap(bus -> bus.getBranches().stream())
                .filter(branch -> !branch.isZeroImpedance(loadFlowModel)
                        && branch.isConnectedAtBothSides()
                        && !(graph.containsVertex(branch.getBus1()) && graph.containsVertex(branch.getBus2())))
                .count();
        return (int) size;
    }

    private int getBranchCountConnectedAtBothSides(LfBus bus, Map<LfZeroImpedanceNetwork, Integer> zinDegrees) {
        LfZeroImpedanceNetwork zeroImpedanceNetwork = bus.getZeroImpedanceNetwork(loadFlowModel);

        if (zeroImpedanceNetwork == null) {
            return (int) bus.getBranches().stream().filter(LfBranch::isConnectedAtBothSides).count();
        } else {
            return zinDegrees.computeIfAbsent(zeroImpedanceNetwork, this::getZeroImpedanceNetworkDegree);
        }
    }

    @Override
    public SelectedSlackBus select(List<LfBus> buses, int limit) {
        if (buses.isEmpty()) {
            return new SelectedSlackBus(List.of(), "Most meshed bus");
        }

        // get all candidate buses (non-fictitious, filtered by country filter, one per zero impedance network)
        List<LfBus> candidates = getCandidateBuses(buses);

        double[] nominalVoltages = candidates.stream()
                .map(LfBus::getNominalV).mapToDouble(Double::valueOf).toArray();
        double maxNominalV = new Percentile()
                .withEstimationType(Percentile.EstimationType.R_3)
                .evaluate(nominalVoltages, maxNominalVoltagePercentile);

        // select the most meshed bus among candidate buses with the highest nominal voltage
        Map<LfZeroImpedanceNetwork, Integer> zinDegrees = new HashMap<>();
        List<LfBus> slackBuses = candidates.stream()
                .filter(bus -> bus.getNominalV() == maxNominalV)
                .sorted(Comparator.comparingInt((LfBus b) -> getBranchCountConnectedAtBothSides(b, zinDegrees))
                        .thenComparing(Comparator.comparing(LfBus::getId).reversed()).reversed())
                .limit(limit)
                .collect(Collectors.toList());

        return new SelectedSlackBus(slackBuses, "Most meshed bus");
    }
}
