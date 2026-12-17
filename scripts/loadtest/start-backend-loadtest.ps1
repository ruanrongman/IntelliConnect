param(
    [string]$JdkHome = "C:\Users\jiahui\.jdks\ms-21.0.13.0.2",
    [string]$JarPath = "target\IntelliConnect-1.8-SNAPSHOT.jar",
    [string]$MockLlmUrl = "http://127.0.0.1:18089",
    [int]$ServerPort = 8080,
    [string]$Xmx = "2g",
    [string]$Xms = "1g"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path "$JdkHome\bin\java.exe")) {
    if (Test-Path "C:\Users\Lenovo\.jdks\ms-21.0.9\bin\java.exe") {
        $JdkHome = "C:\Users\Lenovo\.jdks\ms-21.0.9"
    } else {
        throw "JDK 21 not found at $JdkHome. Pass -JdkHome explicitly."
    }
}

if (-not (Test-Path $JarPath)) {
    throw "JAR not found at $JarPath. Build first with: .\mvnw.cmd clean package -DskipTests"
}

$javaExe = "$JdkHome\bin\java.exe"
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
