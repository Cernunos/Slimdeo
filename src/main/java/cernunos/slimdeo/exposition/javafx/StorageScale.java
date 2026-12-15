// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.List;
import java.util.stream.IntStream;

/** Whole chart scale; layout fractions are derived from exact bytes, not rounded labels. */
record StorageScale(BigInteger maximum) {
    private static final int INTERVALS = 4;
    private static final BigInteger FOUR = BigInteger.valueOf(INTERVALS);

    static StorageScale covering(BigInteger sourceBytes) {
        // Round each quarter upward to a readable multiple of five (e.g. 95 MB).
        var quarter = ceilDivide(sourceBytes, FOUR);
        int digits = sourceBytes.toString().length();
        var quantum = digits <= 2 ? BigInteger.ONE : BigInteger.TEN.pow(digits - 3).multiply(BigInteger.valueOf(5));
        return new StorageScale(ceilDivide(quarter, quantum).multiply(quantum).multiply(FOUR));
    }

    List<BigInteger> ticks() {
        return IntStream.rangeClosed(0, INTERVALS)
                .mapToObj(index -> maximum.multiply(BigInteger.valueOf(index)).divide(FOUR)).toList();
    }

    double fraction(BigInteger bytes) {
        return maximum.signum() == 0 ? 0
                : new BigDecimal(bytes).divide(new BigDecimal(maximum), MathContext.DECIMAL128).doubleValue();
    }

    private static BigInteger ceilDivide(BigInteger value, BigInteger divisor) {
        return value.add(divisor).subtract(BigInteger.ONE).divide(divisor);
    }
}
