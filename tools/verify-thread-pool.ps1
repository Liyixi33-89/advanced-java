# 线程池实验室验证脚本：编译 + 运行 E1~E5 + 负样本。
# 通过条件：E1~E5 退出码均为 0，且 NEG（故意写错断言）退出码非 0。
# 失败或环境阻塞一律非零退出，不用输出关键词冒充成功。
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)

$repoRoot = Split-Path -Parent $PSScriptRoot
$labDir = Join-Path $repoRoot '10-projects\project-04-performance-lab\thread-pool'
$source = Join-Path $labDir 'src\main\java\lab\threadpool\ThreadPoolLab.java'
$buildDir = Join-Path $labDir '.build\classes'

$javacCmd = Get-Command javac -ErrorAction SilentlyContinue
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javacCmd -or -not $javaCmd) {
    Write-Host 'BLOCKED: javac/java not found on PATH'
    exit 2
}
if (-not (Test-Path -LiteralPath $source)) {
    Write-Host "FAIL: source not found: $source"
    exit 1
}

New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
Write-Host "JDK: $(& $javaCmd.Source -version 2>&1 | Select-Object -First 1)"
Write-Host "compiling: $source"
& $javacCmd.Source -encoding UTF-8 -d $buildDir $source 2>&1 | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) {
    Write-Host "FAIL: javac exit code $LASTEXITCODE"
    exit 1
}

$failed = @()
foreach ($experiment in @('E1', 'E2', 'E3', 'E4', 'E5')) {
    Write-Host "--- $experiment ---"
    & $javaCmd.Source -cp $buildDir lab.threadpool.ThreadPoolLab $experiment 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) {
        Write-Host "FAIL: $experiment exit code $LASTEXITCODE"
        $failed += $experiment
    }
}

Write-Host '--- NEG (expected to fail) ---'
& $javaCmd.Source -cp $buildDir lab.threadpool.ThreadPoolLab NEG 2>&1 | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -eq 0) {
    Write-Host 'FAIL: NEG returned 0; the harness cannot detect a failed assertion'
    $failed += 'NEG'
}

if ($failed.Count -gt 0) {
    Write-Host "FAIL: $($failed -join ', ')"
    exit 1
}
Write-Host 'PASS: E1-E5 all exit 0, NEG exits non-zero'
exit 0
