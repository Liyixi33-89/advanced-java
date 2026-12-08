#!/usr/bin/env python3
"""仓库结构检查：必备文件、相对链接、代码围栏。

用法：python tools/check_repository.py

检查范围不含技术正确性、Mermaid 渲染或实验结果。工具必须能识别自己的负样本：
断链和未闭合围栏属于 FAIL，不以输出关键词冒充成功。
"""
from __future__ import annotations

import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SKIP_DIRS = {".git", ".session_tmps", "target", ".build", "__pycache__", ".idea", ".vscode"}
REQUIRED_FILES = [
    "README.md", "AGENTS.md", "CONTRIBUTING.md",
    ".ai/README.md", ".ai/rules/README.md", ".ai/prompts/README.md", ".ai/templates/README.md",
    "00-governance/README.md", "01-roadmap/README.md",
    "02-java-advanced/README.md", "03-database-architecture/README.md",
    "04-distributed-system/README.md", "05-middleware-architecture/README.md",
    "06-system-architecture/README.md", "07-performance-engineering/README.md",
    "08-high-availability/README.md", "09-engineering-governance/README.md",
    "10-projects/README.md", "11-architecture-cases/README.md",
    "12-interview/README.md", "13-resources/README.md",
    "docs/advanced-java/README.md",
    "tools/check_repository.py", "tools/verify-thread-pool.ps1",
    "02-java-advanced/thread-pool/task.md",
    "02-java-advanced/thread-pool/thread-pool-executor.md",
    "02-java-advanced/thread-pool/exercises.md",
    "10-projects/project-04-performance-lab/thread-pool/README.md",
    "10-projects/project-04-performance-lab/thread-pool/verification.md",
]
LINK_RE = re.compile(r"\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
EXTERNAL_PREFIXES = ("http://", "https://", "mailto:", "data:", "tel:")


def markdown_files(root: Path) -> list[Path]:
    found = []
    for path in sorted(root.rglob("*.md")):
        if any(part in SKIP_DIRS for part in path.parts):
            continue
        found.append(path)
    return found


def check_fences(text: str) -> list[str]:
    lines = [i for i, line in enumerate(text.splitlines(), 1) if line.lstrip().startswith("```")]
    if len(lines) % 2:
        return [f"unclosed code fence: last opening at line {lines[-1]}"]
    return []


def check_links(path: Path, text: str, root: Path) -> list[str]:
    issues = []
    for match in LINK_RE.finditer(text):
        target = match.group(1).strip("<>")
        if not target or target.startswith("#") or target.startswith(EXTERNAL_PREFIXES):
            continue
        relative = target.split("#", 1)[0]
        if not relative:
            continue
        resolved = (path.parent / relative).resolve()
        if not resolved.exists():
            issues.append(f"broken link: {target} -> {relative}")
    return issues


def self_test(root: Path) -> list[str]:
    """负样本必须被拒绝，正样本必须被接受。"""
    failures = []
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        (tmp_path / "exists.md").write_text("ok\n", encoding="utf-8")
        sample = tmp_path / "sample.md"
        sample.write_text("see [good](exists.md)\n", encoding="utf-8")

        if check_links(sample, "see [bad](missing.md)\n", root):
            pass
        else:
            failures.append("self-test FAIL: broken link negative sample was not detected")

        if check_links(sample, "see [good](exists.md)\n", root):
            failures.append("self-test FAIL: valid link positive sample was rejected")

        if not check_fences("```java\ncode\n"):
            failures.append("self-test FAIL: unclosed fence negative sample was not detected")

        if check_fences("```java\ncode\n```\n"):
            failures.append("self-test FAIL: balanced fence positive sample was rejected")
    return failures


def main() -> int:
    failures = []

    for rel in REQUIRED_FILES:
        if not (ROOT / rel).is_file():
            failures.append(f"missing required file: {rel}")

    issues = self_test(ROOT)
    failures.extend(issues)
    print(f"self-test: {'PASS' if not issues else 'FAIL'}")

    files = markdown_files(ROOT)
    for path in files:
        text = path.read_text(encoding="utf-8", errors="replace")
        rel = path.relative_to(ROOT).as_posix()
        for issue in check_fences(text):
            failures.append(f"{rel}: {issue}")
        for issue in check_links(path, text, ROOT):
            failures.append(f"{rel}: {issue}")

    print(f"checked {len(files)} markdown files, {len(REQUIRED_FILES)} required paths")
    if failures:
        print("FAIL")
        for item in failures:
            print("  - " + item)
        return 1
    print("PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
