# E28 配置中心 Prometheus 采集端到端验证：
# 启动配置中心（18081，Basic 认证）、写 prometheus.yml + 密码文件，用真实 Prometheus 抓取，
# 断言 up=1 且业务指标（longpoll_* / publish_*）被抓到。
param(
  [int]$AppPort = 18081,
  [int]$MysqlPort = 13306,
  [int]$PromPort = 19091,
  [string]$PrometheusExe = ''
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e28'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect('127.0.0.1', $MysqlPort); $t.Close()
} catch { Write-Host "E28 BLOCKED: MySQL 127.0.0.1:$MysqlPort not reachable"; exit 2 }
$jar = Join-Path $repo '10-projects\project-03-config-governance\target\config-governance-1.0.0-SNAPSHOT.jar'
if (-not (Test-Path $jar)) { Write-Host 'E28 BLOCKED: config-governance jar missing'; exit 2 }
if (-not $PrometheusExe -or -not (Test-Path $PrometheusExe)) { Write-Host 'E28 BLOCKED: prometheus.exe not provided'; exit 2 }

# 账号：随机密码 + BCrypt
$password = [Guid]::NewGuid().ToString('N').Substring(0, 16)
$hash = ((& powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'e25-gen-hash.ps1') -Password $password) | Select-Object -Last 1).Trim()
if ($hash -notmatch '^\$2[aby]\$\d{2}\$.{53}$') { Write-Host "E28 BLOCKED: bad hash"; exit 2 }

& 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe' -h 127.0.0.1 -P $MysqlPort -uroot --protocol=tcp `
  -e "CREATE DATABASE IF NOT EXISTS config_e28;" | Out-Null
$env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/config_e28?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
$env:DB_USER = 'root'
$env:DB_PASSWORD = ''
$env:SERVER_PORT = "$AppPort"
$env:SQL_INIT_MODE = 'always'
$env:SPRING_APPLICATION_JSON = (@{ 'config.auth.users.alice' = $hash } | ConvertTo-Json -Compress)

$app = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jar) -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput (Join-Path $work 'app.out') -RedirectStandardError (Join-Path $work 'app.err')
$appPid = $app.Id
$prom = $null
try {
  # 等应用就绪
  $deadline = (Get-Date).AddSeconds(60); $ready = $false
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/health" -TimeoutSec 2 -UseBasicParsing
      if ($r.StatusCode -eq 200) { $ready = $true; break }
    } catch { }
    Start-Sleep -Milliseconds 500
  }
  if (-not $ready) { Write-Host 'E28 FAIL: app not ready'; Get-Content (Join-Path $work 'app.err') -Tail 10; exit 1 }

  # 无认证访问 prometheus 端点应 401；带 Basic 应 200
  try { Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/prometheus" -TimeoutSec 5 -UseBasicParsing | Out-Null; $anon = 200 }
  catch { $anon = [int]$_.Exception.Response.StatusCode }
  $pair = "alice:$password"
  $b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($pair))
  $r = Invoke-WebRequest -Uri "http://127.0.0.1:$AppPort/actuator/prometheus" -Headers @{ Authorization = "Basic $b64" } -TimeoutSec 5 -UseBasicParsing
  Write-Host "E28 anon_status=$anon auth_status=$($r.StatusCode) bytes=$($r.Content.Length)"
  $authOk = ($anon -eq 401) -and ($r.StatusCode -eq 200)

  # 写 password_file + prometheus.yml
  $pwFile = Join-Path $work 'config_auth_password'
  [IO.File]::WriteAllText($pwFile, $password, [Text.UTF8Encoding]::new($false))
  $cfg = @"
global:
  scrape_interval: 2s
scrape_configs:
  - job_name: config-governance
    metrics_path: /actuator/prometheus
    basic_auth:
      username: alice
      password_file: '$($pwFile -replace '\\','/')'
    static_configs:
      - targets: ['127.0.0.1:$AppPort']
"@
  $cfgFile = Join-Path $work 'prometheus.yml'
  [IO.File]::WriteAllText($cfgFile, $cfg, [Text.UTF8Encoding]::new($false))
  $prom = Start-Process -FilePath $PrometheusExe -ArgumentList @('--config.file', $cfgFile,
    '--storage.tsdb.path', (Join-Path $work 'prom-data'), '--web.listen-address', "127.0.0.1:$PromPort") `
    -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $work 'prom.out') -RedirectStandardError (Join-Path $work 'prom.err')
  Start-Sleep -Seconds 8
  $qr = (Invoke-WebRequest -Uri "http://127.0.0.1:$PromPort/api/v1/query?query=up%7Bjob%3D%22config-governance%22%7D" -TimeoutSec 10 -UseBasicParsing).Content | ConvertFrom-Json
  $up = if ($qr.data.result.Count -gt 0) { $qr.data.result[0].value[1] } else { '0' }
  Write-Host "E28 prometheus_scrape_up=$up"
  $q2 = "http://127.0.0.1:$PromPort/api/v1/query?query=count(config_longpoll_active%7Bjob%3D%22config-governance%22%7D)"
  $qr2 = (Invoke-WebRequest -Uri $q2 -TimeoutSec 10 -UseBasicParsing).Content | ConvertFrom-Json
  $gaugeCnt = if ($qr2.data.result.Count -gt 0) { $qr2.data.result[0].value[1] } else { '0' }
  Write-Host "E28 config_longpoll_active_series=$gaugeCnt"
  $ok = $authOk -and ($up -eq '1') -and ([double]$gaugeCnt -gt 0)
  Write-Host "RESULT $(if ($ok) {'PASS'} else {'FAIL'}) E28"
  if ($ok) { exit 0 } else { exit 1 }
} finally {
  if ($prom -and -not $prom.HasExited) { Stop-Process -Id $prom.Id -Force -ErrorAction SilentlyContinue }
  if ($app -and -not $app.HasExited) { Stop-Process -Id $appPid -Force -ErrorAction SilentlyContinue }
}