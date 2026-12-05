#!/usr/bin/env python3
"""Sums the JUnit XML results produced by the Gradle test tasks.

Prints a one-line summary such as "72 passed, 0 failed (3 suites)" so CI can put
real numbers in its build report instead of guessing.
"""
import glob
import sys
import xml.etree.ElementTree as ET


def main(pattern: str) -> int:
    suites = 0
    tests = 0
    failures = 0
    errors = 0
    skipped = 0
    for path in glob.glob(pattern, recursive=True):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        suites += 1
        tests += int(root.get("tests", 0))
        failures += int(root.get("failures", 0))
        errors += int(root.get("errors", 0))
        skipped += int(root.get("skipped", 0))
    if suites == 0:
        print("no test results found")
        return 1
    print(f"{tests - failures - errors - skipped} passed, {failures + errors} failed ({suites} suites)")
    return 0 if failures + errors == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "*/build/test-results/**/*.xml"))
