# 线程池实验室验证：JDK 21 编译、E1~E5、负样本；原始输出保存在 .build/logs。
# 标准错误独立留证，避免 PowerShell 5.1 将 Java 正常诊断包装为终止异常。
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)

$repoRoot = Split-Path -Parent $PSScriptRoot
$labDir = Join-Path $repoRoot '10-projects\project-04-performance-lab\thread-pool'
$source = Join-Path $labDir 'src\main\java\lab\threadpool\ThreadPoolLab.java'
$buildDir = Join-Path $labDir '.build\classes'
$logDir = Join-Path $labDir '.build\logs'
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
New-Item -ItemType Directory -Force -Path $buildDir, $logDir | Out-Null

function Invoke-LabProcess {
    param([string]$Executable, [string]$Arguments, [string]$Name)
    $stdout = Join-Path $logDir ($Name + '.stdout.txt')
    $stderr = Join-Path $logDir ($Name + '.stderr.txt')
    $process = [System.Diagnostics.Process]::new()
    $process.StartInfo.FileName = $Executable
    $process.StartInfo.Arguments = $Arguments
    $process.StartInfo.UseShellExecute = $false
    $process.StartInfo.CreateNoWindow = $true
    $process.StartInfo.RedirectStandardOutput = $true
    $process.StartInfo.RedirectStandardError = $true
    $process.StartInfo.StandardOutputEncoding = [Text.Encoding]::UTF8
    $process.StartInfo.StandardErrorEncoding = [Text.Encoding]::UTF8
    try {
        $null = $process.Start()
        $outputTask = $process.StandardOutput.ReadToEndAsync()
        $errorTask = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(30000)) {
            $process.Kill()
            $process.WaitForExit()
            throw "FAIL: $Name exceeded 30 seconds"
        }
        $code = $process.ExitCode
        [IO.File]::WriteAllText($stdout, $outputTask.Result, [Text.Encoding]::UTF8)
        [IO.File]::WriteAllText($stderr, $errorTask.Result, [Text.Encoding]::UTF8)
        foreach ($path in @($stdout, $stderr)) {
            Get-Content -LiteralPath $path -Encoding UTF8 | ForEach-Object { Write-Host $_ }
        }
        Write-Host "EXIT $Name=$code"
        return $code
    } finally {
        $process.Dispose()
    }
}

try {
    if ((Invoke-LabProcess $javaCmd.Source '-version' 'jdk') -ne 0) { exit 2 }
    $compileArgs = '-encoding UTF-8 --release 21 -d "' + $buildDir + '" "' + $source + '"'
    if ((Invoke-LabProcess $javacCmd.Source $compileArgs 'compile') -ne 0) { exit 1 }
    $failed = @()
    foreach ($experiment in @('E1', 'E2', 'E3', 'E4', 'E5')) {
        $runArgs = '-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "' + $buildDir + '" lab.threadpool.ThreadPoolLab ' + $experiment
        if ((Invoke-LabProcess $javaCmd.Source $runArgs $experiment) -ne 0) { $failed += $experiment }
    }
    $negativeArgs = '-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "' + $buildDir + '" lab.threadpool.ThreadPoolLab NEG'
    $negativeCode = Invoke-LabProcess $javaCmd.Source $negativeArgs 'NEG'
    $negativeOutput = Get-Content (Join-Path $logDir 'NEG.stdout.txt') -Encoding UTF8 -Raw
    if ($negativeCode -ne 1 -or $negativeOutput -notmatch 'ASSERT NEG FAIL') {
        Write-Host 'FAIL: NEG did not fail via the intended assertion'
        $failed += 'NEG'
    }
    if ($failed.Count -gt 0) {
        Write-Host "FAIL: $($failed -join ', ')"
        exit 1
    }
    Write-Host 'PASS: E1-E5 exit 0; NEG exits 1 via its assertion'
    exit 0
} catch {
    Write-Host $_.Exception.Message
    exit 1
}
