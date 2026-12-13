// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.domain.conversion;

import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Additional disk usage on one volume for the covered rows of a sequential conversion. */
public record VolumeWorkspaceBudget(int coveredRows, int totalRows, OptionalLong peakBytes) {
    public static VolumeWorkspaceBudget sequential(List<Optional<WorkspaceForecast>> rows) {
        BigInteger retained = BigInteger.ZERO;
        BigInteger peak = BigInteger.ZERO;
        int covered = 0;
        for (var row : rows) {
            if (row.isPresent()) {
                var forecast = row.orElseThrow();
                peak = peak.max(retained.add(BigInteger.valueOf(forecast.workPeakBytes())));
                retained = retained.add(BigInteger.valueOf(forecast.retainedOutputBytes()));
                covered++;
            }
        }
        return new VolumeWorkspaceBudget(covered, rows.size(),
                covered == 0 || peak.bitLength() > 63 ? OptionalLong.empty() : OptionalLong.of(peak.longValueExact()));
    }
}
