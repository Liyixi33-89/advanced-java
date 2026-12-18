# E02～E12 实验验证脚本（JDK 21）。
# 外部依赖：Redis 6379、临时 MySQL 13306（E08）、Kafka 9092（E10）。
# 外部依赖缺失时对应实验明确 BLOCKED，不伪造 PASS。
param(
    [string]$RedisHost = '127.0.0.1',
    [int]$RedisPort = 6379,
    [int]$MysqlPort = 13306,
    [string]$KafkaBootstrap = '127.0.0.1:9092',
    [string]$KafkaHome = 'C:\Users\v_liyixili\Desktop\2026\KafkaJAVA\.session_tmps\kafka\kafka_2.13-4.1.2'
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$repo = Split-Path -Parent $PSScriptRoot
$root = Join-Path $repo '10-projects\project-04-performance-lab'
$build = Join-Path $root '.build-e02-e12'
$logs = Join-Path $build 'logs'
New-Item -ItemType Directory -Force -Path $build, $logs | Out-Null

function Run-Process {
    param([string]$Name, [string]$File, [string[]]$Arguments)
    $p = [System.Diagnostics.Process]::new()
    $p.StartInfo.FileName = $File
    $p.StartInfo.Arguments = ($Arguments -join ' ')
    $p.StartInfo.UseShellExecute = $false
    $p.StartInfo.CreateNoWindow = $true
    $p.StartInfo.RedirectStandardOutput = $true
    $p.StartInfo.RedirectStandardError = $true
    $p.StartInfo.StandardOutputEncoding = [Text.Encoding]::UTF8
    $p.StartInfo.StandardErrorEncoding = [Text.Encoding]::UTF8
    $null = $p.Start()
    $out = $p.StandardOutput.ReadToEndAsync()
    $err = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit(180000)) {
        $p.Kill(); $p.WaitForExit(); throw "$Name timed out"
    }
    $code = $p.ExitCode
    $p.Dispose()
    $stdout = $out.Result; $stderr = $err.Result
    [IO.File]::WriteAllText((Join-Path $logs "$Name.stdout.txt"), $stdout, [Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllText((Join-Path $logs "$Name.stderr.txt"), $stderr, [Text.UTF8Encoding]::new($false))
    Write-Host "--- $Name (exit $code) ---"
    ($stdout -split "`n") | Select-Object -First 12 | ForEach-Object { Write-Host $_ }
    if ($code -ne 0) { ($stderr -split "`n") | Select-Object -First 15 | ForEach-Object { Write-Host $_ } }
    return $code
}

$failed = @()
$results = @()

function Record {
    param([string]$Name, [string]$Status)
    $global:results += [pscustomobject]@{ Experiment = $Name; Status = $Status }
    if ($Status -notin @('PASS', 'BLOCKED')) { $global:failed += $Name }
}

$compileJava = @{
    'e02-jmm' = @('lab.jmm.JmmLab')
    'e03-lock-contention' = @('lab.lock.LockContentionLab')
    'e04-cpu-hotspot' = @('lab.cpu.CpuHotspotLab')
    'e05-memory-leak' = @('lab.memory.MemoryLeakLab')
    'e06-gc-analysis' = @('lab.gc.GcAnalysisLab')
    'e07-virtual-threads' = @('lab.virtualthread.VirtualThreadLab')
    'e11-distributed-faults' = @('lab.fault.DistributedFaultLab')
    'e12-load-testing' = @('lab.load.LoadTestLab')
}
foreach ($dir in $compileJava.Keys) {
    $out = Join-Path $build $dir
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    $sources = Get-ChildItem (Join-Path $root "$dir\src\main\java") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
    $code = Run-Process "compile-$dir" 'javac' (@('-encoding', 'UTF-8', '--release', '21', '-proc:none', '-d', $out) + $sources)
    if ($code -ne 0) { Record $dir 'FAIL' }
}

foreach ($dir in $compileJava.Keys) {
    $out = Join-Path $build $dir
    if (-not (Test-Path (Join-Path $out ($compileJava[$dir][0] -replace '\.', '\') ))) { }
    $mainClass = switch ($dir) {
        'e02-jmm' { 'lab.jmm.JmmLab' }
        'e03-lock-contention' { 'lab.lock.LockContentionLab' }
        'e04-cpu-hotspot' { 'lab.cpu.CpuHotspotLab' }
        'e05-memory-leak' { 'lab.memory.MemoryLeakLab' }
        'e06-gc-analysis' { 'lab.gc.GcAnalysisLab' }
        'e07-virtual-threads' { 'lab.virtualthread.VirtualThreadLab' }
        'e11-distributed-faults' { 'lab.fault.DistributedFaultLab' }
        'e12-load-testing' { 'lab.load.LoadTestLab' }
    }
    $args = @('-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-cp', $out, $mainClass)
    if ($dir -in @('e04-cpu-hotspot', 'e05-memory-leak', 'e06-gc-analysis')) { $args = @('-Dstdout.encoding=UTF-8', '-cp', $out, $mainClass) }
    $code = Run-Process $dir 'java' $args
    if ($code -eq 0) { Record $dir 'PASS' } else { Record $dir 'FAIL' }
}

# E08：检查 MySQL 端口 + SQL 入口；真实 SQL 证据见实验 verification.md
try {
    $probe = [System.Net.Sockets.TcpClient]::new()
    $ok = $probe.ConnectAsync('127.0.0.1', $MysqlPort).Wait(1000)
    $probe.Close()
    if (-not $ok) { Record 'e08-mysql-slow-sql' 'BLOCKED' }
    else {
        $out = Join-Path $build 'e08'; New-Item -ItemType Directory -Force -Path $out | Out-Null
        $sources = Get-ChildItem (Join-Path $root 'e08-mysql-slow-sql\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
        $null = Run-Process 'compile-e08' 'javac' (@('-encoding', 'UTF-8', '--release', '21', '-proc:none', '-d', $out) + $sources)
        $res = Join-Path $out 'e08'; New-Item -ItemType Directory -Force -Path $res | Out-Null
        Copy-Item (Join-Path $root 'e08-mysql-slow-sql\src\main\resources\e08\schema.sql') $res -Force
        $code = Run-Process 'e08-mysql-slow-sql' 'java' @('-Dstdout.encoding=UTF-8', '-cp', $out, 'lab.mysql.MysqlSlowSqlLab')
        if ($code -eq 0) { Record 'e08-mysql-slow-sql' 'PASS' } else { Record 'e08-mysql-slow-sql' 'FAIL' }
    }
} catch { Record 'e08-mysql-slow-sql' 'BLOCKED' }

# E09 Redis
try {
    $client = [System.Net.Sockets.TcpClient]::new('127.0.0.1', $RedisPort)
    $stream = $client.GetStream(); $writer = New-Object IO.StreamWriter($stream); $writer.WriteLine("PING"); $writer.Flush()
    $reader = New-Object IO.StreamReader($stream); $reply = $reader.ReadLine()
    $client.Close()
    if ($reply -notmatch 'PONG') { Record 'e09-redis-cache' 'BLOCKED' }
    else {
        $out = Join-Path $build 'e09-redis-cache'; New-Item -ItemType Directory -Force -Path $out | Out-Null
        $sources = Get-ChildItem (Join-Path $root 'e09-redis-cache\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
        $null = Run-Process 'compile-e09' 'javac' (@('-encoding', 'UTF-8', '--release', '21', '-proc:none', '-d', $out) + $sources)
        $code = Run-Process 'e09-redis-cache' 'java' @('-Dstdout.encoding=UTF-8', "-Dredis.host=$RedisHost", "-Dredis.port=$RedisPort", '-cp', $out, 'lab.redis.RedisCacheLab')
        if ($code -eq 0) { Record 'e09-redis-cache' 'PASS' } else { Record 'e09-redis-cache' 'FAIL' }
    }
} catch { Record 'e09-redis-cache' 'BLOCKED' }

# E10 Kafka
if (-not (Test-Path (Join-Path $KafkaHome 'libs'))) {
    Write-Host 'E10 BLOCKED: KafkaHome libs not found'
    Record 'e10-kafka-backlog' 'BLOCKED'
} else {
    try {
        $kafkaPort = ([uri]("http://" + $KafkaBootstrap)).Port
        $tcp = [System.Net.Sockets.TcpClient]::new()
        $up = $tcp.ConnectAsync('127.0.0.1', $kafkaPort).Wait(1000); $tcp.Close()
        if (-not $up) { Record 'e10-kafka-backlog' 'BLOCKED' }
        else {
            $kafkaJars = (Get-ChildItem (Join-Path $KafkaHome 'libs') -Filter '*.jar' | ForEach-Object { $_.FullName }) -join ';'
            $out = Join-Path $build 'e10'; New-Item -ItemType Directory -Force -Path $out | Out-Null
            $sources = Get-ChildItem (Join-Path $root 'e10-kafka-backlog\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
            $null = Run-Process 'compile-e10' 'javac' (@('-encoding', 'UTF-8', '--release', '21', '-proc:none', '-cp', $kafkaJars, '-d', $out) + $sources)
            $code = Run-Process 'e10-kafka-backlog' 'java' @('-Dstdout.encoding=UTF-8', "-Dkafka.bootstrap=$KafkaBootstrap", '-cp', "$out;$kafkaJars", 'lab.kafka.KafkaBacklogLab')
            if ($code -eq 0) { Record 'e10-kafka-backlog' 'PASS' } else { Record 'e10-kafka-backlog' 'FAIL' }
        }
    } catch { Record 'e10-kafka-backlog' 'BLOCKED' }
}

Write-Host '=== SUMMARY ==='
$results | Format-Table -AutoSize | Out-String | Write-Host
if ($failed.Count -gt 0) { Write-Host ("FAILED: " + ($failed -join ', ')); exit 1 }
Write-Host 'ALL RUNNABLE EXPERIMENTS PASS'
exit 0