#!/usr/bin/env python3
"""Печатает итоги JUnit-отчётов в лог и в сводку запуска GitHub Actions ($GITHUB_STEP_SUMMARY)."""
import glob
import os
import sys
import xml.etree.ElementTree as ET

title = sys.argv[1]
patterns = sys.argv[2:]
passed = failed = skipped = 0
failures = []
for pattern in patterns:
    for path in glob.glob(pattern, recursive=True):
        for tc in ET.parse(path).getroot().iter("testcase"):
            name = f"{tc.get('classname', '').split('.')[-1]}.{tc.get('name')}"
            problems = tc.findall("failure") + tc.findall("error")
            if problems:
                failed += 1
                text = (problems[0].get("message") or problems[0].text or "").strip()
                failures.append((name, text))
            elif tc.find("skipped") is not None:
                skipped += 1
            else:
                passed += 1

print(f"{title}: прошло {passed}, упало {failed}, пропущено {skipped}")
for name, text in failures:
    print(f"\n✗ {name}\n" + "\n".join(text.splitlines()[:25]))

summary = os.environ.get("GITHUB_STEP_SUMMARY")
if summary:
    with open(summary, "a") as f:
        icon = "✅" if failed == 0 and passed > 0 else "❌"
        f.write(f"### {icon} {title}\n\nПрошло: **{passed}**, упало: **{failed}**, пропущено: {skipped}\n\n")
        for name, text in failures:
            first = text.splitlines()[0][:300] if text else ""
            f.write(f"- `{name}` — {first}\n")
        f.write("\n")
