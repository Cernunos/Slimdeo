#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-only
set -euo pipefail

repository=$(cd -- "$(dirname -- "$0")/.." && pwd)
cd -- "$repository"
root=$(mktemp -d)
trap 'rmdir -- "$root/a" "$root/b" "$root"' EXIT
mkdir -- "$root/a" "$root/b"

if (( $# == 0 )); then
    set -- ./mvnw
fi

unshare --user --map-root-user --mount --propagation private bash -euc '
    root=$1
    shift
    for volume in a b; do
        mount -t tmpfs -o size=2m,mode=0700,nosuid,nodev,noexec slimdeo-disk-qualification "$root/$volume"
    done
    "$@" -Dtest=LinuxDiskSpaceIntegrationTest -Dslimdeo.disk.testRoot="$root" -Dav1.integration=true test
    "$@" -Dtest=LocalBatchCrashTest -Dslimdeo.disk.testRoot="$root" "-DargLine=-Djava.io.tmpdir=$root/b" test
' bash "$root" "$@"
