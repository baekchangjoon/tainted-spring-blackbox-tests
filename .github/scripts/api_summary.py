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


def coverage(csv_path, counter):
    path = pathlib.Path(csv_path)
    if not path.is_file():
        return None, None
    with path.open(encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    covered = sum(int(row[f"{counter}_COVERED"]) for row in rows)
    total = covered + sum(int(row[f"{counter}_MISSED"]) for row in rows)
    if not total:
        return None, None
    return round(100 * covered / total, 1), f"{covered}/{total}"


def cell(percent, count):
    return "기록 없음" if percent is None else f"{percent}% ({count})"


def count_quarantined(source_dir):
    pattern = re.compile(r"^\s*@Test\b", re.MULTILINE)
    return sum(len(pattern.findall(path.read_text(encoding="utf-8"))) for path in pathlib.Path(source_dir).rglob("*.java"))


def main():
    parser = argparse.ArgumentParser()
    for name in ("service", "junit", "coverage", "quarantine"):
        parser.add_argument(f"--{name}", required=True)
    parser.add_argument("--report-url", default="")
    args = parser.parse_args()
    totals = count_tests(args.junit)
    failed = totals["failures"] + totals["errors"]
    line, line_count = coverage(args.coverage, "LINE")
    branch, branch_count = coverage(args.coverage, "BRANCH")
    result = dict(service=args.service, total=totals["tests"], passed=totals["tests"] - failed - totals["skipped"], failed=failed,
                  skipped=totals["skipped"], quarantined=count_quarantined(args.quarantine),
                  line=line, line_count=line_count, branch=branch, branch_count=branch_count, report=args.report_url or None)
    shown = dict(result, line=cell(line, line_count), branch=cell(branch, branch_count))
    print(f"## API test: {args.service}\n")
    if args.report_url:
        print(f"**[테스트별 리포트 열기]({args.report_url})**: API를 부르는 테스트는 요청과 응답까지 볼 수 있습니다. GitHub 로그인이 필요합니다.\n")
    print("| 통과 | 실패 | 건너뜀 | 격리(실행 안 함) | Line coverage | Branch coverage |")
    print("|---:|---:|---:|---:|---:|---:|")
    print("| {passed}/{total} | {failed} | {skipped} | {quarantined} | {line} | {branch} |".format(**shown))
    print("\n커버리지는 서비스 기동이 끝난 뒤 테스트가 실행한 코드만 셉니다.")
    print("API_REPORT " + json.dumps(result), file=sys.stderr)


if __name__ == "__main__":
    main()
