/**
 * Copyright (c) 2021, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public enum SlackBusSelectionMode {
    /**
     * Select the first bus of all the network buses.
     */
    FIRST,
    /**
     * Select the most meshed bus among buses with the highest nominal voltage.
     */
    MOST_MESHED,
    /**
     * Select buses from a list of bus or voltage level IDs. When more buses than expected match, or when none matches,
     * it fallbacks to the most meshed bus.
     */
    NAME,
    /**
     * Select buses from a list of bus or voltage level IDs. The list order gives the priority: when more buses than
     * expected match, the first ones of the list are selected. When none matches, fall back to the first bus.
     */
    NAME_THEN_FIRST,
    /**
     * Select the bus with the highest total generation capacity as the slack bus.
     */
    LARGEST_GENERATOR
}
