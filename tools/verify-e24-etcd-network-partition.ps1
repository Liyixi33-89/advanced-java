# E24 调度真实网络分区演练：在 WSL2 Ubuntu (root) 内启动 3 节点 etcd 集群，
# 用 iptables 阻断 node1 的网络（进程仍活）模拟真实网络分区。
# 依赖：WSL2 Ubuntu + iptables + /opt/e24/etcd-v3.5.17-linux-amd64/etcd（不在则自动下载）。
param(
  [string]$WslDistro = 'Ubuntu',
  [string]$RepoWin = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA'
)
$ErrorActionPreference = 'Stop'

$probe = wsl -d $WslDistro -u root -- bash -c "command -v iptables >/dev/null && echo OK || echo NO" 2>&1
if ($probe.Trim() -ne 'OK') { Write-Host 'E24 BLOCKED: WSL iptables unavailable'; exit 2 }

$etcdCheck = wsl -d $WslDistro -u root -- bash -c "test -x /opt/e24/etcd-v3.5.17-linux-amd64/etcd && echo OK || echo NO" 2>&1
if ($etcdCheck.Trim() -ne 'OK') {
  Write-Host 'E24 preparing etcd linux binary in WSL...'
  wsl -d $WslDistro -u root -- bash -c "mkdir -p /opt/e24 && cd /opt/e24 && curl -sL -o etcd.tar.gz https://github.com/etcd-io/etcd/releases/download/v3.5.17/etcd-v3.5.17-linux-amd64.tar.gz && tar xzf etcd.tar.gz" | Out-Null
}

$scriptPath = Join-Path $RepoWin 'tools\e24-run-wsl.sh'
$wslPath = ($scriptPath -replace '\\','/') -replace '^C:', '/mnt/c'

wsl -d $WslDistro -u root -- bash "$wslPath" 2>&1 | Select-Object -Last 20
$code = $LASTEXITCODE
Write-Host "E24 wrapper exit=$code"
exit $code
