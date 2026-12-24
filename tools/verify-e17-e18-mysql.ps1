# E17 MySQL MVCC/隔离级别 + E18 MySQL 死锁/锁等待 验证脚本。
# 依赖临时 MySQL(13306)；未就绪标记 BLOCKED，不伪造 PASS。
param(
  [string]$MysqlHost = '127.0.0.1',
  [int]$MysqlPort = 13306
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e17-e18'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect($MysqlHost, $MysqlPort); $t.Close()
} catch {
  Write-Host "E17/E18 BLOCKED: MySQL ${MysqlHost}:${MysqlPort} not reachable"
  exit 2
}

$cp = Join-Path $env:USERPROFILE '.m2\repository\com\mysql\mysql-connector-j\8.3.0\mysql-connector-j-8.3.0.jar'
if (-not (Test-Path $cp)) { Write-Host 'E17/E18 BLOCKED: mysql-connector-j jar missing'; exit 2 }

function Run-Lab([string]$name, [string]$sourceDir, [string]$mainClass) {
  $out = Join-Path $work $name
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $sources = Get-ChildItem $sourceDir -Recurse -Filter *.java | ForEach-Object { $_.FullName }
  & javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
  if ($LASTEXITCODE -ne 0) { Write-Host "$name FAIL: compile"; return 1 }
  & java '-Dstdout.encoding=UTF-8' "-D$($name.Replace('-','')).db.port=$MysqlPort" -cp "$out;$cp" $mainClass
  return $LASTEXITCODE
}

$root = Join-Path $repo '10-projects\project-04-performance-lab'
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d (Join-Path $work 'e17') (Get-ChildItem (Join-Path $root 'e17-mysql-mvcc\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
if ($LASTEXITCODE -ne 0) { Write-Host 'E17 FAIL: compile'; exit 1 }
& java '-Dstdout.encoding=UTF-8' "-De17.db.port=$MysqlPort" -cp "$(Join-Path $work 'e17');$cp" lab.mvcc.MvccIsolationLab
$e17 = $LASTEXITCODE

& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d (Join-Path $work 'e18') (Get-ChildItem (Join-Path $root 'e18-mysql-deadlock\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
if ($LASTEXITCODE -ne 0) { Write-Host 'E18 FAIL: compile'; exit 1 }
& java '-Dstdout.encoding=UTF-8' "-De18.db.port=$MysqlPort" -cp "$(Join-Path $work 'e18');$cp" lab.deadlock.DeadlockLockLab
$e18 = $LASTEXITCODE

Write-Host "SUMMARY e17=$e17 e18=$e18"
if ($e17 -ne 0 -or $e18 -ne 0) { exit 1 }
exit 0