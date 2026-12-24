# E21 Saga/TCC 对比实验：需要临时 MySQL(13306) + mysql-connector-j 8.3.0（m2）。
# 未就绪标记 BLOCKED，不伪造 PASS。
param(
  [string]$MysqlHost = '127.0.0.1',
  [int]$MysqlPort = 13306
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e21'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect($MysqlHost, $MysqlPort); $t.Close()
} catch {
  Write-Host "E21 BLOCKED: MySQL ${MysqlHost}:${MysqlPort} not reachable"
  exit 2
}

$cp = Join-Path $env:USERPROFILE '.m2\repository\com\mysql\mysql-connector-j\8.3.0\mysql-connector-j-8.3.0.jar'
if (-not (Test-Path $cp)) { Write-Host 'E21 BLOCKED: mysql-connector-j jar missing'; exit 2 }

$out = Join-Path $work 'classes'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e21-saga-tcc\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
if ($LASTEXITCODE -ne 0) { Write-Host 'E21 FAIL: compile'; exit 1 }

& java '-Dstdout.encoding=UTF-8' "-De21.db.host=$MysqlHost" "-De21.db.port=$MysqlPort" -cp "$out;$cp" lab.saga.SagaTccLab
$code = $LASTEXITCODE
Write-Host "E21 exit=$code"
exit $code