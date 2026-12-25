# E25 配置中心 HTTP 连接级压测：真实启动配置中心（18081）+ 临时 MySQL（13306），
# 并发发起长轮询（POST /api/configs/listener）+ 配置读取（GET /api/configs/pull），
# 观测 HTTP 连接级（DeferredResult 挂起）的响应时间、状态码与服务器线程数。
# 依赖：临时 MySQL 13306（需先启动）、本仓库 config-governance 已构建 jar。
param(
  [int]$Port = 18081,
  [int]$MysqlPort = 13306,
  [int]$LongPollCount = 100,
  [int]$PullCount = 200,
  [int]$WaitMs = 3000
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$repo = Split-Path $PSScriptRoot -Parent
$work = Join-Path $repo '.session_tmps\e25'
New-Item -ItemType Directory -Force -Path $work | Out-Null

try {
  $t = New-Object System.Net.Sockets.TcpClient
  $t.Connect('127.0.0.1', $MysqlPort); $t.Close()
} catch {
  Write-Host "E25 BLOCKED: MySQL 127.0.0.1:$MysqlPort not reachable (启动临时 MySQL 后重试)"
  exit 2
}

$jar = Join-Path $repo '10-projects\project-03-config-governance\target\config-governance-1.0.0-SNAPSHOT.jar'
if (-not (Test-Path $jar)) {
  Write-Host 'E25 BLOCKED: config-governance jar missing; run mvn -o package -DskipTests in project-03-config-governance'
  exit 2
}

# 1. 账号：随机密码 + BCrypt 哈希（与 ConfigSecurity 的格式校验一致）
$password = [Guid]::NewGuid().ToString('N').Substring(0, 16)
$hash = (& powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'e25-gen-hash.ps1') -Password $password) |
  Select-Object -Last 1
$hash = $hash.Trim()
if ($hash -notmatch '^\$2[aby]\$\d{2}\$.{53}$') { Write-Host "E25 BLOCKED: bad bcrypt hash: $hash"; exit 2 }

# 2. 建库 + 启动配置中心
& 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe' -h 127.0.0.1 -P $MysqlPort -uroot --protocol=tcp `
  -e "CREATE DATABASE IF NOT EXISTS config_e25" | Out-Null
$env:DB_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/config_e25?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
$env:DB_USER = 'root'
$env:DB_PASSWORD = ''
$env:SERVER_PORT = "$Port"
$env:SQL_INIT_MODE = 'always'
$env:CONFIG_LONG_POLL_DEFAULT_WAIT_MS = "$WaitMs"
# config.auth.users.alice -> BCrypt hash（通过 SPRING_APPLICATION_JSON，避免转义问题）
$json = @{ 'config.auth.users.alice' = $hash; 'config.long-poll.default-wait-ms' = $WaitMs } | ConvertTo-Json -Compress
$env:SPRING_APPLICATION_JSON = $json

$appOut = Join-Path $work 'app.out'
$appErr = Join-Path $work 'app.err'
$app = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jar) -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput $appOut -RedirectStandardError $appErr
$appPid = $app.Id

try {
  # 3. 等 HTTP 就绪
  $deadline = (Get-Date).AddSeconds(60)
  $ready = $false
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/configs/csrf" -TimeoutSec 2 -UseBasicParsing
      if ($r.StatusCode -eq 200) { $ready = $true; break }
    } catch {
      # PS5.1 无 -SkipHttpErrorCheck：未认证时抛 401，说明服务已就绪
      $resp = $_.Exception.Response
      if ($resp -and [int]$resp.StatusCode -eq 401) { $ready = $true; break }
    }
    Start-Sleep -Milliseconds 500
  }
  if (-not $ready) { Write-Host 'E25 FAIL: app not ready in 60s'; Get-Content $appErr -Tail 20; exit 1 }

  # 4. 建 tenant 成员 + 应用 + 发布 v1（直接 SQL，避免 CSRF 复杂度）
  $schemaSql = Join-Path $repo '10-projects\project-03-config-governance\src\main\resources\db\schema.sql'
  & 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe' -h 127.0.0.1 -P $MysqlPort -uroot --protocol=tcp `
    -e "USE config_e25; INSERT IGNORE INTO tenant_member(tenant, operator, role) VALUES ('default','alice','OWNER'); " | Out-Null

  # 用 basic auth 调 CSRF + publish（与真实客户端一致）
  $pair = "alice:$password"
  $b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($pair))
  $csrfResp = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/configs/csrf" -Headers @{ Authorization = "Basic $b64" } -SessionVariable sess -TimeoutSec 5 -UseBasicParsing
  $csrfData = ($csrfResp.Content | ConvertFrom-Json).data
  $csrfHeader = $csrfData.headerName
  $csrfToken = $csrfData.token

  $headers = @{ Authorization = "Basic $b64"; $csrfHeader = $csrfToken }
  $saveBody = '{"tenant":"default","env":"prod","appName":"e25-app","namespace":"public","key":"k1","value":"v1","valueType":"STRING"}'
  Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/configs" -Method Post -Headers $headers -ContentType 'application/json' -Body $saveBody -WebSession $sess -TimeoutSec 5 -UseBasicParsing | Out-Null
  # Spring Security 6 每次请求后轮换 CSRF token → publish 前必须重新取一次
  $csrf2 = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/configs/csrf" -Headers @{ Authorization = "Basic $b64" } -WebSession $sess -TimeoutSec 5 -UseBasicParsing
  $d2 = ($csrf2.Content | ConvertFrom-Json).data
  $headers2 = @{ Authorization = "Basic $b64"; $d2.headerName = $d2.token }
  $pubBody = '{"tenant":"default","env":"prod","appName":"e25-app","namespace":"public"}'
  Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/configs/publish" -Method Post -Headers $headers2 -ContentType 'application/json' -Body $pubBody -WebSession $sess -TimeoutSec 5 -UseBasicParsing | Out-Null

  # 5. 压测：并发长轮询（挂起 WaitMs）与并发读取
  $client = [System.Net.Http.HttpClient]::new()
  $client.Timeout = [TimeSpan]::FromSeconds(30)
  $auth = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("alice:$password"))
  $client.DefaultRequestHeaders.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Basic', $auth)
  $pullUrl = "http://127.0.0.1:$Port/api/configs/pull?appName=e25-app&tenant=default&env=prod&namespace=public"

  # 5a. 并发 pull（连接级：每请求一个 HTTP 连接池连接）
  $sw = [System.Diagnostics.Stopwatch]::StartNew()
  $pullTasks = @()
  for ($i = 0; $i -lt $PullCount; $i++) {
    $pullTasks += $client.GetAsync($pullUrl)
  }
  [System.Threading.Tasks.Task]::WaitAll($pullTasks)
  $sw.Stop()
  $pullOk = ($pullTasks | Where-Object { $_.Result.IsSuccessStatusCode }).Count
  $pullMs = $sw.ElapsedMilliseconds

  # 5b. 并发 long-poll（DeferredResult 挂起）：无变更时等 WaitMs 返回
  # 每个客户端独立 session：先 GET /csrf 拿 token，再 POST /listener（Spring Security 6 每次请求后轮换 token）
  $lpBody = "{`"tenant`":`"default`",`"env`":`"prod`",`"appName`":`"e25-app`",`"namespace`":`"public`",`"waitMs`":$WaitMs}"
  $procBefore = (Get-Process -Id $appPid).Threads.Count
  $lpClients = @()
  $lpTasks = @()
  $swLp = [System.Diagnostics.Stopwatch]::StartNew()
  for ($i = 0; $i -lt $LongPollCount; $i++) {
    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.CookieContainer = [System.Net.CookieContainer]::new()
    $c = [System.Net.Http.HttpClient]::new($handler)
    $c.Timeout = [TimeSpan]::FromSeconds(60)
    $c.DefaultRequestHeaders.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Basic', $auth)
    $csrfGet = $c.GetAsync("http://127.0.0.1:$Port/api/configs/csrf").Result
    $csrfJson = $csrfGet.Content.ReadAsStringAsync().Result | ConvertFrom-Json
    $c.DefaultRequestHeaders.Add($csrfJson.data.headerName, $csrfJson.data.token)
    $content = [System.Net.Http.StringContent]::new($lpBody, [Text.Encoding]::UTF8, 'application/json')
    $lpTasks += $c.PostAsync("http://127.0.0.1:$Port/api/configs/listener", $content)
    $lpClients += $c
  }
  [System.Threading.Tasks.Task]::WaitAll($lpTasks)
  $swLp.Stop()
  $lpOk = ($lpTasks | Where-Object { $_.Result.IsSuccessStatusCode }).Count
  $lpMs = $swLp.ElapsedMilliseconds
  $procAfter = (Get-Process -Id $appPid).Threads.Count
  foreach ($c in $lpClients) { $c.Dispose() }

  # 5c. 观测指标
  $metricsResp = $client.GetAsync("http://127.0.0.1:$Port/api/configs/metrics").Result
  $metrics = $metricsResp.Content.ReadAsStringAsync().Result | ConvertFrom-Json

  Write-Host "E25 pull requests=$PullCount ok=$pullOk elapsedMs=$pullMs"
  Write-Host "E25 longpoll requests=$LongPollCount ok=$lpOk elapsedMs=$lpMs (waitMs=$WaitMs)"
  Write-Host "E25 app threads before=$procBefore after=$procAfter"
  Write-Host "E25 metrics=$($metrics.data | ConvertTo-Json -Compress -Depth 5)"

  $ok = ($pullOk -eq $PullCount) -and ($lpOk -eq $LongPollCount) -and ($lpMs -lt ($WaitMs + 5000)) -and ($lpMs -ge ($WaitMs - 500))
  Write-Host "RESULT $(if ($ok) {'PASS'} else {'FAIL'}) E25"
  if ($ok) { exit 0 } else { exit 1 }
} finally {
  if ($app -and -not $app.HasExited) { Stop-Process -Id $appPid -Force -ErrorAction SilentlyContinue }
}