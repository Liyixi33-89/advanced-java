# E15 RocketMQ 事务消息实验：启动 NameServer(9876) + Broker(10911)，运行 lab.rocketmq.TransactionMessageLab。
# 自包含：若 cp.txt/broker.conf 不存在则自动生成（mvn 解析 m2 中 org.apache.rocketmq:*:5.3.1 的 classpath）。
# 不安装系统服务，数据目录在 .session_tmps/rocketmq。
param(
  [string]$WorkDir = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\rocketmq'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
New-Item -ItemType Directory -Force -Path $WorkDir, (Join-Path $WorkDir 'conf') | Out-Null
$cpFile = Join-Path $WorkDir 'cp.txt'
$confFile = Join-Path $WorkDir 'conf\broker.conf'

if (-not (Test-Path $cpFile)) {
  $pom = Join-Path $WorkDir 'pom.xml'
  if (-not (Test-Path $pom)) {
    $pomText = @"
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>tmp</groupId><artifactId>rmq-cp</artifactId><version>1.0</version>
  <dependencies>
    <dependency><groupId>org.apache.rocketmq</groupId><artifactId>rocketmq-client</artifactId><version>5.3.1</version></dependency>
    <dependency><groupId>org.apache.rocketmq</groupId><artifactId>rocketmq-broker</artifactId><version>5.3.1</version></dependency>
    <dependency><groupId>org.apache.rocketmq</groupId><artifactId>rocketmq-namesrv</artifactId><version>5.3.1</version></dependency>
  </dependencies>
</project>
"@
    Set-Content -Path $pom -Value $pomText -Encoding ASCII
  }
  & mvn -q -o -B -f $pom dependency:build-classpath "-Dmdep.outputFile=$cpFile" | Out-Null
  if (-not (Test-Path $cpFile)) { Write-Host 'E15 BLOCKED: cannot resolve rocketmq classpath'; exit 2 }
}
$libs = (Get-Content $cpFile -Raw).Trim()

if (-not (Test-Path $confFile)) {
  $brokerConf = @"
brokerClusterName = DefaultCluster
brokerName = broker-a
brokerId = 0
deleteWhen = 04
fileReservedTime = 48
brokerRole = ASYNC_MASTER
flushDiskType = ASYNC_FLUSH
namesrvAddr = 127.0.0.1:9876
brokerIP1 = 127.0.0.1
brokerIP2 = 127.0.0.1
listenPort = 10911
storePathRootDir = $($WorkDir -replace '\\','/')/store
storePathCommitLog = $($WorkDir -replace '\\','/')/store/commitlog
autoCreateTopicEnable = true
autoCreateSubscriptionGroup = true
mapedFileSizeCommitLog = 10485760
maxMessageSize = 4194304
transactionCheckInterval = 3000
transactionTimeOut = 4000
"@
  Set-Content -Path $confFile -Value $brokerConf -Encoding ASCII
}

$env:ROCKETMQ_HOME = $WorkDir
$procs = @()
try {
  $nsPort = 9876
  $brokerPort = 10911
  $nsUp = $false
  try { $t = New-Object System.Net.Sockets.TcpClient; $t.Connect('127.0.0.1', $nsPort); $t.Close(); $nsUp = $true } catch { }
  if (-not $nsUp) {
    $p = Start-Process -FilePath 'java' -ArgumentList @('-cp', $libs, 'org.apache.rocketmq.namesrv.NamesrvStartup') -PassThru -WindowStyle Hidden `
      -RedirectStandardOutput (Join-Path $WorkDir 'ns.out') -RedirectStandardError (Join-Path $WorkDir 'ns.err')
    $procs += $p
    Set-Content -Path (Join-Path $WorkDir 'ns.pid') -Value $p.Id -Encoding ASCII
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
      try { $t = New-Object System.Net.Sockets.TcpClient; $t.Connect('127.0.0.1', $nsPort); $t.Close(); break } catch { Start-Sleep -Milliseconds 500 }
    }
  }
  $brokerUp = $false
  try { $t = New-Object System.Net.Sockets.TcpClient; $t.Connect('127.0.0.1', $brokerPort); $t.Close(); $brokerUp = $true } catch { }
  if (-not $brokerUp) {
    $bp = Start-Process -FilePath 'java' -ArgumentList @('-cp', $libs, 'org.apache.rocketmq.broker.BrokerStartup', '-c', $confFile) -PassThru -WindowStyle Hidden `
      -RedirectStandardOutput (Join-Path $WorkDir 'broker.out') -RedirectStandardError (Join-Path $WorkDir 'broker.err')
    $procs += $bp
    Set-Content -Path (Join-Path $WorkDir 'broker.pid') -Value $bp.Id -Encoding ASCII
    $deadline = (Get-Date).AddSeconds(60)
    while ((Get-Date) -lt $deadline) {
      try { $t = New-Object System.Net.Sockets.TcpClient; $t.Connect('127.0.0.1', $brokerPort); $t.Close(); break } catch { Start-Sleep -Milliseconds 500 }
    }
  }

  $out = Join-Path $WorkDir 'classes'
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e15-rocketmq-transaction\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
  & javac -encoding UTF-8 --release 21 -proc:none -cp $libs -d $out $sources
  if ($LASTEXITCODE -ne 0) { throw 'compile E15 failed' }
  & java '-Dstdout.encoding=UTF-8' '-Drmq.namesrv=127.0.0.1:9876' -cp "$out;$libs" lab.rocketmq.TransactionMessageLab
  $code = $LASTEXITCODE
  Write-Host "E15 exit=$code"
  exit $code
} finally {
  foreach ($p in $procs) { if ($p -and -not $p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
  foreach ($name in 'broker.pid', 'ns.pid') {
    $f = Join-Path $WorkDir $name
    if (Test-Path $f) {
      $v = (Get-Content $f | Select-Object -First 1).Trim()
      if ($v -match '^\d+$') { Stop-Process -Id ([int]$v) -Force -ErrorAction SilentlyContinue }
    }
  }
}