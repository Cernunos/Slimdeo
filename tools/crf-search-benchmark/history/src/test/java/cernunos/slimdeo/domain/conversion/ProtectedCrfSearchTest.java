// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.util.ArrayList;
import java.util.List;

/** Replays small score grids without native media tools. */
public final class ProtectedCrfSearchTest {
    private ProtectedCrfSearchTest() { }

    public static void main(String[] args) {
        expect(List.of(false), 0, false, List.of(0), 0);
        expect(List.of(true, false, true), 2, false, List.of(0), 0);
        expect(List.of(false, true, false, true, true), 3, false, List.of(0, 1), 1);
        expect(List.of(false, false, true, true, true), 3, false, List.of(0, 1, 3, 2), 2);
        expect(List.of(false, false, true, true, true), 2, true, List.of(0, 1, 2), 2);
        expect(List.of(false, false, false, true, true), 4, true, List.of(0, 1, 4, 2, 3), 3);
        expect(List.of(false, false, false, true, false), 4, true, List.of(0, 1, 4, 2, 3), 3);
        expect(List.of(false, false, true, false, true), 3, false, List.of(0, 1, 3, 4), 4);
        expect(List.of(false, false, false, false, false), 8, false, List.of(0, 1, 3, 4, 2), 4);
    }

    private static void expect(List<Boolean> scoresMeetTarget, int proposed, boolean moved,
                               List<Integer> expected, int selection) {
        var observed = new ArrayList<Integer>();
        var search = new ProtectedCrfSearch(scoresMeetTarget.size());
        boolean used = false;
        while (search.hasTrial()) {
            if (search.acceptsAdvice()) {
                used = search.suggest(proposed);
            }
            int index = search.trial();
            if (observed.contains(index)) {
                throw new AssertionError("A CRF was sampled twice");
            }
            observed.add(index);
            search.observe(scoresMeetTarget.get(index));
        }
        if (!observed.equals(expected) || used != moved || search.selection() != selection) {
            throw new AssertionError("Unexpected trajectory " + observed + ", advice applied " + used
                    + ", selection " + search.selection());
        }
    }
}
