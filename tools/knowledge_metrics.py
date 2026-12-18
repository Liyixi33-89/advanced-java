#!/usr/bin/env python3
"""区分三个指标：专题规划覆盖、知识正文建设、实践与能力验收。

只读取仓库事实，不修改个人进度，不把目录数量当作知识完成数量。
用法：python tools/knowledge_metrics.py [--json]
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
KNOWLEDGE_ROOTS = (
    "02-java-advanced", "03-database-architecture", "04-distributed-system",
    "05-middleware-architecture", "06-system-architecture",
    "07-performance-engineering", "08-high-availability", "09-engineering-governance",
)
FRONT_MATTER = "---"


def read_meta(path: Path) -> dict:
    text = path.read_text(encoding="utf-8", errors="replace")
    if not text.startswith(FRONT_MATTER):
        return {}
    parts = text.split(FRONT_MATTER)
    if len(parts) < 3:
        return {}
    try:
        data = yaml.safe_load(parts[1])
    except yaml.YAMLError:
        return {}
    return data if isinstance(data, dict) else {}


def collect() -> dict:
    topics = []
    for area in KNOWLEDGE_ROOTS:
        for readme in sorted((ROOT / area).rglob("README.md")):
            topics.append(readme.parent.relative_to(ROOT).as_posix())

    bodies = []
    for area in KNOWLEDGE_ROOTS:
        for md in (ROOT / area).rglob("*.md"):
            if md.name in {"README.md", "task.md", "exercises.md"}:
                continue
            bodies.append(md)

    status_counts: dict[str, int] = {}
    for md in bodies:
        status = read_meta(md).get("status", "draft/no-metadata")
        status_counts[status] = status_counts.get(status, 0) + 1
    body_topic_dirs = {md.parent.relative_to(ROOT).as_posix() for md in bodies}

    progress_file = ROOT / "01-roadmap" / "learning-progress.md"
    progress_text = progress_file.read_text(encoding="utf-8", errors="replace")
    completed = progress_text.count("| completed |")

    experiment_assets = []
    lab = ROOT / "10-projects" / "project-04-performance-lab"
    for report in sorted(lab.rglob("verification.md")):
        text = report.read_text(encoding="utf-8", errors="replace")
        experiment_assets.append({
            "path": report.relative_to(ROOT).as_posix(),
            "has_pass": "PASS" in text,
            "has_failure_fixed": "FAIL" in text,
        })

    return {
        "topic_entries": len(topics),
        "knowledge_bodies": len(bodies),
        "topic_dirs_with_body": len(body_topic_dirs),
        "topic_dirs_without_body": len(set(topics) - body_topic_dirs),
        "body_status": dict(sorted(status_counts.items())),
        "personal_completed_rows": completed,
        "experiment_reports": experiment_assets,
        "note": "资产指标，不代表个人能力等级；个人完成须学习者证据与评审确认。",
    }


def main() -> int:
    data = collect()
    if "--json" in sys.argv:
        print(json.dumps(data, ensure_ascii=False, indent=2))
        return 0
    print(f"专题入口（规划覆盖）：{data['topic_entries']}")
    print(f"已建正文目录：{data['topic_dirs_with_body']}；仅索引占位目录：{data['topic_dirs_without_body']}")
    print(f"知识正文文件：{data['knowledge_bodies']}，状态分布：{data['body_status']}")
    print(f"个人 learning-progress completed 行：{data['personal_completed_rows']}")
    print(f"实验验证报告：{len(data['experiment_reports'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())