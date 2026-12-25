# E25 辅助：用本地 m2 的 spring-security-crypto 生成 BCrypt 哈希（密码从参数传入，不落盘）。
param(
  [Parameter(Mandatory = $true)][string]$Password
)
$ErrorActionPreference = 'Stop'
$m2 = Join-Path $env:USERPROFILE '.m2\repository\org\springframework\security\spring-security-crypto\6.2.4'
$jar = Get-ChildItem $m2 -Filter 'spring-security-crypto-*.jar' |
  Where-Object { $_.Name -notmatch 'sources|javadoc' } |
  Select-Object -First 1
if (-not $jar) { Write-Host 'E25 BLOCKED: spring-security-crypto jar missing'; exit 2 }
$jcl = Get-ChildItem (Join-Path $env:USERPROFILE '.m2\repository\org\springframework\spring-jcl') -Recurse -Filter 'spring-jcl-*.jar' |
  Where-Object { $_.Name -notmatch 'sources|javadoc' } |
  Select-Object -First 1
if (-not $jcl) { Write-Host 'E25 BLOCKED: spring-jcl jar missing'; exit 2 }
$work = Join-Path (Split-Path $PSScriptRoot -Parent) '.session_tmps\e25'
New-Item -ItemType Directory -Force -Path $work | Out-Null
$src = Join-Path $work 'HashGen.java'
$code = @"
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
public class HashGen {
    public static void main(String[] args) {
        System.out.println(new BCryptPasswordEncoder().encode(args[0]));
    }
}
"@
[IO.File]::WriteAllText($src, $code, [Text.UTF8Encoding]::new($false))
& javac -cp "$($jar.FullName);$($jcl.FullName)" -d $work $src
if ($LASTEXITCODE -ne 0) { Write-Host 'E25 FAIL: compile HashGen'; exit 1 }
& java -cp "$work;$($jar.FullName);$($jcl.FullName)" HashGen $Password
