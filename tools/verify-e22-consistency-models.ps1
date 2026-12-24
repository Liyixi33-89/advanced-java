# E22 分布式一致性模型验证：需要临时 MySQL(13306) + etcd(2379)。
# 未就绪标记 BLOCKED，不伪造 PASS。
param(
  [string]$MysqlHost = '127.0.0.1',
  [int]$MysqlPort = 13306,
  [string]$EtcdEndpoint = 'http://127.0.0.1:2379'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e22'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect($MysqlHost, $MysqlPort); $t.Close()
} catch {
  Write-Host "E22 BLOCKED: MySQL ${MysqlHost}:${MysqlPort} not reachable"
  exit 2
}
$etcdPort = ([uri]$EtcdEndpoint).Port
try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect('127.0.0.1', $etcdPort); $t.Close()
} catch {
  Write-Host "E22 BLOCKED: etcd $EtcdEndpoint not reachable"
  exit 2
}

$m2 = Join-Path $env:USERPROFILE '.m2\repository'
$jars = @(
  (Join-Path $m2 'com\mysql\mysql-connector-j\8.3.0\mysql-connector-j-8.3.0.jar'),
  (Join-Path $m2 'com\fasterxml\jackson\core\jackson-databind\2.15.4\jackson-databind-2.15.4.jar'),
  (Join-Path $m2 'com\fasterxml\jackson\core\jackson-core\2.15.4\jackson-core-2.15.4.jar'),
  (Join-Path $m2 'com\fasterxml\jackson\core\jackson-annotations\2.15.4\jackson-annotations-2.15.4.jar')
)
foreach ($jar in $jars) {
  if (-not (Test-Path $jar)) { Write-Host "E22 BLOCKED: missing $jar"; exit 2 }
}
$cp = ($jars -join ';')

$out = Join-Path $work 'classes'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e22-consistency-models\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
if ($LASTEXITCODE -ne 0) { Write-Host 'E22 FAIL: compile'; exit 1 }

& java '-Dstdout.encoding=UTF-8' "-De22.db.host=$MysqlHost" "-De22.db.port=$MysqlPort" "-De22.etcd=$EtcdEndpoint" -cp "$out;$cp" lab.consistency.ConsistencyModelsLab
$code = $LASTEXITCODE
Write-Host "E22 exit=$code"
exit $code