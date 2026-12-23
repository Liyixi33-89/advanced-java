#!/usr/bin/env python3
"""Reject missing, empty, failed or skipped Surefire results for required CI tests."""

import argparse
from pathlib import Path
import xml.etree.ElementTree as ET


def check_reports(directory: Path) -> tuple[int, list[str]]:
    count = 0
    errors: list[str] = []
    for report in sorted(directory.glob("TEST-*.xml")):
        try:
            suite = ET.parse(report).getroot()
        except (ET.ParseError, OSError) as exc:
            errors.append(f"{report.name}: {exc}")
            continue
        if suite.tag != "testsuite":
            errors.append(f"{report.name}: expected a Surefire testsuite")
            continue
        cases = suite.findall("testcase")
        count += len(cases)
        if not cases or suite.get("tests") != str(len(cases)):
            errors.append(f"{report.name}: missing or inconsistent testcase count")
        for status in ("skipped", "failures", "errors"):
            if suite.get(status, "0") != "0":
                errors.append(f"{report.name}: {status}={suite.get(status)}")
        for case in cases:
            for status in ("skipped", "failure", "error"):
                if case.find(status) is not None:
                    errors.append(f"{report.name}: {case.get('name')} {status}")
    if not count:
        errors.append(f"no required test cases reported in {directory}")
    return count, errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    count, errors = check_reports(args.directory)
    if errors:
        for error in errors:
            print(f"FAIL: {error}")
        return 1
    print(f"PASS: {count} required test cases; no failures, errors or skips")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
