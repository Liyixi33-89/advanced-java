# E15 RocketMQ 事务消息实验：启动 NameServer(9876) + Broker(10911)，运行 lab.rocketmq.TransactionMessageLab。
# 依赖本机 m2 的 org.apache.rocketmq:*:5.3.1；不安装系统服务，数据目录在 .session_tmps/rocketmq。
param(
  [string]$RocketMqCp = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\rocketmq\cp.txt',
  [string]$WorkDir = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\rocketmq'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not (Test-Path $RocketMqCp)) { Write-Host 'E15 BLOCKED: rocketmq classpath not found'; exit 2 }
$libs = (Get-Content $RocketMqCp -Raw).Trim()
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
    $conf = Join-Path $WorkDir 'conf\broker.conf'
    $bp = Start-Process -FilePath 'java' -ArgumentList @('-cp', $libs, 'org.apache.rocketmq.broker.BrokerStartup', '-c', $conf) -PassThru -WindowStyle Hidden `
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
  $cp = $libs
  & javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
  if ($LASTEXITCODE -ne 0) { throw 'compile E15 failed' }
  & java '-Dstdout.encoding=UTF-8' '-Drmq.namesrv=127.0.0.1:9876' -cp "$out;$cp" lab.rocketmq.TransactionMessageLab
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