#!/usr/bin/env python3
"""仓库检查：必备路径、相对链接、代码围栏、知识元数据与重复正文。

用法：python tools/check_repository.py
检查范围不含技术正确性、Mermaid 渲染或实验结果。工具必须能识别自己的负样本：
断链、越界链接、未闭合/错配围栏、坏元数据、重复正文、虚假已验证状态都必须被拒绝。
"""
from __future__ import annotations

import datetime as dt
import hashlib
import re
import sys
import tempfile
from pathlib import Path
from urllib.parse import unquote

import yaml

ROOT = Path(__file__).resolve().parent.parent
SKIP_DIRS = {".git", ".session_tmps", "target", ".build", "__pycache__", ".idea", ".vscode"}
KNOWLEDGE_ROOTS = (
    "02-java-advanced", "03-database-architecture", "04-distributed-system",
    "05-middleware-architecture", "06-system-architecture",
    "07-performance-engineering", "08-high-availability", "09-engineering-governance",
)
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
    "14-cross-domain/README.md", "decisions/README.md",
    ".github/workflows/repository-check.yml", ".github/workflows/markdown-check.yml",
    ".github/workflows/java-build.yml", ".github/workflows/security-check.yml",
    "tools/requirements.txt",
    "docs/advanced-java/README.md",
    "tools/check_repository.py", "tools/verify-thread-pool.ps1",
    "tools/knowledge_metrics.py", "tools/check_security.py",
    "02-java-advanced/thread-pool/task.md",
    "02-java-advanced/thread-pool/thread-pool-executor.md",
    "02-java-advanced/thread-pool/exercises.md",
    "10-projects/project-04-performance-lab/thread-pool/README.md",
    "10-projects/project-04-performance-lab/thread-pool/verification.md",
    "10-projects/project-04-performance-lab/thread-pool/pom.xml",
    "10-projects/project-04-performance-lab/thread-pool/src/test/java/lab/threadpool/ThreadPoolLabTest.java",
    "10-projects/project-04-performance-lab/experiment-roadmap.md",
    "02-java-advanced/thread-pool/README.md",
    "05-middleware-architecture/kafka/kafka-mechanics.md",
    "14-cross-domain/api-contract-governance.md",
    "14-cross-domain/data-consistency-governance.md",
    "14-cross-domain/observability-system.md",
    "14-cross-domain/production-incident-management.md",
    "decisions/ADR-001-java-version.md",
    "decisions/ADR-002-kafka-research-priority.md",
    "decisions/ADR-003-junit-test-framework.md",
    *[f"00-governance/{name}.md" for name in (
        "knowledge-base-rules", "documentation-standard", "learning-workflow",
        "quality-gates", "version-policy", "glossary")],
    *[f"01-roadmap/{name}.md" for name in (
        "learning-roadmap", "competency-matrix", "learning-progress", "phase-plan",
        "assessment-standard", "knowledge-metrics")],
    *[f".ai/prompts/{name}.md" for name in (
        "generate-knowledge", "explain-topic", "generate-lab", "architecture-review",
        "code-review", "failure-analysis", "assessment", "weekly-review")],
]
LINK_RE = re.compile(r"\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
EXTERNAL_PREFIXES = ("http://", "https://", "mailto:", "data:", "tel:")
FRONT_MATTER_RE = re.compile(r"^---\s*\n(.*?)\n---\s*\n", re.S)
REQUIRED_META = (
    "topic-id", "stage", "status", "target-level", "evidence", "env",
    "prerequisites", "updated",
)
ALLOWED_STATUS = {"planned", "draft", "reviewed", "experimentally-verified"}
ALLOWED_LEVEL = {"L2", "L3", "L4", "L5"}
ALLOWED_STAGE = {"试点", "L-P1", "L-P2", "L-P3", "L-P4", "L-P5"}
EVIDENCE_TOKENS = ("theory", "source-verified", "experiment", "production")


def markdown_files(root: Path) -> list[Path]:
    found = []
    for path in sorted(root.rglob("*.md")):
        if any(part in SKIP_DIRS for part in path.parts):
            continue
        found.append(path)
    return found


def knowledge_docs(root: Path) -> list[Path]:
    excluded = {"README.md", "task.md", "exercises.md"}
    return [
        path for path in markdown_files(root)
        if path.name not in excluded
        and any(path.is_relative_to(root / area) for area in KNOWLEDGE_ROOTS)
    ]


def strip_front_matter(text: str) -> str:
    match = FRONT_MATTER_RE.match(text)
    return text[match.end():] if match else text


def check_fences(text: str) -> list[str]:
    opening: tuple[str, int, int] | None = None
    for number, line in enumerate(text.splitlines(), 1):
        match = re.match(r"^\s{0,3}(`{3,}|~{3,})(.*)$", line)
        if not match:
            continue
        marker, suffix = match.groups()
        if opening is None:
            if marker[0] == "`" and "`" in suffix:
                continue
            opening = (marker[0], len(marker), number)
        elif marker[0] == opening[0] and len(marker) >= opening[1] and not suffix.strip():
            opening = None
    if opening:
        return [f"unclosed code fence: opening at line {opening[2]}"]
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
        relative = unquote(relative)
        if Path(relative).is_absolute() or re.match(r"^[A-Za-z]:", relative):
            issues.append(f"non-relative internal link: {target}")
            continue
        resolved = (path.parent / relative).resolve()
        if not resolved.is_relative_to(root.resolve()):
            issues.append(f"link escapes repository: {target}")
        elif not resolved.exists():
            issues.append(f"broken link: {target} -> {relative}")
    return issues


def parse_front_matter(text: str) -> tuple[dict | None, str | None]:
    match = FRONT_MATTER_RE.match(text)
    if not match:
        return None, "missing YAML front matter"
    try:
        data = yaml.safe_load(match.group(1))
    except yaml.YAMLError as exc:
        return None, f"invalid YAML front matter: {exc}"
    if not isinstance(data, dict):
        return None, "front matter must be a mapping"
    return data, None


def check_knowledge_metadata(path: Path, text: str, root: Path,
                             seen_ids: dict[str, str] | None = None) -> list[str]:
    data, error = parse_front_matter(text)
    if error:
        return [error]
    assert data is not None
    issues = []
    for field in REQUIRED_META:
        if field not in data or data[field] in (None, ""):
            issues.append(f"missing metadata field: {field}")

    status = data.get("status")
    if status not in ALLOWED_STATUS:
        issues.append(f"invalid status: {status!r}")
    level = str(data.get("target-level"))
    if level not in ALLOWED_LEVEL:
        issues.append(f"invalid target-level: {level!r}")
    stage = str(data.get("stage"))
    if stage not in ALLOWED_STAGE:
        issues.append(f"invalid stage: {stage!r}")

    topic_id = data.get("topic-id")
    if topic_id != path.stem:
        issues.append(f"topic-id must match filename stem {path.stem!r}, got {topic_id!r}")
    if isinstance(topic_id, str):
        if seen_ids is not None:
            if topic_id in seen_ids:
                issues.append(f"duplicate topic-id {topic_id!r} also in {seen_ids[topic_id]}")
            else:
                seen_ids[topic_id] = path.relative_to(root).as_posix()

    updated = data.get("updated")
    try:
        dt.date.fromisoformat(str(updated))
    except ValueError:
        issues.append(f"updated must be YYYY-MM-DD, got {updated!r}")

    evidence = data.get("evidence")
    evidence_text = " ".join(map(str, evidence)) if isinstance(evidence, list) else str(evidence)
    if not any(token in evidence_text for token in EVIDENCE_TOKENS):
        issues.append("evidence must contain theory/source-verified/experiment/production")

    prerequisites = data.get("prerequisites")
    if not isinstance(prerequisites, list) or not prerequisites:
        issues.append("prerequisites must be a non-empty list")
    else:
        for item in prerequisites:
            if not isinstance(item, str) or not item.strip():
                issues.append(f"invalid prerequisite: {item!r}")
                continue
            target = (path.parent / item).resolve()
            if not target.is_relative_to(root.resolve()):
                issues.append(f"prerequisite escapes repository: {item}")
            elif not target.exists():
                issues.append(f"prerequisite does not exist: {item}")

    if status == "experimentally-verified":
        if "experiment" not in evidence_text:
            issues.append("experimentally-verified requires experiment evidence")
        # 必须指向仓库内真实存在的验证报告，且报告包含结果证据
        links = [m.group(1).strip("<>").split("#", 1)[0] for m in LINK_RE.finditer(text)]
        reports = []
        for target in links:
            if target.startswith(EXTERNAL_PREFIXES) or not target:
                continue
            resolved = (path.parent / unquote(target)).resolve()
            if resolved.is_file() and resolved.is_relative_to(root.resolve()):
                if any(word in resolved.name.lower() for word in ("verification", "report")):
                    reports.append(resolved)
        if not reports:
            issues.append("experimentally-verified requires a relative link to verification/report file")
        elif not any(re.search(r"(PASS|退出码|passed|tests? run|Tests run)", r.read_text(encoding="utf-8", errors="replace"))
                     for r in reports):
            issues.append("verification report link lacks recorded result evidence")
    return issues


def normalized_body(text: str) -> str:
    body = strip_front_matter(text)
    body = re.sub(r"```.*?```", "", body, flags=re.S)
    body = re.sub(r"`[^`]*`", "", body)
    return re.sub(r"[^0-9a-z\u4e00-\u9fff]+", "", body.lower())


def find_duplicate_documents(paths: list[Path], root: Path) -> list[str]:
    groups: dict[str, list[str]] = {}
    for path in paths:
        text = path.read_text(encoding="utf-8", errors="replace")
        body = normalized_body(text)
        if len(body) < 400:  # 仅拦截实质正文重复，不把索引占位当作正文
            continue
        digest = hashlib.sha256(body.encode("utf-8")).hexdigest()
        groups.setdefault(digest, []).append(path.relative_to(root).as_posix())
    issues = []
    for files in groups.values():
        if len(files) > 1:
            issues.append("duplicate knowledge body: " + ", ".join(files))
    return issues


def self_test(root: Path) -> list[str]:
    """负样本必须被拒绝，正样本必须被接受。"""
    failures = []
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        (tmp_path / "exists.md").write_text("ok\n", encoding="utf-8")
        sample = tmp_path / "sample.md"
        sample.write_text("see [good](exists.md)\n", encoding="utf-8")

        if not check_links(sample, "see [bad](missing.md)\n", tmp_path):
            failures.append("self-test FAIL: broken link negative sample was not detected")
        if check_links(sample, "see [good](exists.md)\n", tmp_path):
            failures.append("self-test FAIL: valid link positive sample was rejected")
        if not check_links(sample, "see [outside](../exists.md)\n", tmp_path):
            failures.append("self-test FAIL: escaping repository link was not detected")
        if not check_links(sample, "see [absolute](/exists.md)\n", tmp_path):
            failures.append("self-test FAIL: absolute internal link was not detected")
        if not check_links(sample, "see [windows](C:/exists.md)\n", tmp_path):
            failures.append("self-test FAIL: Windows absolute link was not detected")

        if not check_fences("```java\ncode\n"):
            failures.append("self-test FAIL: unclosed fence negative sample was not detected")
        if check_fences("```java\ncode\n```\n"):
            failures.append("self-test FAIL: balanced fence positive sample was rejected")
        if not check_fences("````java\ncode\n```\n"):
            failures.append("self-test FAIL: shorter closing fence was accepted")
        if not check_fences("~~~java\ncode\n```\n"):
            failures.append("self-test FAIL: mismatched closing fence was accepted")
        if check_fences("~~~java\ncode\n~~~\n"):
            failures.append("self-test FAIL: valid tilde fence was rejected")

        # 元数据自测：正样本、坏状态、缺失前置、虚假 verified、重复正文
        prereq = tmp_path / "roadmap.md"
        prereq.write_text("ok\n", encoding="utf-8")
        report = tmp_path / "verification.md"
        report.write_text("Tests run: 1, PASS; 退出码 0\n", encoding="utf-8")
        valid = """---
topic-id: valid
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: experiment
env: JDK 21
prerequisites: [roadmap.md]
updated: 2026-12-18
---
# Valid
See [verification](verification.md).
"""
        valid_path = tmp_path / "valid.md"
        if check_knowledge_metadata(valid_path, valid, tmp_path, {}):
            failures.append("self-test FAIL: valid metadata positive sample was rejected")
        bad_status = valid.replace("status: experimentally-verified", "status: done")
        if not check_knowledge_metadata(valid_path, bad_status, tmp_path, {}):
            failures.append("self-test FAIL: invalid status negative sample was accepted")
        bad_prereq = valid.replace("prerequisites: [roadmap.md]", "prerequisites: [missing.md]")
        if not check_knowledge_metadata(valid_path, bad_prereq, tmp_path, {}):
            failures.append("self-test FAIL: missing prerequisite negative sample was accepted")
        fake_verified = """---
topic-id: valid
stage: L-P1
status: experimentally-verified
target-level: L4
evidence: theory
env: JDK 21
prerequisites: [roadmap.md]
updated: 2026-12-18
---
# Fake
No report link.
"""
        if not check_knowledge_metadata(valid_path, fake_verified, tmp_path, {}):
            failures.append("self-test FAIL: fake experimentally-verified sample was accepted")
        duplicate_paths = []
        for name in ("a.md", "b.md"):
            path = tmp_path / name
            path.write_text("---\nstatus: draft\n---\n" + ("repeat body " * 60), encoding="utf-8")
            duplicate_paths.append(path)
        if not find_duplicate_documents(duplicate_paths, tmp_path):
            failures.append("self-test FAIL: duplicate knowledge body negative sample was accepted")
    return failures


def main() -> int:
    markdown_only = "--markdown-only" in sys.argv[1:]
    failures = []
    if not markdown_only:
        for rel in REQUIRED_FILES:
            if not (ROOT / rel).is_file():
                failures.append(f"missing required file: {rel}")

    issues = self_test(ROOT)
    failures.extend(issues)
    print(f"self-test: {'PASS' if not issues else 'FAIL'}")

    files = markdown_files(ROOT)
    seen_ids: dict[str, str] = {}
    for path in files:
        text = path.read_text(encoding="utf-8", errors="replace")
        rel = path.relative_to(ROOT).as_posix()
        for issue in check_fences(text):
            failures.append(f"{rel}: {issue}")
        for issue in check_links(path, text, ROOT):
            failures.append(f"{rel}: {issue}")
        if path in knowledge_docs(ROOT):
            for issue in check_knowledge_metadata(path, text, ROOT, seen_ids):
                failures.append(f"{rel}: metadata: {issue}")

    for issue in find_duplicate_documents(knowledge_docs(ROOT), ROOT):
        failures.append(issue)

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