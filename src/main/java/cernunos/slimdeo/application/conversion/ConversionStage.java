// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.application.conversion;

/** Stages of a conversion, also recorded in saved batch diagnostics. */
public enum ConversionStage {
    VALIDATING, SAMPLING, ENCODING, VERIFYING, PUBLISHING
}
