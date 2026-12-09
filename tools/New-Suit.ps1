param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[a-z0-9][a-z0-9_-]{0,31}$')]
    [string]$SuitId,

    [Parameter(Mandatory = $true)]
    [string]$DisplayName,

    [Parameter(Mandatory = $true)]
    [string]$PluginDataFolder
)

$ErrorActionPreference = 'Stop'
$PluginDataFolder = [System.IO.Path]::GetFullPath($PluginDataFolder)
$sourceTemplates = Join-Path (Split-Path -Parent $PSScriptRoot) 'templates'
if (-not (Test-Path $sourceTemplates)) {
    $sourceTemplates = Join-Path $PluginDataFolder 'templates'
}
if (-not (Test-Path $sourceTemplates)) {
    throw "Template directory not found. Expected: $sourceTemplates"
}

$modelDir = Join-Path $PluginDataFolder "model\$SuitId"
$shopDir = Join-Path $PluginDataFolder 'shop'
$shopFile = Join-Path $shopDir "$SuitId.yml"
if (Test-Path $modelDir) { throw "Model package already exists: $modelDir" }
if (Test-Path $shopFile) { throw "Shop file already exists: $shopFile" }

New-Item -ItemType Directory -Force -Path $modelDir, $shopDir | Out-Null
$utf8NoBom = New-Object System.Text.UTF8Encoding -ArgumentList $false
$replacements = @{
    'my_suit' = $SuitId
    '我的新套裝' = $DisplayName
    '我的新套裝抽獎箱' = "$DisplayName 抽獎箱"
}

foreach ($file in @(
    @{ Source = 'model.yml'; Target = (Join-Path $modelDir 'model.yml') },
    @{ Source = 'particles.yml'; Target = (Join-Path $modelDir 'particles.yml') },
    @{ Source = 'shop.yml'; Target = $shopFile }
)) {
    $content = Get-Content -LiteralPath (Join-Path $sourceTemplates $file.Source) -Raw -Encoding UTF8
    foreach ($key in $replacements.Keys) { $content = $content.Replace($key, $replacements[$key]) }
    [System.IO.File]::WriteAllText($file.Target, $content, $utf8NoBom)
}

Write-Host "Created suit package '$SuitId' at $PluginDataFolder" -ForegroundColor Green
Write-Host 'Review model nodes, particles, rewards and probabilities, then open /styleforge admin and click the reload button.' -ForegroundColor Yellow
