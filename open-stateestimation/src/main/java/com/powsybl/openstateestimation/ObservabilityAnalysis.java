/**
 * Copyright (c) 2026, Elia Group (https://www.eliagroup.eu)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openstateestimation;

import com.powsybl.na.equations.ac.AcEquationType;
import com.powsybl.na.network.LfBranch;
import com.powsybl.na.network.LfBus;
import com.powsybl.na.network.LfNetwork;
import com.powsybl.stateestimation.ObservabilityResult.IslandStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Topological observability analysis. It finds the observable islands of a network from the type
 * and the element of each measurement. It does not use the measured values and solves no
 * equations, so its result does not depend on whether an estimation would converge.
 *
 * <p>The analysis uses the decoupling of active power and angles from reactive power and voltage
 * magnitudes, see {@link ObservableIslandSearch}. The section "Observability" of the state
 * estimation documentation lists the measurements and the admittances that the analysis does not
 * use.</p>
 *
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
public final class ObservabilityAnalysis {

    /** The position of the active problem in the list of decoupled problems given to the island search. */
    private static final int ACTIVE = 0;

    private static final int REACTIVE = 1;

    private final LfNetwork network;

    private final List<LfMeasurement> measurements;

    /** The branches that are connected to two different buses. */
    private final List<LfBranch> connectedBranches = new ArrayList<>();

    /** Per branch of the network, its position in {@code connectedBranches}, or -1. */
    private final int[] connectedBranchIndex;

    /** Per connected branch, the number of its bus at side 1. */
    private final int[] bus1OfBranch;

    private final int[] bus2OfBranch;

    /**
     * Per decoupled problem and per connected branch, the number of flow measurements. The flows at
     * the two sides of a branch count as one quantity, so two such measurements are not critical.
     */
    private final int[][] flowMeasurementCount;

    /** Per decoupled problem and per bus, the number of injection measurements. */
    private final int[][] injectionMeasurementCount;

    /** Per bus, the number of voltage measurements. */
    private final int[] voltageMeasurementCount;

    private final ObservableIslandSearch islandSearch;

    /** Per measurement, whether the estimation of the observable islands uses it. */
    private final boolean[] used;

    private ObservabilityAnalysis(LfNetwork network, List<LfMeasurement> measurements) {
        this.network = network;
        this.measurements = List.copyOf(measurements);
        int busCount = network.getBuses().size();
        connectedBranchIndex = new int[network.getBranches().size()];
        Arrays.fill(connectedBranchIndex, -1);
        for (LfBranch branch : network.getBranches()) {
            if (branch.getBus1() != null && branch.getBus2() != null && branch.getBus1() != branch.getBus2()) {
                connectedBranchIndex[branch.getNum()] = connectedBranches.size();
                connectedBranches.add(branch);
            }
        }
        bus1OfBranch = connectedBranches.stream().mapToInt(branch -> branch.getBus1().getNum()).toArray();
        bus2OfBranch = connectedBranches.stream().mapToInt(branch -> branch.getBus2().getNum()).toArray();

        flowMeasurementCount = new int[2][connectedBranches.size()];
        injectionMeasurementCount = new int[2][busCount];
        voltageMeasurementCount = new int[busCount];
        for (LfMeasurement measurement : this.measurements) {
            int decoupledProblem = decoupledProblemOf(measurement.type());
            int elementNum = measurement.element().getNum();
            switch (measurement.type()) {
                case BUS_TARGET_V -> voltageMeasurementCount[elementNum]++;
                case BUS_TARGET_P, BUS_TARGET_Q -> injectionMeasurementCount[decoupledProblem][elementNum]++;
                default -> {
                    // a current magnitude is not counted, and neither is a measurement on a branch that is open at one end
                    if (decoupledProblem >= 0 && connectedBranchIndex[elementNum] >= 0) {
                        flowMeasurementCount[decoupledProblem][connectedBranchIndex[elementNum]]++;
                    }
                }
            }
        }
        islandSearch = new ObservableIslandSearch(busCount, bus1OfBranch, bus2OfBranch, List.of(
                new ObservableIslandSearch.MeasuredQuantities(toMeasuredFlags(flowMeasurementCount[ACTIVE]),
                        toMeasuredFlags(injectionMeasurementCount[ACTIVE]), null),
                new ObservableIslandSearch.MeasuredQuantities(toMeasuredFlags(flowMeasurementCount[REACTIVE]),
                        toMeasuredFlags(injectionMeasurementCount[REACTIVE]), toMeasuredFlags(voltageMeasurementCount))));
        used = new boolean[this.measurements.size()];
        for (int i = 0; i < used.length; i++) {
            used[i] = isUsed(this.measurements.get(i));
        }
    }

    /**
     * Runs the analysis without searching for the critical measurements.
     *
     * @param network      the network
     * @param measurements the measurements. Only the type and the element of each measurement are used
     * @return the result of the analysis
     */
    public static LfObservabilityResult analyse(LfNetwork network, List<LfMeasurement> measurements) {
        return analyse(network, measurements, false);
    }

    /**
     * @param network                  the network
     * @param measurements             the measurements. Only the type and the element of each measurement
     *                                 are used
     * @param withCriticalMeasurements whether to also search for the critical measurements, which costs
     *                                 one search per measured quantity
     * @return the result of the analysis
     */
    public static LfObservabilityResult analyse(LfNetwork network, List<LfMeasurement> measurements, boolean withCriticalMeasurements) {
        Objects.requireNonNull(network);
        Objects.requireNonNull(measurements);
        return new ObservabilityAnalysis(network, measurements).buildResult(withCriticalMeasurements);
    }

    private LfObservabilityResult buildResult(boolean withCriticalMeasurements) {
        boolean[] busObservable = islandSearch.getNodeObservable();
        List<String> unobservableBranchIds = new ArrayList<>();
        for (int branchIndex = 0; branchIndex < bus1OfBranch.length; branchIndex++) {
            if (!busObservable[bus1OfBranch[branchIndex]] || islandSearch.getBranchBetweenIslands()[branchIndex]) {
                unobservableBranchIds.add(connectedBranches.get(branchIndex).getId());
            }
        }
        return new LfObservabilityResult(network, buildIslands(), unobservableBranchIds, used,
                withCriticalMeasurements ? findCriticalMeasurements() : null);
    }

    private static boolean[] toMeasuredFlags(int[] measurementCounts) {
        boolean[] measured = new boolean[measurementCounts.length];
        for (int i = 0; i < measurementCounts.length; i++) {
            measured[i] = measurementCounts[i] > 0;
        }
        return measured;
    }

    private boolean isUsed(LfMeasurement measurement) {
        boolean[] busObservable = islandSearch.getNodeObservable();
        int elementNum = measurement.element().getNum();
        return switch (measurement.type()) {
            case BUS_TARGET_V -> busObservable[elementNum];
            case BUS_TARGET_P, BUS_TARGET_Q -> busObservable[elementNum] && islandSearch.isInjectionKept(elementNum);
            default -> {
                LfBranch branch = (LfBranch) measurement.element();
                int branchIndex = connectedBranchIndex[elementNum];
                if (branchIndex >= 0) {
                    yield busObservable[bus1OfBranch[branchIndex]] && !islandSearch.getBranchBetweenIslands()[branchIndex];
                }
                LfBus connectedBus = branch.getBus1() != null ? branch.getBus1() : branch.getBus2();
                yield connectedBus != null && busObservable[connectedBus.getNum()];
            }
        };
    }

    /**
     * Per measurement, whether it is critical: its quantity is critical in the island search and no
     * other measurement measures the same quantity. Null where the analysis gives no answer.
     */
    private Boolean[] findCriticalMeasurements() {
        Boolean[] critical = new Boolean[measurements.size()];
        for (int i = 0; i < critical.length; i++) {
            LfMeasurement measurement = measurements.get(i);
            int decoupledProblem = decoupledProblemOf(measurement.type());
            int elementNum = measurement.element().getNum();
            if (!used[i] || decoupledProblem < 0) {
                continue;
            }
            switch (measurement.type()) {
                case BUS_TARGET_V -> critical[i] = islandSearch.getCriticalQuantities(REACTIVE).level()[elementNum]
                        && voltageMeasurementCount[elementNum] == 1;
                case BUS_TARGET_P, BUS_TARGET_Q -> critical[i] = islandSearch.getCriticalQuantities(decoupledProblem).injection()[elementNum]
                        && injectionMeasurementCount[decoupledProblem][elementNum] == 1;
                default -> {
                    int branchIndex = connectedBranchIndex[elementNum];
                    if (branchIndex >= 0) {
                        critical[i] = islandSearch.getCriticalQuantities(decoupledProblem).flow()[branchIndex]
                                && flowMeasurementCount[decoupledProblem][branchIndex] == 1;
                    }
                }
            }
        }
        return critical;
    }

    /** The decoupled problem that a measurement of this type belongs to, or -1 for a current magnitude. */
    private static int decoupledProblemOf(AcEquationType type) {
        return switch (type) {
            case BUS_TARGET_P, BRANCH_TARGET_P1, BRANCH_TARGET_P2 -> ACTIVE;
            case BUS_TARGET_Q, BRANCH_TARGET_Q1, BRANCH_TARGET_Q2, BUS_TARGET_V -> REACTIVE;
            default -> -1;
        };
    }

    /**
     * Builds the islands of the result from the islands of the search. An observable island is kept
     * as it is. Buses that are not observable and that are connected to each other form one island.
     */
    private List<LfObservabilityResult.Island> buildIslands() {
        int[] islandIndexOfBus = indexIslandsOfResult();
        List<List<LfBus>> busesOfIsland = new ArrayList<>();
        for (int busNum = 0; busNum < islandIndexOfBus.length; busNum++) {
            if (islandIndexOfBus[busNum] == busesOfIsland.size()) {
                busesOfIsland.add(new ArrayList<>());
            }
            busesOfIsland.get(islandIndexOfBus[busNum]).add(network.getBus(busNum));
        }
        boolean[] busObservable = islandSearch.getNodeObservable();
        List<LfObservabilityResult.Island> islands = new ArrayList<>(busesOfIsland.size());
        for (List<LfBus> buses : busesOfIsland) {
            LfBus firstBus = buses.get(0);
            boolean observable = busObservable[firstBus.getNum()];
            // the reference bus of an observable island is its first bus that is a reference bus of the network, or else its first bus
            String referenceBusId = observable ? buses.stream().filter(LfBus::isReference).findFirst().orElse(firstBus).getId() : null;
            islands.add(new LfObservabilityResult.Island(islands.size() + 1,
                    observable ? IslandStatus.OBSERVABLE : IslandStatus.NON_OBSERVABLE,
                    buses.stream().map(LfBus::getId).toList(), referenceBusId));
        }
        return islands;
    }

    /** Per bus, the index of its island in the result. The islands are numbered from 0, in the order of their first bus. */
    private int[] indexIslandsOfResult() {
        boolean[] busObservable = islandSearch.getNodeObservable();
        int[] searchIslandOfBus = islandSearch.getIslandIndexOfNode();
        DisjointSets islands = new DisjointSets(busObservable.length);
        int[] firstBusOfSearchIsland = new int[busObservable.length];
        Arrays.fill(firstBusOfSearchIsland, -1);
        for (int bus = 0; bus < busObservable.length; bus++) {
            if (busObservable[bus]) {
                int firstBus = firstBusOfSearchIsland[searchIslandOfBus[bus]];
                if (firstBus < 0) {
                    firstBusOfSearchIsland[searchIslandOfBus[bus]] = bus;
                } else {
                    islands.union(bus, firstBus);
                }
            }
        }
        for (int branchIndex = 0; branchIndex < bus1OfBranch.length; branchIndex++) {
            if (!busObservable[bus1OfBranch[branchIndex]] && !busObservable[bus2OfBranch[branchIndex]]) {
                islands.union(bus1OfBranch[branchIndex], bus2OfBranch[branchIndex]);
            }
        }
        return islands.indexSets();
    }
}
