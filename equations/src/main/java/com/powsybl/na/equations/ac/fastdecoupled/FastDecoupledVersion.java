/**
 * Copyright (c) 2026, Artelys (http://www.artelys.com/)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.na.equations.ac.fastdecoupled;

/**
 * How the two fast decoupled matrices model the series impedance of branches: B' is the active power / angle matrix,
 * B'' the reactive power / voltage magnitude matrix. "B" uses the full series susceptance x / (r^2 + x^2), "X" neglects
 * the series resistance and uses 1 / x.
 *
 * @author Damien Jeandemange {@literal <damien.jeandemange at artelys.com>}
 */
public enum FastDecoupledVersion {
    /**
     * Full series susceptance in both matrices.
     */
    BB(false, false),
    /**
     * 1 / x in B', full series susceptance in B'' (Stott and Alsac).
     */
    XB(true, false),
    /**
     * Full series susceptance in B', 1 / x in B'' (van Amerongen).
     */
    BX(false, true);

    private final boolean seriesReactanceOnlyForAngles;
    private final boolean seriesReactanceOnlyForVoltages;

    FastDecoupledVersion(boolean seriesReactanceOnlyForAngles, boolean seriesReactanceOnlyForVoltages) {
        this.seriesReactanceOnlyForAngles = seriesReactanceOnlyForAngles;
        this.seriesReactanceOnlyForVoltages = seriesReactanceOnlyForVoltages;
    }

    public boolean isSeriesReactanceOnly(boolean angleMatrix) {
        return angleMatrix ? seriesReactanceOnlyForAngles : seriesReactanceOnlyForVoltages;
    }
}
