"""CI acceptance gate: integration test cases must run (no assumption skips)."""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

reports = list(Path(sys.argv[1]).glob("TEST-*.xml"))
if not reports:
    raise SystemExit("No Maven test reports")

counts = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
passed = set()
case_count = 0

for report in reports:
    suite = ET.parse(report).getroot()
    for key in counts:
        counts[key] += int(suite.attrib.get(key, 0))

    for case in suite.iter("testcase"):
        case_count += 1
        if any(case.find(tag) is not None for tag in ("failure", "error", "skipped")):
            raise SystemExit(f"Non-passing test case: {case.attrib}")
        passed.add((case.attrib.get("classname", ""), case.attrib.get("name", "")))

print(counts)
required_classes = ("AnalyticsPipelineTests", "MutationCascadeIntegrationTests")
missing = [
    name for name in required_classes
    if not any(cls.rsplit(".", 1)[-1] == name for cls, _ in passed)
]
# Surefire may report nested JUnit classes under their parent suite. Match
# the actual testcase, not the enclosing testsuite or filename.
if not any(
    cls.rsplit(".", 1)[-1] == "AdminWorkflowIntegrationTests$LiveMongoToNeo4jSync"
    and method == "replaysUserPersonMovieRatingAndMovieDeleteToLiveNeo4jAndCleansUp"
    for cls, method in passed
):
    missing.append("LiveMongoToNeo4jSync")
if (
    counts["tests"] == 0
    or case_count != counts["tests"]
    or any(counts[key] for key in ("failures", "errors", "skipped"))
    or missing
):
    raise SystemExit(f"Live integration gate failed: missing={missing}, cases={case_count}")

print("PASS: All required Java integration tests passed.")
