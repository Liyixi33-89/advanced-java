# E26 Prometheus 落地验证：启动交易应用（18082）+ 可选 Prometheus 真实抓取，
# 断言 /actuator/prometheus 暴露业务指标（trading.latency 等，点号转下划线）与 JVM/HikariCP 指标。
# 依赖：临时 MySQL 13306；交易 jar 已构建（mvn -o package -DskipTests）。
param(
  [int]$AppPort = 18082,
  [int]$MysqlPort = 13306,
  [string]$PrometheusExe = ''
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e26'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect('127.0.0.1', $MysqlPort); $t.Close()
} catch {
  Write-Host "E26 BLOCKED: MySQL 127.0.0.1:$MysqlPort not reachable"
  exit 2
}
$jar = Join-Path $repo '10-projects\project-01-trading-platform\target\trading-platform-1.0.0-SNAPSHOT.jar'
if (-not (Test-Path $jar)) { Write-Host 'E26 BLOCKED: trading jar missing'; exit 2 }

# 建库
& 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe' -h 127.0.0.1 -P $MysqlPort -uroot --protocol=tcp `
  -e "CREATE DATABASE IF NOT EXISTS trading_e26;" | Out-Null

$env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/trading_e26?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
$env:DB_USER = 'root'
$env:DB_PASSWORD = ''
$env:SERVER_PORT = "$AppPort"
$env:SQL_INIT_MODE = 'always'

$app = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jar) -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput (Join-Path $work 'app.out') -RedirectStandardError (Join-Path $work 'app.err')
$appPid = $app.Id
try {
  $deadline = (Get-Date).AddSeconds(60)
  $ready = $false
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/health" -TimeoutSec 2 -UseBasicParsing
      if ($r.StatusCode -eq 200) { $ready = $true; break }
    } catch { }
    Start-Sleep -Milliseconds 500
  }
  if (-not $ready) { Write-Host 'E26 FAIL: app not ready'; exit 1 }

  # 1. 打点：业务请求（下单接口会调用 MetricsRegistry.inc / timer）
  try {
    Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/api/orders" -Method Post -ContentType 'application/json' `
      -Body '{"userId":1,"skuId":9301,"quantity":1}' -TimeoutSec 5 -UseBasicParsing | Out-Null
  } catch { }
  Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/health" -TimeoutSec 5 -UseBasicParsing | Out-Null

  $body = (Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/prometheus" -TimeoutSec 10 -UseBasicParsing).Content
  Write-Host "E26 endpoint bytes=$($body.Length)"
  $lines = $body -split "`n"

  $hits = [ordered]@{}
  foreach ($needle in @('jvm_memory_used_bytes', 'hikaricp_connections', 'http_server_requests_seconds',
      'trading_latency_seconds', 'http_requests_total', 'process_cpu_usage')) {
    $found = $lines | Where-Object { $_ -match [regex]::Escape($needle) } | Select-Object -First 1
    $hits[$needle] = [bool]$found
    Write-Host "E26 metric $needle = $(if ($found) {'PRESENT'} else {'MISSING'})"
  }
  $ok = $hits['jvm_memory_used_bytes'] -and $hits['hikaricp_connections'] -and $hits['http_server_requests_seconds'] -and $hits['trading_latency_seconds'] -and $hits['process_cpu_usage']

  # 2. 可选：真实 Prometheus 抓取
  if ($PrometheusExe -and (Test-Path $PrometheusExe)) {
    $promCfg = Join-Path $work 'prometheus.yml'
    $cfg = @"
global:
  scrape_interval: 2s
scrape_configs:
  - job_name: trading-platform
    metrics_path: /actuator/prometheus
    static_configs:
      - targets: ['127.0.0.1:$AppPort']
"@
    [IO.File]::WriteAllText($promCfg, $cfg, [Text.UTF8Encoding]::new($false))
    $prom = Start-Process -FilePath $PrometheusExe -ArgumentList @('--config.file', $promCfg,
      '--storage.tsdb.path', (Join-Path $work 'prom-data'), '--web.listen-address', '127.0.0.1:19090') `
      -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $work 'prom.out') -RedirectStandardError (Join-Path $work 'prom.err')
    try {
      Start-Sleep -Seconds 8
      $q = "http://127.0.0.1:19090/api/v1/query?query=up%7Bjob%3D%22trading-platform%22%7D"
      $qr = (Invoke-WebRequest -Uri $q -TimeoutSec 10 -UseBasicParsing).Content | ConvertFrom-Json
      $up = if ($qr.data.result.Count -gt 0) { $qr.data.result[0].value[1] } else { '0' }
      Write-Host "E26 prometheus_scrape_up=$up"
      $q2 = "http://127.0.0.1:19090/api/v1/query?query=count(hikaricp_connections%7Bjob%3D%22trading-platform%22%7D)"
      $qr2 = (Invoke-WebRequest -Uri $q2 -TimeoutSec 10 -UseBasicParsing).Content | ConvertFrom-Json
      $cnt = if ($qr2.data.result.Count -gt 0) { $qr2.data.result[0].value[1] } else { '0' }
      Write-Host "E26 prometheus_hikaricp_series=$cnt"
      $ok = $ok -and ($up -eq '1') -and ([double]$cnt -gt 0)
    } finally {
      if ($prom -and -not $prom.HasExited) { Stop-Process -Id $prom.Id -Force -ErrorAction SilentlyContinue }
    }
  }

  Write-Host "RESULT $(if ($ok) {'PASS'} else {'FAIL'}) E26"
  if ($ok) { exit 0 } else { exit 1 }
} finally {
  if ($app -and -not $app.HasExited) { Stop-Process -Id $appPid -Force -ErrorAction SilentlyContinue }
}