#!/usr/bin/env python3
"""여러 저장소의 main 실행이 남긴 테스트 결과를 모아 Allure 리포트 사이트를 만든다.

- 테스트 결과는 각 저장소의 CI가 아티팩트로 올린 JUnit XML(닷넷은 TRX)이다. 리포트는 여기서 만든다.
- 이미 올라간 리포트는 지금 사이트에서 가져온다. 그래서 아티팩트가 지워진 뒤에도 사이트에는 남는다.
"""
import argparse
import base64
import collections
import concurrent.futures
import hashlib
import html
import io
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ElementTree
import zipfile

API = "https://api.github.com"
ALLURE = ("npx", "--yes", "allure-commandline@2.46.2")
MAX_BYTES = 50 * 1024 * 1024
KIND_NAMES = {"unit": "Unit test", "api": "API test", "e2e": "E2E test"}

# 새로 붙이는 저장소는 아티팩트 이름을 junit-<unit|api|e2e>[-구분]으로 올리면 된다.
STANDARD = [(kind, rf"junit-{kind}(-.+)?", r".*") for kind in KIND_NAMES]
CHAOS_E2E = (r"TEST-(.*\.)?(DbFault|ServiceResource|CtkExperiment|ServicePrecondition|ResourceInjector|ResourceLimit|ServiceInjector|HarnessSelf"
             r"|CtkContainersSelf|InstanceFaultsSelf|SqlFaultsSelf|HelperSweepSelf|InjectorExtensionSelf|SelfTestEnum)[^.]*\.xml")
SOURCES = {
    **{f"tainted-spring-{service}": [*STANDARD, ("api", rf"api-test-{service}\.html", r".*")]
       for service in ("analytics", "auth-user", "bff-gateway", "community", "counseling", "diary", "mindgraph", "notification")},
    "graph-rag-test-generator": STANDARD,
    "hotspot-analysis": [("unit", r"test-results-\d+", r".*")],
    "kn-estimator": STANDARD,
    "mock-oauth2-server-poc": STANDARD,
    "parallel-per-test-coverage": STANDARD,
    "quality-skills": STANDARD,
    "sonarqube-ai-agent": STANDARD,
    "spring-chaos-harness": [("unit", r"gate-results", rf"(?!{CHAOS_E2E}).*"), ("e2e", r"gate-results", CHAOS_E2E),
                             ("e2e", r"compare-results", r".*")],
    "spring-petclinic": STANDARD,
    "test-impact-analysis": STANDARD,
    "token-stats": STANDARD,
    "CEF-Browser": [("unit", r"test-results", r".*")],
}


class DropTokenOnRedirect(urllib.request.HTTPRedirectHandler):
    """아티팩트 저장소로 넘어갈 때 GitHub 토큰을 보내지 않는다."""

    def redirect_request(self, request, fp, code, msg, headers, new_url):
        redirected = super().redirect_request(request, fp, code, msg, headers, new_url)
        if redirected and urllib.parse.urlsplit(new_url).netloc != urllib.parse.urlsplit(request.full_url).netloc:
            redirected.remove_header("Authorization")
        return redirected


OPENER = urllib.request.build_opener(DropTokenOnRedirect)


def fetch(url, token=None, attempts=3):
    headers = {"User-Agent": "collect-reports"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    for attempt in range(1, attempts + 1):
        try:
            with OPENER.open(urllib.request.Request(url, headers=headers), timeout=60) as response:
                body = response.read(MAX_BYTES + 1)
            if len(body) > MAX_BYTES:
                raise ValueError(f"{url}: 50MB보다 큽니다")
            return body
        except urllib.error.HTTPError as error:
            if (error.code < 500 and error.code != 429) or attempt == attempts:
                raise
        except (urllib.error.URLError, TimeoutError):
            if attempt == attempts:
                raise
        time.sleep(3 * attempt)


def report_path(entry):
    return f"{entry['repo']}/{entry['kind']}/{entry['run']}.html"


def published_reports(site_url):
    """지금 사이트에 있는 리포트 목록. 사이트가 아직 없을 때(404)만 빈 목록이다."""
    if not site_url:
        return []
    try:
        entries = json.loads(fetch(f"{site_url}/reports.json"))
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return []
        raise
    return [entry for entry in entries if entry["repo"] in SOURCES and entry["kind"] in KIND_NAMES]


def available_reports(owner, repo, token):
    """main에서 돈 실행의 아티팩트를 실행과 종류별로 묶는다. 포크에서 온 실행은 브랜치 이름이 main이어도 뺀다."""
    listing = json.loads(fetch(f"{API}/repos/{owner}/{repo}/actions/artifacts?per_page=100", token))
    groups = {}
    for artifact in listing["artifacts"]:
        run = artifact["workflow_run"]
        if artifact["expired"] or run["head_branch"] != "main" or run["head_repository_id"] != run["repository_id"]:
            continue
        for kind, name_pattern, file_pattern in SOURCES[repo]:
            if not re.fullmatch(name_pattern, artifact["name"]):
                continue
            entry = groups.setdefault((run["id"], kind), dict(
                repo=repo, kind=kind, run=run["id"], commit=run["head_sha"][:7], created="", parts={}))
            entry["created"] = max(entry["created"], artifact["created_at"])
            # 같은 실행을 다시 돌리면 이름이 같은 아티팩트가 또 생긴다. 새것만 쓴다.
            entry["parts"][artifact["name"]] = max(entry["parts"].get(artifact["name"], (0, "")), (artifact["id"], file_pattern))
    return list(groups.values())


def choose(published, available, keep):
    """저장소와 종류마다 최근 keep개를 고른다. 같은 실행이 다시 돌아 결과가 새로 생겼을 때만 다시 만든다."""
    by_report = {report_path(entry): entry for entry in published}
    for entry in available:
        current = by_report.get(report_path(entry))
        if current is None or current["created"] < entry["created"]:
            by_report[report_path(entry)] = entry
    grouped = collections.defaultdict(list)
    for entry in by_report.values():
        grouped[entry["repo"], entry["kind"]].append(entry)
    return [entry for key in sorted(grouped) for entry in sorted(grouped[key], key=lambda item: item["created"], reverse=True)[:keep]]


def is_finished(owner, entry, token):
    run = json.loads(fetch(f"{API}/repos/{owner}/{entry['repo']}/actions/runs/{entry['run']}", token))
    return run["status"] == "completed"


def write_results(parts, target):
    """JUnit XML을 한 폴더로 모은다. 표준 출력은 빼고, 이름이 같은 테스트는 번호를 붙여 하나로 합쳐지지 않게 한다."""
    seen = collections.Counter()
    count = 0
    for label, body, file_pattern in parts:
        with zipfile.ZipFile(io.BytesIO(body)) as archive:
            for info in sorted(archive.infolist(), key=lambda item: item.filename):
                name = pathlib.PurePosixPath(info.filename).name
                if not name.endswith((".xml", ".trx")) or not re.fullmatch(file_pattern, name):
                    continue
                if info.file_size > MAX_BYTES:
                    raise ValueError(f"{label}/{info.filename}: 50MB보다 큽니다")
                content = archive.read(info)
                if name.endswith(".trx"):
                    (target / f"{count:05}.trx").write_bytes(content)
                    count += 1
                    continue
                root = ElementTree.fromstring(content)
                if root.tag not in ("testsuite", "testsuites"):
                    continue
                for suite in root.iter("testsuite"):
                    for tag in ("system-out", "system-err", "properties"):
                        for child in suite.findall(tag):
                            suite.remove(child)
                for case in root.iter("testcase"):
                    for tag in ("system-out", "system-err"):
                        for child in case.findall(tag):
                            case.remove(child)
                    key = case.get("classname"), case.get("name")
                    seen[key] += 1
                    if seen[key] > 1:
                        case.set("name", f"{case.get('name')} ({seen[key]})")
                ElementTree.ElementTree(root).write(target / f"TEST-{count:05}.xml", encoding="utf-8", xml_declaration=True)
                count += 1
    return count


def generate(owner, entry, bodies):
    title = f"{entry['repo']} {KIND_NAMES[entry['kind']]}"
    with tempfile.TemporaryDirectory() as work:
        results, report = pathlib.Path(work, "results"), pathlib.Path(work, "report")
        results.mkdir()
        if not write_results(bodies, results):
            return None
        (results / "environment.properties").write_text(f"repository={entry['repo']}\ncommit={entry['commit']}\n", encoding="utf-8")
        (results / "executor.json").write_text(json.dumps(dict(
            name="GitHub Actions", type="github", buildName=f"{entry['repo']} {entry['run']}",
            buildUrl=f"https://github.com/{owner}/{entry['repo']}/actions/runs/{entry['run']}")), encoding="utf-8")
        subprocess.run([*ALLURE, "generate", "--single-file", "--clean", "--report-language", "kr", "--name", title,
                        "-o", str(report), str(results)], check=True, stdout=subprocess.DEVNULL,
                       env={**os.environ, "ALLURE_NO_ANALYTICS": "true"})
        return (report / "index.html").read_text(encoding="utf-8")


def split_script(page):
    """모든 리포트에 똑같이 들어 있는 Allure 스크립트(약 2.6MB)를 한 파일로 떼어 낸다."""
    found = re.search(r'src="data:text/javascript;\s*charset=utf-8;base64,([A-Za-z0-9+/=]{100000,})"', page)
    if not found:
        return page, None, None
    script = base64.b64decode(found.group(1))
    name = f"allure-{hashlib.sha256(script).hexdigest()[:16]}.js"
    return f'{page[:found.start()]}src="../../assets/{name}"{page[found.end():]}', name, script


def read_counts(page):
    found = re.search(r"d\('widgets/summary\.json','([A-Za-z0-9+/=]+)'\)", page)
    counts = json.loads(base64.b64decode(found.group(1)))["statistic"]
    return dict(total=counts["total"], passed=counts["passed"], failed=counts["failed"] + counts["broken"],
                skipped=counts["skipped"] + counts["unknown"])


def build(owner, entry, token):
    """리포트 하나를 만들어 (목록 항목, HTML, 스크립트 이름, 스크립트)를 준다. 결과 파일이 없으면 None."""
    bodies = [(name, fetch(f"{API}/repos/{owner}/{entry['repo']}/actions/artifacts/{artifact}/zip", token), file_pattern)
              for name, (artifact, file_pattern) in sorted(entry["parts"].items())]
    if bodies[0][0].endswith(".html"):
        body = bodies[0][1]
        if body.startswith(b"PK\x03\x04"):
            with zipfile.ZipFile(io.BytesIO(body)) as archive:
                body = archive.read(bodies[0][0])
        page = body.decode("utf-8")
    else:
        page = generate(owner, entry, bodies)
    if page is None:
        return None
    if not page.lstrip()[:15].lower().startswith("<!doctype html"):
        raise ValueError(f"{report_path(entry)}: HTML 리포트가 아닙니다")
    page, asset, script = split_script(page)
    manifest = {key: entry[key] for key in ("repo", "kind", "run", "commit", "created")}
    return dict(manifest, asset=asset, **read_counts(page)), page, script


def try_build(owner, entry, token):
    """리포트 하나가 잘못돼도 나머지는 올린다."""
    try:
        return build(owner, entry, token)
    except (ValueError, KeyError, AttributeError, OSError, ElementTree.ParseError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        print(f"::warning::{report_path(entry)} 리포트를 만들지 못했습니다: {type(error).__name__} {error}", file=sys.stderr)
        return None


def index_page(owner, entries):
    cards = []
    for repo in sorted({entry["repo"] for entry in entries}, key=str.lower):
        groups = []
        for kind, kind_name in KIND_NAMES.items():
            rows = [entry for entry in entries if entry["repo"] == repo and entry["kind"] == kind]
            if not rows:
                continue
            items = "".join(
                f'<li><a class="{"bad" if entry["failed"] else "good"}" href="{html.escape(report_path(entry))}">'
                f'{entry["passed"]}/{entry["total"]}</a> <time>{html.escape(entry["created"][:16].replace("T", " "))}</time> '
                f'<a href="https://github.com/{owner}/{repo}/actions/runs/{entry["run"]}">실행</a></li>' for entry in rows)
            groups.append(f"<h3>{kind_name}</h3><ul>{items}</ul>")
        cards.append(f"<section><h2>{html.escape(repo)}</h2>{''.join(groups)}</section>")
    return f"""<!doctype html>
<html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex"><title>테스트 리포트</title>
<style>
:root{{color-scheme:light dark;--line:light-dark(#d8dee6,#3a424d);--good:light-dark(#1a7f45,#6fd39a);--bad:light-dark(#b3261e,#ff9a90)}}
body{{font:16px/1.6 system-ui,sans-serif;max-width:76rem;margin:0 auto;padding:2rem 1rem}}
main{{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(20rem,100%),1fr));gap:1rem}}
section{{border:1px solid var(--line);border-radius:12px;padding:1rem}}
h1{{font-size:1.6rem}} h2{{font-size:1.1rem;margin:0;overflow-wrap:anywhere}} h3{{font-size:.95rem;margin:.8rem 0 .2rem}}
ul{{list-style:none;margin:0;padding:0}} li{{padding:.25rem 0}} .good,.bad{{font-weight:700;font-variant-numeric:tabular-nums}}
.good{{color:var(--good)}} .bad{{color:var(--bad)}} time{{opacity:.75}}
</style></head><body><h1>테스트 리포트</h1>
<p>저장소마다 main에서 돈 최근 실행입니다. 통과 수를 누르면 테스트별 리포트가 열립니다. 시각은 UTC입니다.</p>
<main>{"".join(cards)}</main></body></html>
"""


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--owner", required=True)
    parser.add_argument("--site-url", default="", help="지금 떠 있는 사이트. 비우면 아티팩트만 모은다")
    parser.add_argument("--out", required=True)
    parser.add_argument("--keep", type=int, default=10)
    args = parser.parse_args()
    token = os.environ["GITHUB_TOKEN"]
    site_url = args.site_url.rstrip("/")
    out = pathlib.Path(args.out)

    published = published_reports(site_url)
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        available = [entry for found in pool.map(lambda repo: available_reports(args.owner, repo, token), SOURCES) for entry in found]
        chosen = choose(published, available, args.keep)
        new = [entry for entry in chosen if "parts" in entry]
        finished = list(pool.map(lambda entry: is_finished(args.owner, entry, token), new))
        new = [entry for entry, done in zip(new, finished) if done]
        built = [result for result in pool.map(lambda entry: try_build(args.owner, entry, token), new) if result]
        print(f"사이트에 있던 리포트 {len(published)}개, 새 리포트 {len(built)}개", file=sys.stderr)
        for manifest, page, script in built:
            write(out / report_path(manifest), page.encode("utf-8"))
            if script:
                write(out / "assets" / manifest["asset"], script)
        if built:
            rebuilt = {report_path(manifest) for manifest, _, _ in built}
            kept = [entry for entry in choose(published, [], args.keep) if report_path(entry) not in rebuilt]
            entries = choose(kept, [manifest for manifest, _, _ in built], args.keep)
            kept = [entry for entry in entries if report_path(entry) not in rebuilt]
            carried = {report_path(entry) for entry in kept} | {f"assets/{entry['asset']}" for entry in kept if entry["asset"]}
            carried = sorted(path for path in carried if not (out / path).exists())
            for path, body in zip(carried, pool.map(lambda path: fetch(f"{site_url}/{urllib.parse.quote(path)}"), carried)):
                write(out / path, body)
            for path in rebuilt - {report_path(entry) for entry in entries}:
                (out / path).unlink()
            write(out / "reports.json", json.dumps(entries, indent=1).encode("utf-8"))
            write(out / "index.html", index_page(args.owner, entries).encode("utf-8"))
    for manifest, _, _ in built:
        print("REPORT " + json.dumps(manifest, sort_keys=True), file=sys.stderr)
    print(f"changed={'true' if built else 'false'}")


def write(path, body):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(body)


if __name__ == "__main__":
    main()
