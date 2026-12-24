# E23 Redis 主从切换丢锁：自启 Redis 主(6390)+从(6391)，运行 lab.failover.RedisFailoverLockLab。
# 依赖本机 redis-server.exe（C:\Program Files\Redis\redis-server.exe）；不安装服务，数据目录 .session_tmps/redis-failover。
param(
  [string]$RedisServer = 'C:\Program Files\Redis\redis-server.exe',
  [int]$MasterPort = 6390,
  [int]$ReplicaPort = 6391,
  [string]$WorkDir = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\redis-failover'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path $RedisServer)) { Write-Host 'E23 BLOCKED: redis-server.exe not found'; exit 2 }
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
$procs = @()
try {
  $masterDir = Join-Path $WorkDir 'master'
  $replicaDir = Join-Path $WorkDir 'replica'
  New-Item -ItemType Directory -Force -Path $masterDir, $replicaDir | Out-Null

  $master = Start-Process -FilePath $RedisServer -ArgumentList @('--port', "$MasterPort", '--bind', '127.0.0.1',
    '--dir', $masterDir, '--save', '""', '--appendonly', 'no') -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $masterDir 'redis.out') -RedirectStandardError (Join-Path $masterDir 'redis.err')
  $procs += $master
  $replica = Start-Process -FilePath $RedisServer -ArgumentList @('--port', "$ReplicaPort", '--bind', '127.0.0.1',
    '--dir', $replicaDir, '--save', '""', '--appendonly', 'no', '--slaveof', '127.0.0.1', "$MasterPort") -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $replicaDir 'redis.out') -RedirectStandardError (Join-Path $replicaDir 'redis.err')
  $procs += $replica

  # 等两个端口就绪
  $deadline = (Get-Date).AddSeconds(20)
  $ready = 0
  while ((Get-Date) -lt $deadline) {
    $ready = 0
    foreach ($port in @($MasterPort, $ReplicaPort)) {
      try {
        $t = New-Object System.Net.Sockets.TcpClient
        $t.Connect('127.0.0.1', $port); $t.Close(); $ready++
      } catch { }
    }
    if ($ready -eq 2) { break }
    Start-Sleep -Milliseconds 300
  }
  if ($ready -ne 2) { throw "only $ready/2 redis ports ready" }

  $m2 = Join-Path $env:USERPROFILE '.m2\repository'
  $jars = @(
    (Join-Path $m2 'redis\clients\jedis\3.8.0\jedis-3.8.0.jar'),
    (Join-Path $m2 'org\apache\commons\commons-pool2\2.12.1\commons-pool2-2.12.1.jar'),
    (Join-Path $m2 'org\slf4j\slf4j-api\2.0.11\slf4j-api-2.0.11.jar'),
    (Join-Path $m2 'ch\qos\logback\logback-classic\1.4.14\logback-classic-1.4.14.jar'),
    (Join-Path $m2 'ch\qos\logback\logback-core\1.4.14\logback-core-1.4.14.jar')
  )
  foreach ($jar in $jars) {
    if (-not (Test-Path $jar)) { Write-Host "E23 BLOCKED: missing $jar"; exit 2 }
  }
  $cp = ($jars -join ';')

  $out = Join-Path $WorkDir 'classes'
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e23-redis-failover-lock\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
  & javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
  if ($LASTEXITCODE -ne 0) { Write-Host 'E23 FAIL: compile'; exit 1 }

  & java '-Dstdout.encoding=UTF-8' "-De23.master.port=$MasterPort" "-De23.replica.port=$ReplicaPort" -cp "$out;$cp" lab.failover.RedisFailoverLockLab
  $code = $LASTEXITCODE
  Write-Host "E23 exit=$code"
  exit $code
} finally {
  foreach ($p in $procs) { if ($p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
}