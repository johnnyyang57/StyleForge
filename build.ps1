$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

Write-Host '=== StyleForge 1.0.0 / modular suit platform ===' -ForegroundColor Cyan
$javaVer = (cmd.exe /d /c 'java -version 2>&1' | Out-String)
Write-Host $javaVer.Trim()
if ($javaVer -notmatch '"25\.') {
    throw 'StyleForge 1.0.0 requires JDK 25. Select JDK 25 before building.'
}

if (Test-Path '.\gradlew.bat') {
    & .\gradlew.bat clean build
} elseif (Get-Command gradle -ErrorAction SilentlyContinue) {
    & gradle clean build
} else {
    throw 'Gradle 9.9.3 was not found in PATH. Install Gradle 9.9.3 or add gradlew.bat.'
}
if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with exit code $LASTEXITCODE" }

$jarPath = Join-Path $PSScriptRoot 'dist\StyleForge-1.0.0.jar'
if (-not (Test-Path $jarPath)) { throw "Build completed but expected JAR was not found: $jarPath" }
Write-Host "BUILD SUCCESSFUL: $jarPath" -ForegroundColor Green
Write-Host 'Required: Paper 26.3, PacketEvents 2.14.0+, Vault and an Economy provider.' -ForegroundColor Green
Write-Host 'Optional integration: SkinsRestorer 15.x. Discord notifications use the built-in webhook. Players need no client mod or resource pack.' -ForegroundColor Green
