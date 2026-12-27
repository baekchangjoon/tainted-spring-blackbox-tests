#!/usr/bin/env python3
"""JUnit XML과 JaCoCo CSV를 읽어 실행 요약(표준 출력)과 로그 한 줄(표준 오류)을 만든다."""
import argparse
import csv
import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree


def count_tests(result_dir):
    totals = dict(tests=0, failures=0, errors=0, skipped=0)
    for report in sorted(pathlib.Path(result_dir).glob("TEST-*.xml")):
        suite = ElementTree.parse(report).getroot()
        for key in totals:
            totals[key] += int(suite.get(key, 0))
    return totals


def coverage_percent(csv_path, counter):
    path = pathlib.Path(csv_path)
    if not path.is_file():
        return None
    with path.open(encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    covered = sum(int(row[f"{counter}_COVERED"]) for row in rows)
    total = covered + sum(int(row[f"{counter}_MISSED"]) for row in rows)
    return round(100 * covered / total, 1) if total else None


def count_quarantined(source_dir):
    pattern = re.compile(r"^\s*@Test\b", re.MULTILINE)
    return sum(len(pattern.findall(path.read_text(encoding="utf-8"))) for path in pathlib.Path(source_dir).rglob("*.java"))


def main():
    parser = argparse.ArgumentParser()
    for name in ("service", "junit", "coverage", "quarantine"):
        parser.add_argument(f"--{name}", required=True)
    args = parser.parse_args()
    totals = count_tests(args.junit)
    failed = totals["failures"] + totals["errors"]
    result = dict(service=args.service, total=totals["tests"], passed=totals["tests"] - failed - totals["skipped"], failed=failed,
                  skipped=totals["skipped"], quarantined=count_quarantined(args.quarantine),
                  line=coverage_percent(args.coverage, "LINE"), branch=coverage_percent(args.coverage, "BRANCH"))
    shown = {key: "기록 없음" if value is None else value for key, value in result.items()}
    print(f"## API test: {args.service}\n")
    print("| 통과 | 실패 | 건너뜀 | 격리(실행 안 함) | Line coverage | Branch coverage |")
    print("|---:|---:|---:|---:|---:|---:|")
    print("| {passed}/{total} | {failed} | {skipped} | {quarantined} | {line} | {branch} |".format(**shown))
    print("API_REPORT " + json.dumps(result), file=sys.stderr)


if __name__ == "__main__":
    main()
