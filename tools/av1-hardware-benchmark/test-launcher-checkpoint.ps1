# SPDX-License-Identifier: AGPL-3.0-only
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -ne 5) { throw 'Exercise the Windows PowerShell 5.1 contract.' }
. (Join-Path $PSScriptRoot 'launcher-checkpoint.ps1')
$root = Join-Path $env:TEMP ('slimdeo-checkpoint-test-' + [Guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path $root)
try {
    $path = Join-Path $root 'launcher-checkpoint.json'
    Write-LauncherCheckpoint -Path $path -Phase DOWNLOADING -Status RUNNING -ElapsedMilliseconds 2
    Write-LauncherCheckpoint -Path $path -Phase VERIFYING_DOWNLOAD -Status FAILED -ElapsedMilliseconds 3
    $record = Get-Content -Raw -LiteralPath $path | ConvertFrom-Json
    if ($record.schema -ne 1 -or $record.state -ne 'FAILED' -or $record.phase -ne 'VERIFYING_DOWNLOAD' -or $record.elapsed_ms -ne 3) {
        throw 'Second checkpoint was not saved.'
    }
    if (@($record.PSObject.Properties).Count -ne 5 -or @(Get-ChildItem -LiteralPath $root -Filter '*.tmp').Count -ne 0) {
        throw 'Unexpected checkpoint fields or temporary files.'
    }
    $failed = Join-Path $root 'early-failure'
    $expectedFailure = $false
    try { & (Join-Path $PSScriptRoot 'run-windows.ps1') -Adapter -1 -OutputDirectory $failed }
    catch { $expectedFailure = $true }
    $early = Get-Content -Raw -LiteralPath (Join-Path $failed 'launcher-checkpoint.json') | ConvertFrom-Json
    if (-not $expectedFailure -or $early.state -ne 'FAILED' -or $early.phase -ne 'VALIDATING') {
        throw 'Early failure was not checkpointed.'
    }
} finally { Remove-Item -LiteralPath $root -Recurse -Force }
