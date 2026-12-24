/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.network.Country;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.commons.math3.stat.descriptive.rank.Percentile;

import java.util.*;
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

    private LfBus getOtherSide(LfBranch branch, LfBus bus) {
        if (branch.getBus1() == bus) {
            return branch.getBus2();
        } else {
            return branch.getBus1();
        }
    }

    private void exploreZeroImpedanceNetwork(LfBus root, ArrayDeque<LfBus> toVisit, Set<LfBus> visited) {
        toVisit.clear();
        toVisit.add(root);

        visited.clear();
        visited.add(root);

        while (!toVisit.isEmpty()) {
            LfBus current = toVisit.poll();

            for (LfBranch branch : current.getBranches()) {
                LfBus dest = getOtherSide(branch, current);
                if (dest == null || branch.isDisabled()) {
                    continue;
                }

                if (branch.isZeroImpedance(loadFlowModel) && visited.add(dest)) {
                    toVisit.push(dest);
                }
            }
        }
    }

    private Pair<LfBus, Integer> computeZeroImpedanceNetworkDegree(Set<LfBus> available, Set<LfBus> zeroImpedanceNetwork) {
        int degree = 0;
        LfBus representative = null;

        for (LfBus bus : zeroImpedanceNetwork) {
            if (!bus.isFictitious() && filterByCountry(bus) && available.contains(bus)) {
                if (representative == null || REPRESENTATIVE_ORDER.compare(representative, bus) >= 0) {
                    representative = bus;
                }
            }

            for (LfBranch branch : bus.getBranches()) {
                if (!branch.isZeroImpedance(loadFlowModel)
                        && branch.isConnectedAtBothSides()
                        && !(zeroImpedanceNetwork.contains(branch.getBus1()) && zeroImpedanceNetwork.contains(branch.getBus2()))) {
                    degree++;
                }
            }
        }

        return Pair.of(representative, degree);
    }

    /**
     * Filter the input list to retain only buses that are non-fictitious
     * and inside the country set (if non-empty).
     * Buses that are inside a zero impedance network are grouped together,
     * and only one of them is retained (the one with the highest nominal voltage).
     *
     * @param buses initial candidates buses.
     * @return filtered candidates buses and for each bus, its degree
     */
    private Map<LfBus, Integer> getCandidateBuses(List<LfBus> buses) {
        Set<LfBus> available = new HashSet<>(buses);

        Set<LfBus> visited = new HashSet<>();
        ArrayDeque<LfBus> toVisit = new ArrayDeque<>();

        Map<LfBus, Integer> candidates = new HashMap<>();
        for (LfBus bus : buses) {
            if (!available.contains(bus) || bus.isFictitious() || !filterByCountry(bus)) {
                continue;
            }

            exploreZeroImpedanceNetwork(bus, toVisit, visited);
            var result = computeZeroImpedanceNetworkDegree(available, visited);
            available.removeAll(visited);
            candidates.put(result.getKey(), result.getValue());
        }

        return candidates;
    }

    @Override
    public SelectedSlackBus select(List<LfBus> buses, int limit) {
        if (buses.isEmpty()) {
            return new SelectedSlackBus(List.of(), "Most meshed bus");
        }

        // get all candidate buses (non-fictitious, filtered by country filter, one per zero impedance network)
        Map<LfBus, Integer> candidates = getCandidateBuses(buses);

        double[] nominalVoltages = candidates.keySet().stream()
                .map(LfBus::getNominalV).mapToDouble(Double::valueOf).toArray();
        double maxNominalV = new Percentile()
                .withEstimationType(Percentile.EstimationType.R_3)
                .evaluate(nominalVoltages, maxNominalVoltagePercentile);

        // select the most meshed bus among candidate buses with the highest nominal voltage
        List<LfBus> slackBuses = candidates.entrySet().stream()
                .filter(entry -> entry.getKey().getNominalV() == maxNominalV)
                .sorted(Map.Entry.<LfBus, Integer>comparingByValue()
                        .thenComparing(Comparator.comparing((Map.Entry<LfBus, Integer> e) -> e.getKey().getId()).reversed()).reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        return new SelectedSlackBus(slackBuses, "Most meshed bus");
    }
}
