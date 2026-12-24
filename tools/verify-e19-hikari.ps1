# E19 HikariCP 连接池耗尽与恢复实验：需要临时 MySQL(13306) + HikariCP 5.0.1 + MySQL 驱动。
# 未就绪标记 BLOCKED，不伪造 PASS。
param(
  [string]$MysqlHost = '127.0.0.1',
  [int]$MysqlPort = 13306
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e19'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect($MysqlHost, $MysqlPort); $t.Close()
} catch {
  Write-Host "E19 BLOCKED: MySQL ${MysqlHost}:${MysqlPort} not reachable"
  exit 2
}

$m2 = Join-Path $env:USERPROFILE '.m2\repository'
$jars = @(
  (Join-Path $m2 'com\zaxxer\HikariCP\5.0.1\HikariCP-5.0.1.jar'),
  (Join-Path $m2 'com\mysql\mysql-connector-j\8.3.0\mysql-connector-j-8.3.0.jar'),
  (Join-Path $m2 'org\slf4j\slf4j-api\2.0.11\slf4j-api-2.0.11.jar'),
  (Join-Path $m2 'ch\qos\logback\logback-classic\1.4.14\logback-classic-1.4.14.jar'),
  (Join-Path $m2 'ch\qos\logback\logback-core\1.4.14\logback-core-1.4.14.jar')
)
foreach ($jar in $jars) {
  if (-not (Test-Path $jar)) { Write-Host "E19 BLOCKED: missing $jar"; exit 2 }
}
$cp = ($jars -join ';')

$out = Join-Path $work 'classes'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e19-hikari-pool\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
if ($LASTEXITCODE -ne 0) { Write-Host 'E19 FAIL: compile'; exit 1 }

& java '-Dstdout.encoding=UTF-8' "-De19.db.host=$MysqlHost" "-De19.db.port=$MysqlPort" -cp "$out;$cp" lab.pool.HikariPoolLab
$code = $LASTEXITCODE
Write-Host "E19 exit=$code"
exit $code