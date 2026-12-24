/**
 * Copyright (c) 2026, Elia Group (https://www.eliagroup.eu)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.openstateestimation;

import java.util.Arrays;

/**
 * A partition of the integers from 0 to a given size into disjoint sets. At first each integer is
 * a set by itself.
 *
 * @author Šime Pavlić {@literal <sime.pavlic at kickstage.com>}
 */
final class DisjointSets {

    private final int[] parent;

    DisjointSets(int size) {
        parent = new int[size];
        Arrays.setAll(parent, element -> element);
    }

    /** Finds the representative of the set of an element, and compresses the path to it. */
    int find(int element) {
        int root = element;
        while (parent[root] != root) {
            root = parent[root];
        }
        int current = element;
        while (parent[current] != root) {
            int next = parent[current];
            parent[current] = root;
            current = next;
        }
        return root;
    }

    /**
     * Merges the sets of two elements.
     *
     * @return false when the two elements were already in the same set
     */
    boolean union(int element1, int element2) {
        int root1 = find(element1);
        int root2 = find(element2);
        if (root1 == root2) {
            return false;
        }
        parent[root1] = root2;
        return true;
    }

    /** Per element, the index of its set. The sets are numbered from 0, in the order of their first element. */
    int[] indexSets() {
        int[] indexOfRoot = new int[parent.length];
        Arrays.fill(indexOfRoot, -1);
        int[] indexOfElement = new int[parent.length];
        int setCount = 0;
        for (int element = 0; element < parent.length; element++) {
            int root = find(element);
            if (indexOfRoot[root] < 0) {
                indexOfRoot[root] = setCount++;
            }
            indexOfElement[element] = indexOfRoot[root];
        }
        return indexOfElement;
    }
}
