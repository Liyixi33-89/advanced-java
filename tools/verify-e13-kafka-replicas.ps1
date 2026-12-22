# E13 Kafka 多副本与 broker 宕机演练：启动 3 节点 KRaft 集群（3 broker + 3 controller），
# 运行 lab.kafka.KafkaReplicaFailoverLab（由实验进程 kill 一个 broker 模拟宕机）。
# 依赖：KafkaHome 下的 Kafka 4.1.2 libs（不依赖 kafka .bat：Windows 新版无 wmic）。
param(
  [string]$KafkaHome = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\kafka\kafka_2.13-4.1.2',
  [string]$WorkDir = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\kafka\quorum',
  [int]$BrokerPortBase = 19092
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path (Join-Path $KafkaHome 'libs'))) {
  Write-Host 'E13 BLOCKED: KafkaHome libs not found'
  exit 2
}
$libs = (Get-ChildItem (Join-Path $KafkaHome 'libs') -Filter '*.jar' | ForEach-Object { $_.FullName }) -join ';'
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
$pids = @()
$procs = @()
try {
  # 清理旧目录（避免上次残留元数据）
  Get-ChildItem $WorkDir -Directory -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue

  $controllerQuorum = "1@127.0.0.1:$($BrokerPortBase + 1),2@127.0.0.1:$($BrokerPortBase + 3),3@127.0.0.1:$($BrokerPortBase + 5)"
  $controllerBootstrap = "127.0.0.1:$($BrokerPortBase + 1),127.0.0.1:$($BrokerPortBase + 3),127.0.0.1:$($BrokerPortBase + 5)"
  $clusterId = (java -cp $libs kafka.tools.StorageTool random-uuid 2>$null | Select-Object -Last 1).Trim()
  Write-Host "E13 clusterId=$clusterId"

  for ($i = 1; $i -le 3; $i++) {
    $nodeDir = Join-Path $WorkDir "node$i"
    $logDir = (Join-Path $nodeDir 'logs') -replace '\\', '/'
    New-Item -ItemType Directory -Force -Path (Join-Path $nodeDir 'logs') | Out-Null
    $brokerPort = $BrokerPortBase + ($i - 1) * 2
    $controllerPort = $brokerPort + 1
    $cfg = @"
process.roles=broker,controller
node.id=$i
controller.quorum.voters=$controllerQuorum
controller.quorum.bootstrap.servers=$controllerBootstrap
listeners=PLAINTEXT://127.0.0.1:$brokerPort,CONTROLLER://127.0.0.1:$controllerPort
advertised.listeners=PLAINTEXT://127.0.0.1:$brokerPort,CONTROLLER://127.0.0.1:$controllerPort
inter.broker.listener.name=PLAINTEXT
controller.listener.names=CONTROLLER
listener.security.protocol.map=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT
log.dirs=$logDir
num.partitions=1
offsets.topic.replication.factor=3
transaction.state.log.replication.factor=3
transaction.state.log.min.isr=2
group.initial.rebalance.delay.ms=0
auto.create.topics.enable=false
replica.lag.time.max.ms=5000
"@
    $cfgPath = Join-Path $nodeDir 'server.properties'
    Set-Content -Path $cfgPath -Value $cfg -Encoding ASCII
    & java -cp $libs kafka.tools.StorageTool format -t $clusterId -c $cfgPath 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "format node$i failed" }
  }

  # 启动 3 个节点
  for ($i = 1; $i -le 3; $i++) {
    $nodeDir = Join-Path $WorkDir "node$i"
    $cfgPath = Join-Path $nodeDir 'server.properties'
    $out = Join-Path $nodeDir 'broker.out'
    $err = Join-Path $nodeDir 'broker.err'
    $p = Start-Process -FilePath 'java' -ArgumentList @('-cp', $libs, 'kafka.Kafka', $cfgPath) -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err
    $procs += $p
    $pids += $p.Id
    Set-Content -Path (Join-Path $nodeDir 'broker.pid') -Value $p.Id -Encoding ASCII
  }
  Write-Host "E13 pids=$($pids -join ',')"

  # 等待三个端口就绪（最多 60s）
  $deadline = (Get-Date).AddSeconds(60)
  while ((Get-Date) -lt $deadline) {
    $ready = 0
    for ($i = 1; $i -le 3; $i++) {
      $port = $BrokerPortBase + ($i - 1) * 2
      try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $tcp.Connect('127.0.0.1', $port)
        $tcp.Close()
        $ready++
      } catch { }
    }
    if ($ready -eq 3) { break }
    Start-Sleep -Milliseconds 500
  }
  if ($ready -ne 3) { throw "only $ready/3 brokers listening" }

  # 编译并运行 E13 实验（实验内部会 kill node 再重启：通过 ProcessHandle 操作 PID）
  $out = Join-Path $WorkDir 'classes'
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e13-kafka-replicas\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
  & javac -encoding UTF-8 --release 21 -proc:none -cp $libs -d $out $sources
  if ($LASTEXITCODE -ne 0) { throw 'compile E13 failed' }

  $bootstrap = "127.0.0.1:$BrokerPortBase,127.0.0.1:$($BrokerPortBase + 2),127.0.0.1:$($BrokerPortBase + 4)"
  & java '-Dstdout.encoding=UTF-8' "-Dkafka.bootstrap=$bootstrap" "-Dkafka.quorum.dir=$WorkDir" "-Dkafka.home=$KafkaHome" -cp "$out;$libs" lab.kafka.KafkaReplicaFailoverLab
  $code = $LASTEXITCODE
  Write-Host "E13 exit=$code"
  exit $code
} finally {
  # 清理：停止本脚本启动的进程 + 任何 node 目录记录的 pid
  for ($i = 1; $i -le 3; $i++) {
    $pidFile = Join-Path $WorkDir "node$i\broker.pid"
    if (Test-Path $pidFile) {
      $pidValue = (Get-Content $pidFile | Select-Object -First 1).Trim()
      if ($pidValue -match '^\d+$') { Stop-Process -Id ([int]$pidValue) -Force -ErrorAction SilentlyContinue }
    }
  }
  foreach ($p in $procs) { if ($p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
}
