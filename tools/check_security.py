#!/usr/bin/env python3
"""轻量发布安全检查：禁止提交凭据标记、忽略产物和常见不安全配置。

这不是 SAST 或供应链 CVE 扫描器；CI 中通过依赖锁定与 OSV/Renovate 进一步补充。
用法：python tools/check_security.py [--staged]
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TEXT_SUFFIXES = {".md", ".java", ".xml", ".yml", ".yaml", ".py", ".ps1", ".txt", ".json", ".toml", ".properties"}
SKIP_PARTS = {".git", ".session_tmps", ".build", ".build-e02-e12", "target", "node_modules", "__pycache__"}
PATTERNS = [
    ("private key", re.compile(r"-----BEGIN (?:RSA |OPENSSH |EC )?PRIVATE KEY-----")),
    ("github token", re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b")),
    ("aws key", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("password assignment", re.compile(r"(?i)(?:password|passwd|secret|token)\s*[:=]\s*['\"][^'\"\s]{8,}['\"]")),
]
SAFE_MARKERS = {"<redacted>", "your-token", "example-token", "password_hash"}


def candidate_files(staged: bool) -> list[Path]:
    if staged:
        out = subprocess.check_output(["git", "diff", "--cached", "--name-only", "--diff-filter=ACMR", "-z"], cwd=ROOT)
        return [ROOT / name for name in out.decode("utf-8").split("\0") if name]
    return sorted(
        p for p in ROOT.rglob("*")
        if p.is_file() and p.suffix.lower() in TEXT_SUFFIXES
        and not any(part in SKIP_PARTS for part in p.parts)
    )


def scan_text(text: str) -> list[str]:
    issues = []
    for label, pattern in PATTERNS:
        for match in pattern.finditer(text):
            if any(marker in match.group(0) for marker in SAFE_MARKERS):
                continue
            issues.append(f"{label}: {match.group(0)[:24]}...")
    return issues


def main() -> int:
    issues = []
    files = candidate_files("--staged" in sys.argv)
    for path in files:
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        for issue in scan_text(text):
            issues.append(f"{path.relative_to(ROOT).as_posix()}: {issue}")
    for suffix in (".jar", ".class"):
        if any(p.suffix == suffix and not any(part in SKIP_PARTS for part in p.parts) for p in ROOT.rglob("*" + suffix)):
            issues.append(f"committed build artifact detected: *{suffix}")
    # 负样本确认检查器不是永远成功
    if not scan_text("token = 'ghp_" + "a" * 30 + "'"):
        issues.append("self-test FAIL: token sample not detected")
    if not scan_text("-----BEGIN " + "PRIVATE KEY-----"):
        issues.append("self-test FAIL: private key sample not detected")
    if issues:
        print("FAIL")
        for item in issues:
            print("  - " + item)
        return 1
    print(f"PASS: scanned {len(files)} files; no credential markers or committed build artifacts")
    return 0


if __name__ == "__main__":
    sys.exit(main())