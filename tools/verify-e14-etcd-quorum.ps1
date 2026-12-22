# E14 多节点 etcd 分区演练：启动 3 节点 etcd 集群，kill 节点验证 quorum 保留/丢失语义。
# 依赖：.session_tmps/etcd/etcd-v3.5.17-windows-amd64/etcd.exe（不安装系统服务）。
param(
  [string]$EtcdExe = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\etcd\etcd-v3.5.17-windows-amd64\etcd.exe',
  [string]$WorkDir = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\etcd\quorum',
  [int]$ClientBase = 22379
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path $EtcdExe)) { Write-Host 'E14 BLOCKED: etcd.exe not found'; exit 2 }
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
$procs = @()
$pids = @()
try {
  Get-ChildItem $WorkDir -Directory -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
  $initialCluster = "node1=http://127.0.0.1:32379,node2=http://127.0.0.1:32381,node3=http://127.0.0.1:32383"
  for ($i = 1; $i -le 3; $i++) {
    $nodeDir = Join-Path $WorkDir "node$i"
    New-Item -ItemType Directory -Force -Path $nodeDir | Out-Null
    $clientPort = $ClientBase + ($i - 1) * 2
    $peerPort = 32379 + ($i - 1) * 2
    $etcdArgs = @(
      '--name', "node$i",
      '--data-dir', (Join-Path $nodeDir 'data'),
      '--listen-client-urls', "http://127.0.0.1:$clientPort",
      '--advertise-client-urls', "http://127.0.0.1:$clientPort",
      '--listen-peer-urls', "http://127.0.0.1:$peerPort",
      '--initial-advertise-peer-urls', "http://127.0.0.1:$peerPort",
      '--initial-cluster', $initialCluster,
      '--initial-cluster-token', 'e14-quorum',
      '--initial-cluster-state', 'new'
    )
    $p = Start-Process -FilePath $EtcdExe -ArgumentList $etcdArgs -PassThru -WindowStyle Hidden `
      -RedirectStandardOutput (Join-Path $nodeDir 'etcd.out') -RedirectStandardError (Join-Path $nodeDir 'etcd.err')
    $procs += $p
    $pids += $p.Id
    Set-Content -Path (Join-Path $nodeDir 'etcd.pid') -Value $p.Id -Encoding ASCII
  }
  Write-Host "E14 pids=$($pids -join ',')"
  $deadline = (Get-Date).AddSeconds(40)
  $ready = 0
  while ((Get-Date) -lt $deadline) {
    $ready = 0
    for ($i = 1; $i -le 3; $i++) {
      $port = $ClientBase + ($i - 1) * 2
      try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $tcp.Connect('127.0.0.1', $port); $tcp.Close(); $ready++
      } catch { }
    }
    if ($ready -eq 3) { break }
    Start-Sleep -Milliseconds 500
  }
  if ($ready -ne 3) { throw "only $ready/3 etcd nodes listening" }

  $out = Join-Path $WorkDir 'classes'
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e14-etcd-quorum\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
  & javac -encoding UTF-8 --release 21 -proc:none -d $out $sources
  if ($LASTEXITCODE -ne 0) { throw 'compile E14 failed' }

  $bootstrap = "http://127.0.0.1:$ClientBase,http://127.0.0.1:$($ClientBase + 2),http://127.0.0.1:$($ClientBase + 4)"
  & java '-Dstdout.encoding=UTF-8' "-Detcd.endpoints=$bootstrap" "-Detcd.quorum.dir=$WorkDir" "-Detcd.exe=$EtcdExe" -cp $out lab.scheduler.EtcdPartitionDrill
  $code = $LASTEXITCODE
  Write-Host "E14 exit=$code"
  exit $code
} finally {
  for ($i = 1; $i -le 3; $i++) {
    $pidFile = Join-Path $WorkDir "node$i\etcd.pid"
    if (Test-Path $pidFile) {
      $pidValue = (Get-Content $pidFile | Select-Object -First 1).Trim()
      if ($pidValue -match '^\d+$') { Stop-Process -Id ([int]$pidValue) -Force -ErrorAction SilentlyContinue }
    }
  }
  foreach ($p in $procs) { if ($p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
}