# E16 Spring 事务传播与失效实验：需要临时 MySQL(13306) + Spring 6.1.6/JDBC/HikariCP 依赖。
# 自动从本地 ~/.m2 拼 classpath；MySQL 未就绪时标记 BLOCKED，不伪造 PASS。
param(
  [string]$MysqlHost = '127.0.0.1',
  [int]$MysqlPort = 13306,
  [int]$MysqlRoot = 3306
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e16'
New-Item -ItemType Directory -Force -Path $work | Out-Null

function Test-Port([string]$hostName, [int]$port) {
  try {
    $t = New-Object System.Net.Sockets.TcpClient
    $t.Connect($hostName, $port); $t.Close(); return $true
  } catch { return $false }
}

if (-not (Test-Port $MysqlHost $MysqlPort)) {
  Write-Host "E16 BLOCKED: MySQL $MysqlHost`:$MysqlPort not reachable"
  exit 2
}

# 从 m2 拼依赖（Spring 6.1.6 + HikariCP 5.0.1 + MySQL 8.3.0 + logback/slf4j）
$m2 = Join-Path $env:USERPROFILE '.m2\repository'
$jars = @()
$patterns = @(
  'org\springframework\spring-core\6.1.6',
  'org\springframework\spring-beans\6.1.6',
  'org\springframework\spring-context\6.1.6',
  'org\springframework\spring-jdbc\6.1.6',
  'org\springframework\spring-tx\6.1.6',
  'org\springframework\spring-aop\6.1.6',
  'org\springframework\spring-expression\6.1.6',
  'org\springframework\spring-jcl\6.1.6',
  'jakarta\annotation\jakarta.annotation-api\2.1.1',
  'com\zaxxer\HikariCP\5.0.1',
  'com\mysql\mysql-connector-j\8.3.0',
  'org\slf4j\slf4j-api\2.0.11',
  'ch\qos\logback\logback-classic\1.4.14',
  'ch\qos\logback\logback-core\1.4.14'
)
foreach ($p in $patterns) {
  $dir = Join-Path $m2 $p
  if (Test-Path $dir) {
    $jar = Get-ChildItem $dir -Filter '*.jar' | Select-Object -First 1
    if ($jar) { $jars += $jar.FullName } else { Write-Host "E16 BLOCKED: missing jar in $p"; exit 2 }
  } else { Write-Host "E16 BLOCKED: missing dependency $p"; exit 2 }
}
$cp = ($jars -join ';')

$out = Join-Path $work 'classes'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = Get-ChildItem (Join-Path $repo '10-projects\project-04-performance-lab\e16-spring-tx\src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 --release 21 -proc:none -cp $cp -d $out $sources
if ($LASTEXITCODE -ne 0) { Write-Host "E16 FAIL: compile"; exit 1 }

& java '-Dstdout.encoding=UTF-8' "-De16.db.url=jdbc:mysql://${MysqlHost}:${MysqlPort}/e16_tx?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC" '-De16.db.user=root' '-De16.db.password=' "-De16.db.root-url=jdbc:mysql://${MysqlHost}:${MysqlPort}/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC" -cp "$out;$cp" lab.tx.TransactionPropagationLab
$code = $LASTEXITCODE
Write-Host "E16 exit=$code"
exit $code