param(
    [switch]$SkipCompile,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$SimulatorArgs
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $RepoRoot

try {
    if (-not $SkipCompile) {
        Write-Host "[1/3] Compiling test classes..."
        & .\mvnw.cmd -q test-compile
        if ($LASTEXITCODE -ne 0) {
            throw "mvnw test-compile failed with exit code $LASTEXITCODE"
        }
    }

    $cpFile = Join-Path $RepoRoot "target\loadtest-classpath.txt"
    if (-not $SkipCompile -or -not (Test-Path $cpFile)) {
        Write-Host "[2/3] Resolving Maven test classpath..."
        & .\mvnw.cmd -q dependency:build-classpath -DincludeScope=test "-Dmdep.outputFile=$cpFile"
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to build classpath"
        }
    }

    $depsCp = (Get-Content $cpFile -Raw).Trim()
    $fullCp = "target\test-classes;target\classes;$depsCp"

    Write-Host "[3/3] Launching XiaoZhiLoadSimulator..."
    & java -cp $fullCp top.rslly.iot.loadtest.XiaoZhiLoadSimulator @SimulatorArgs
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
