---
topic-id: security-credentials-supply-chain
stage: L-P5
status: draft
target-level: L5
evidence: theory
env: 仓库已有 check_security.py 轻量扫描；无 SAST/依赖漏洞扫描
prerequisites:
  - ../README.md
  - ../ci-cd/ci-cd-pipeline.md
  - ../../.github/workflows/security-check.yml
updated: 2026-12-22
---

# 安全基线：凭据、依赖与数据边界

## 学习目标

能说明应用安全的常见风险面（凭据泄露、依赖漏洞、注入、越权、敏感数据暴露），能落地最低限度防线（密钥不入库、最小权限、输入校验、参数化查询、日志脱敏），能说明扫描工具的能力边界（不等于安全）。

## 前置检查

1. 为什么「密钥不进仓库」是最基础的一条？如何做环境变量/密钥管理？
2. 依赖漏洞扫描（SCA）能发现什么？发现不了什么？
3. 参数化查询为什么能防 SQL 注入？
4. 越权（水平/垂直）如何防？权限校验应该放在哪一层？
5. 日志里不能出现哪些数据？如何脱敏？

## 原理与架构

- **凭据管理**：密钥/令牌不入库（`check_security.py` 扫描常见标记：私钥、GitHub token、AWS key、password 赋值）；通过环境变量/CI secret/密钥管理服务注入；泄漏后要能轮换。
- **依赖安全**：锁定版本 + 定期 SCA/OSV/Renovate 更新；但「版本新」≠「无漏洞」，需实际扫描与升级策略。
- **注入**：SQL 用 PreparedStatement/参数化（交易项目全部 JdbcTemplate `?` 参数）；命令注入避免拼接 shell；XSS 输出转义。
- **认证/授权**：服务端必须校验（不能只靠前端）；最小权限；越权检查放在数据访问前（资源归属校验）。
- **敏感数据**：传输加密（TLS）、存储脱敏/加密、日志脱敏（手机号/卡号/令牌）；不把回调原文/密码入库。
- **纵深防御**：输入校验、速率限制、审计日志、最小暴露面。

```mermaid
flowchart LR
  A[输入] --> V[参数化/校验]
  V --> AU[认证+授权]
  AU --> D[数据最小化/脱敏]
  D --> L[审计日志]
  S[密钥管理] --> AU
  SCA[依赖扫描] --> B[构建]
```

## 源码定位

概念 + 仓库实现；`tools/check_security.py` 是轻量扫描器。

## 最小实现

- `tools/check_security.py`：扫描凭据标记与构建产物入库，CI 中 `security-check.yml` 运行；`--staged` 模式可在提交前检查。
- 交易项目使用 `JdbcTemplate` 参数化 SQL（如 `WHERE sku_id=?`），无字符串拼接；配置通过环境变量 `DB_URL/DB_USER/DB_PASSWORD` 覆盖，不提交凭据（见 [交易项目 README](../../10-projects/project-01-trading-platform/README.md)）。
- 未做：SAST、CVE 扫描、TLS 配置、权限体系（交易项目无登录/鉴权，最小示例）。

## 业务场景

- 适用：所有进入协作/部署的代码库（最低基线）。
- 不适用：本地一次性试验脚本（但凭据仍不入库）。
- 规模：安全要求随数据敏感度与暴露面提升（公网/资金/个人信息需更强）。

## 故障与边界

| 情况 | 风险 | 处理 |
|---|---|---|
| 密钥提交仓库 | 凭据泄露 | 扫描 + 轮换 + 历史清理 |
| 字符串拼接 SQL | 注入 | 参数化查询 |
| 只前端校验 | 越权绕过 | 服务端强制校验 |
| 日志打印敏感数据 | 泄露 | 脱敏/过滤 |
| 依赖过期 | 已知漏洞 | SCA + 升级策略 |
| 把扫描当安全 | 盲区 | 扫描只是最低基线 |

## 性能

安全措施会增加少量开销（TLS/校验/加密）；未实测，不写性能数据。

## 方案权衡

| 方案 | 收益 | 代价 | 适用 |
|---|---|---|---|
| 扫描 + 约定（本仓库） | 轻量、可执行 | 覆盖有限 | 学习/中小项目 |
| 平台化 SAST/SCA/DAST | 覆盖广 | 成本/误报 | 生产系统 |
| 无任何安全基线 | 零成本 | 高风险 | 不可接受 |

## 项目映射

- [交易项目](../../10-projects/project-01-trading-platform/README.md)：参数化 SQL、凭据用环境变量。
- CI：`.github/workflows/security-check.yml`。

## 验收

- 资产：draft + 仓库 `check_security.py` 与 CI 证据。
- 个人：能列出 5 类常见风险面并给出对应防线与验证方式。

## 演进与复盘

遗留：未接 SAST/SCA/依赖漏洞扫描；未做 TLS 与鉴权体系；未做安全演练（越权/注入测试）。
