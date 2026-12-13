#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Sample allocated bytes while the QuickTime AV1 raster and the MKV candidate coexist."""

import argparse
import csv
import os
from pathlib import Path
import subprocess
import sys
import threading


SAMPLE_SECONDS = 0.002


def active_remux(destination):
    for workspace in destination.glob('.slimdeo-*'):
        try:
            entries = tuple(workspace.iterdir())
        except (FileNotFoundError, NotADirectoryError):
            continue
        raster = next((path for path in entries if path.match('raster-*.mp4')), None)
        if raster is not None and any(path.match('candidate-*.mkv') for path in entries):
            return raster, entries
    return None, ()


class RemuxAllocation:
    def __init__(self):
        self.raster = None
        self.descriptors = {}

    def capture(self, path):
        if path not in self.descriptors and path.is_file():
            try:
                self.descriptors[path] = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
            except FileNotFoundError:
                pass

    def bytes(self):
        return sum(os.fstat(descriptor).st_blocks * 512 for descriptor in self.descriptors.values())

    def sample(self, destination):
        raster, files = active_remux(destination)
        previous = 0
        if raster != self.raster:
            # Observe the final allocation on held read-only descriptors even when a short mux removes the raster.
            previous = self.bytes()
            self.close()
            self.raster = raster
        for path in files:
            self.capture(path)
        return max(previous, self.bytes())

    def close(self):
        for descriptor in self.descriptors.values():
            os.close(descriptor)
        self.descriptors.clear()


class SampledPeak:
    def __init__(self, destination):
        self.destination = destination
        self.lock = threading.Lock()
        self.stopped = threading.Event()
        self.maximum = 0

    def run(self):
        allocation = RemuxAllocation()
        try:
            while not self.stopped.wait(SAMPLE_SECONDS):
                with self.lock:
                    self.maximum = max(self.maximum, allocation.sample(self.destination))
        finally:
            allocation.close()

    def take(self):
        with self.lock:
            peak, self.maximum = self.maximum, 0
            return peak or 'N/A'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('destination', type=Path, help='new output directory for the Java bench')
    parser.add_argument('peaks', type=Path, help='separate TSV for the observed remux allocation')
    parser.add_argument('command', nargs=argparse.REMAINDER, help='MeasureTimedMovProfiles command line')
    args = parser.parse_args()
    if not sys.platform.startswith('linux') or not args.command:
        parser.error('Expected a Linux host and the Java measurement command')
    if args.destination.exists():
        parser.error('The bench must create a new destination directory')
    measure = SampledPeak(args.destination)
    sampler = threading.Thread(target=measure.run, daemon=True)
    sampler.start()
    try:
        with args.peaks.open('x', encoding='utf-8', newline='') as peaks:
            result = csv.writer(peaks, delimiter='\t', lineterminator='\n')
            result.writerow(('file', 'remux_observed_allocated_bytes'))
            with subprocess.Popen(args.command, stdout=subprocess.PIPE, text=True, encoding='utf-8') as process:
                header = next(process.stdout, '')
                if header and not header.startswith('file\t'):
                    raise RuntimeError('Expected the TSV output of MeasureTimedMovProfiles')
                print(header, end='', flush=True)
                for line in process.stdout:
                    result.writerow((line.split('\t', 1)[0], measure.take()))
                    peaks.flush()
                    print(line, end='', flush=True)
                status = process.wait()
                if status:
                    sys.exit(status)
    finally:
        measure.stopped.set()
        sampler.join()


if __name__ == '__main__':
    main()
