<#
.SYNOPSIS
Regenerates the shared protocol vectors and runs both Phase 1 conformance suites.

.EXAMPLE
powershell -ExecutionPolicy Bypass -File tools\run-phase1-tests.ps1

Expected result: 40 C# tests passed; 27/27 Kotlin vectors passed.
#>
$ErrorActionPreference = 'Stop'
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$env:DOTNET_NOLOGO = '1'

$root = (Split-Path -Parent $MyInvocation.MyCommand.Path) | Split-Path -Parent
Set-Location $root

$found = Get-Command dotnet -ErrorAction SilentlyContinue
if (-not $found) { throw '.NET SDK not found. Install .NET 10 SDK first.' }
$dotnet = $found.Source

if (-not $env:JAVA_HOME) {
    $java = Get-Command java -ErrorAction SilentlyContinue
    if (-not $java) { throw 'JDK 21 not found. Set JAVA_HOME or put java on PATH.' }
    $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.Source)
}

$kotlinc = Get-Command kotlinc.bat -ErrorAction SilentlyContinue
if (-not $kotlinc) { throw 'Kotlin compiler not found. Install Kotlin or put kotlinc.bat on PATH.' }

Write-Host '=== 1/3 Generating golden vectors ==='
& $dotnet run --project windows/tools/VectorGenerator/VectorGenerator.csproj -v quiet
if ($LASTEXITCODE -ne 0) { throw 'Vector generation failed' }

Write-Host '=== 2/3 C# xUnit suite ==='
& $dotnet test windows/tests/Companion.Protocol.Tests/Companion.Protocol.Tests.csproj -v minimal
if ($LASTEXITCODE -ne 0) { throw 'C# tests failed' }

Write-Host '=== 3/3 Kotlin JVM conformance suite ==='
$sources = Get-ChildItem -Path (Join-Path $root 'android\protocol\src') -Filter '*.kt' -Recurse |
    ForEach-Object { $_.FullName }
$buildDir = Join-Path $root 'android\protocol\build'
New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
$jar = Join-Path $buildDir 'protocol-tests.jar'
& $kotlinc.Source -include-runtime -d $jar $sources
if ($LASTEXITCODE -ne 0) { throw 'Kotlin compilation failed' }
& (Join-Path $env:JAVA_HOME 'bin\java.exe') -jar $jar
if ($LASTEXITCODE -ne 0) { throw 'Kotlin conformance tests failed' }

Write-Host '=== Phase 1 verification complete ==='
