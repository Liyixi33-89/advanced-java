# E20 Redis 分布式锁正确性实验：需要本机 Redis 6379 + Jedis 3.8.0（m2）。
# 未就绪标记 BLOCKED，不伪造 PASS。
param(
  [string]$RedisHost = '127.0.0.1',
  [int]$RedisPort = 6379
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e20'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect($RedisHost, $RedisPort); $t.Close()
} catch {
  Write-Host "E20 BLOCKED: Redis ${RedisHost}:${RedisPort} not reachable"
  exit 2
}

$m2 = Join-Path $env:USERPROFILE '.m2\repository'
$jars = @(
  (Join-Path $m2 'redis\clients\jedis\3.8.0\jedis-3.8.0.jar'),
  (Join-Path $m2 'org\apache\commons\commons-pool2\2.12.1\commons-pool2-2.12.1.jar'),
  (Join-Path $m2 'org\slf4j\slf4j-api\2.0.11\slf4j-api-2.0.11.jar'),
  (Join-Path $m2 'ch\qos\logback\logback-classic\1.4.14\logback-classic-1.4.14.jar'),
  (Join-Path $m2 'ch\qos\logback\logback-core\1.4.14\logback-core-1.4.14.jar')
)
foreach ($jar in $jars) {
  if (-not (Test-Path $jar)) { Write-Host "E20 BLOCKED: missing $jar"; exit 2 }
}
$cp = ($jars -join ';')

$out = Join-Path $work 'classes'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e20-redis-lock\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
if ($LASTEXITCODE -ne 0) { Write-Host 'E20 FAIL: compile'; exit 1 }

& java '-Dstdout.encoding=UTF-8' "-De20.redis.host=$RedisHost" "-De20.redis.port=$RedisPort" -cp "$out;$cp" lab.lock.RedisLockLab
$code = $LASTEXITCODE
Write-Host "E20 exit=$code"
exit $code