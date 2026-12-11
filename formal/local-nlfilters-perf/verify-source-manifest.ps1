[CmdletBinding()]
param(
    [string]$RepositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
)

$ErrorActionPreference = 'Stop'

$manifestPath = Join-Path $PSScriptRoot 'NicoCacheLocalFiltersPerf\AssetManifest.lean'
if (-not (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
    throw "Lean asset manifest was not found: $manifestPath"
}

$manifestText = Get-Content -Raw -LiteralPath $manifestPath
$manifestPaths = @(
    [regex]::Matches($manifestText, '\{\s*path := "([^"]+)"') |
        ForEach-Object { $_.Groups[1].Value } |
        Sort-Object
)
$trackedPaths = @(
    & git -C $RepositoryRoot ls-files -- local nlFilters |
        Sort-Object
)

if ($manifestPaths.Count -ne ($manifestPaths | Select-Object -Unique).Count) {
    throw 'The Lean asset manifest contains duplicate paths.'
}

$differences = @(
    Compare-Object -ReferenceObject $trackedPaths -DifferenceObject $manifestPaths
)
if ($differences.Count -gt 0) {
    $rendered = $differences | Out-String
    throw "The Lean asset manifest does not match Git-tracked local/nlFilters files:$rendered"
}

Write-Output "PASS Lean asset manifest covers $($trackedPaths.Count) tracked local/nlFilters files."
