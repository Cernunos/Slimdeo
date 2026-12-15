// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

import java.util.ArrayList;
import java.util.List;

/** Executable contract for the benchmark-only strategy. */
public final class AdaptiveCrfSearchTest {
    private AdaptiveCrfSearchTest() { }

    public static void main(String[] args) {
        expect(List.of(true), List.of(0), 0);
        expect(List.of(false), List.of(0), 0);
        expect(List.of(true, true, true, true, true), List.of(0), 0);
        expect(List.of(false, false, false, false, false), List.of(0, 2, 3, 4), 4);
        expect(List.of(false, true, true, true, true), List.of(0, 2, 1), 1);
        expect(List.of(false, false, false, true, true), List.of(0, 2, 3), 3);
        // A passing point can sit inside the part the algorithm skips.
        expect(List.of(false, true, false, true, true), List.of(0, 2, 3), 3);
    }

    private static void expect(List<Boolean> scoresMeetTarget, List<Integer> expectedProbes, int expectedSelection) {
        var actualProbes = new ArrayList<Integer>();
        var search = new AdaptiveCrfSearch(scoresMeetTarget.size());
        while (search.hasTrial()) {
            int index = search.trial();
            if (actualProbes.contains(index)) {
                throw new AssertionError("A CRF was sampled twice");
            }
            actualProbes.add(index);
            search.observe(scoresMeetTarget.get(index));
        }
        if (!actualProbes.equals(expectedProbes) || search.selection() != expectedSelection) {
            throw new AssertionError("Unexpected trajectory " + actualProbes + " or selection " + search.selection());
        }
    }
}
