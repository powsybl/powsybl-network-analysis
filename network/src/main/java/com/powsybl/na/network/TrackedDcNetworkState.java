/*
 * Copyright (c) 2026, Artelys (https://www.artelys.com/)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.network.TwoSides;

import java.util.BitSet;
import java.util.List;
import java.util.Objects;

/**
 * A {@link NetworkState} for DC calculations, able to restore only the elements modified since the last restoration. It
 * is designed for fast DC security analysis, where many contingencies and operator strategies are successively applied
 * to, then removed from, the same base state, and where a full restoration takes longer than the calculation itself.
 *
 * <p>Modified elements are found by listening to the network. {@link #restore()} only restores the attributes used as input
 * of DC calculations. The others are only restored by {@link #restoreAll()}:
 * <ul>
 *     <li>calculated voltages and angles, so {@link #restore()} is not suitable for a calculation starting from those of
 *     the base state;</li>
 *     <li>reactive power, voltage control and shunt attributes;</li>
 *     <li>areas, AC/DC converters and excluded slack buses.</li>
 * </ul>
 *
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
public final class TrackedDcNetworkState implements AutoCloseable {

    private final LfNetwork network;

    private NetworkState networkState;

    private List<BusDcState> busStates;

    // indexed by element num, so that elements are restored in the same order as in a full restoration
    private final BitSet modifiedBuses = new BitSet();

    private final BitSet modifiedBranches = new BitSet();

    private final BitSet modifiedHvdcs = new BitSet();

    // true during a restoration: restoring attributes also notifies the listener, and these changes must not be tracked,
    // otherwise the restored elements would be considered as modified again and uselessly restored the next time
    private boolean restoring = false;

    private final LfNetworkListener listener = new AbstractLfNetworkListener() {

        @Override
        public void onLoadActivePowerTargetChange(LfLoad load, double oldTargetP, double newTargetP) {
            markAsModified(load.getBus());
        }

        @Override
        public void onGenerationActivePowerTargetChange(LfGenerator generator, double oldGenerationTargetP, double newGenerationTargetP) {
            markAsModified(generator.getBus());
        }

        @Override
        public void onDisableChange(LfElement element, boolean disabled) {
            switch (element) {
                case LfBus bus -> markAsModified(bus);
                case LfBranch branch -> markAsModified(branch);
                case LfHvdc hvdc -> markAsModified(hvdc);
                default -> {
                    // other elements are not tracked
                }
            }
        }

        @Override
        public void onTapPositionChange(LfBranch branch, int oldPosition, int newPosition, boolean modifiedTapImpedance) {
            markAsModified(branch);
        }

        @Override
        public void onLoadAbsVariableActivePowerTargetChange(LfLoad load, double oldAbsVariableTargetP, double newAbsVariableTargetP) {
            markAsModified(load.getBus());
        }

        @Override
        public void onOriginalLoadDisableChange(LfLoad load, String originalId, boolean disabled) {
            markAsModified(load.getBus());
        }

        @Override
        public void onGenerationInitialActivePowerTargetChange(LfGenerator generator, double oldInitialTargetP, double newInitialTargetP) {
            markAsModified(generator.getBus());
        }

        @Override
        public void onGeneratorParticipationChange(LfGenerator generator, boolean participating) {
            markAsModified(generator.getBus());
        }

        @Override
        public void onGeneratorDisableChange(LfGenerator generator, boolean disabled) {
            markAsModified(generator.getBus());
        }

        @Override
        public void onBranchConnectionStatusChange(LfBranch branch, TwoSides side, boolean connected) {
            markAsModified(branch);
        }

        private void markAsModified(LfBus bus) {
            if (restoring || bus == null) {
                return;
            }
            modifiedBuses.set(bus.getNum());
            // the status of an HVDC line depends on the status of its buses
            for (LfHvdc hvdc : bus.getHvdcs()) {
                markAsModified(hvdc);
            }
        }

        private void markAsModified(LfBranch branch) {
            if (!restoring) {
                modifiedBranches.set(branch.getNum());
            }
        }

        private void markAsModified(LfHvdc hvdc) {
            if (!restoring) {
                modifiedHvdcs.set(hvdc.getNum());
            }
        }
    };

    /**
     * Start tracking the modifications of the network, until {@link #close()}.
     */
    public TrackedDcNetworkState(LfNetwork network) {
        this.network = Objects.requireNonNull(network);
        network.addListener(listener);
    }

    /**
     * Save the current state of the network, as the base state to restore.
     */
    public void save() {
        networkState = NetworkState.save(network);
        busStates = ElementState.save(network.getBuses(), BusDcState::save);
        clearModified();
    }

    private void clearModified() {
        modifiedBuses.clear();
        modifiedBranches.clear();
        modifiedHvdcs.clear();
    }

    private void checkSaved() {
        if (networkState == null) {
            throw new IllegalStateException("No saved network state to restore");
        }
    }

    /**
     * Restore the DC attributes of the elements modified since the last restoration.
     */
    public void restore() {
        checkSaved();
        restoring = true;
        try {
            restore(busStates, modifiedBuses);
            restore(networkState.getBranchStates(), modifiedBranches);
            restore(networkState.getHvdcStates(), modifiedHvdcs);
        } finally {
            restoring = false;
        }
    }

    private static void restore(List<? extends ElementState<?>> states, BitSet modified) {
        modified.stream().forEach(num -> states.get(num).restore());
        modified.clear();
    }

    /**
     * Restore all the attributes of all the elements of the network.
     */
    public void restoreAll() {
        checkSaved();
        restoring = true;
        try {
            networkState.restore();
        } finally {
            restoring = false;
        }
        clearModified();
    }

    @Override
    public void close() {
        network.removeListener(listener);
    }
}
