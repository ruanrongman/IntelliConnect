param(
    [string]$JdkHome = "",
    [string]$JarPath = "target\IntelliConnect-1.8-SNAPSHOT.jar",
    [string]$MockLlmUrl = "http://127.0.0.1:18089",
    [int]$ServerPort = 8080,
    [string]$Xmx = "2g",
    [string]$Xms = "1g"
)

$ErrorActionPreference = "Stop"

$javaExe = $null
if (-not [string]::IsNullOrWhiteSpace($JdkHome)) {
    $candidate = Join-Path $JdkHome "bin\java.exe"
    if (Test-Path $candidate) {
        $javaExe = $candidate
    } else {
        throw "Java executable not found at $candidate. Check -JdkHome."
    }
} elseif (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME) -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $javaExe = Join-Path $env:JAVA_HOME "bin\java.exe"
} else {
    $javaCmd = Get-Command java -ErrorAction SilentlyContinue
    if ($javaCmd) {
        $javaExe = $javaCmd.Source
    }
}

if (-not $javaExe) {
    throw "JDK 21 not found. Set JAVA_HOME, add java to PATH, or pass -JdkHome explicitly."
}

if (-not (Test-Path $JarPath)) {
    throw "JAR not found at $JarPath. Build first with: .\mvnw.cmd clean package -DskipTests"
}

Write-Host "[LoadTest Backend] Starting with $javaExe (Xms=$Xms, Xmx=$Xmx, MockLLM=$MockLlmUrl)"

& $javaExe `
    "-Xms$Xms" `
    "-Xmx$Xmx" `
    "-XX:+UseG1GC" `
    "-jar" $JarPath `
    "--server.port=$ServerPort" `
    "--ai.dashscope-base-url=$MockLlmUrl" `
    "--ai.dashscope-key=mock-loadtest-key" `
    "--ai.decision-model.base-url=$MockLlmUrl" `
    "--ai.decision-model.key=mock-loadtest-key" `
    "--ai.custom-llm-provider-url=$MockLlmUrl" `
    "--ai.custom-key=mock-loadtest-key" `
    "--ai.sandbox.enabled=false" `
    "--rodak.mqtt.enabled=false"
