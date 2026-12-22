/**
 * Copyright (c) 2019, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.network;

import com.powsybl.iidm.network.Country;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * @author Geoffroy Jamgotchian {@literal <geoffroy.jamgotchian at rte-france.com>}
 */
public interface SlackBusSelector {

    SelectedSlackBus select(List<LfBus> buses, int limit);

    static SlackBusSelector fromMode(SlackBusSelectionMode mode, List<String> slackBusesIds, double plausibleActivePowerLimit,
                                     double mostMeshedMaxNominalVoltagePercentile, Set<Country> countries) {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(slackBusesIds);
        return switch (mode) {
            case FIRST -> new FirstSlackBusSelector(countries);
            case MOST_MESHED -> new MostMeshedSlackBusSelector(mostMeshedMaxNominalVoltagePercentile, countries);
            case NAME ->
                new NameSlackBusSelector(slackBusesIds, countries, new MostMeshedSlackBusSelector(mostMeshedMaxNominalVoltagePercentile, countries));
            case NAME_THEN_FIRST ->
                new NameSlackBusSelector(slackBusesIds, countries, new FirstSlackBusSelector(countries));
            case LARGEST_GENERATOR -> new LargestGeneratorSlackBusSelector(plausibleActivePowerLimit, countries);
        };
    }
}
