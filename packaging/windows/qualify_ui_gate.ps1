# SPDX-License-Identifier: AGPL-3.0-only
#Requires -Version 5.1 -PSEdition Desktop

[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Artifacts,
    [Parameter(Mandatory)] [string] $Diagnostics
)

$ErrorActionPreference = 'Stop'
$logDirectory = (New-Item -ItemType Directory -Path $Diagnostics).FullName
$transcript = Join-Path $logDirectory 'installer-ui.txt'
$automaticScreenshot = Join-Path $logDirectory 'installateur-systeme.png'
$frenchScreenshot = Join-Path $logDirectory 'installateur-fr.png'

Start-Transcript -LiteralPath $transcript -NoClobber | Out-Null
try {
    $installers = @(Get-ChildItem -LiteralPath $Artifacts -Filter '*.exe' -File)
    if ($installers.Count -ne 1) {
        throw 'Expected exactly one EXE in the staged artifact bundle.'
    }
    $installer = $installers[0]
    $hashes = @(foreach ($line in Get-Content -LiteralPath (Join-Path $Artifacts 'SHA256SUMS')) {
        if ($line -match '^([0-9a-f]{64}) {2}(.+)$' -and $Matches[2] -ceq $installer.Name) {
            $Matches[1]
        }
    })
    if ($hashes.Count -ne 1) {
        throw 'Expected exactly one SHA-256 entry for the staged EXE.'
    }

    $wizard = Join-Path $PSScriptRoot 'qualify_ui.ps1'
    $candidate = @{ Installer = $installer.FullName; ExpectedSha256 = $hashes[0] }
    Write-Host "Testing the staged EXE, SHA-256 $($hashes[0])."
    & $wizard @candidate -Language auto -Screenshot $automaticScreenshot | Out-Host
    & $wizard @candidate -Language fr -Screenshot $frenchScreenshot | Out-Host

    # Exercise refusal on the same EXE after a clean interactive cancellation.
    $rejected = $false
    try {
        & $wizard @candidate -Language en -ExpectedLanguage fr
    } catch {
        if ($_.Exception.Message -cne "The Slimdeo wizard displayed 'en' instead of 'fr' and was cancelled.") {
            throw
        }
        Write-Host $_.Exception.Message
        $rejected = $true
    }
    if (-not $rejected) {
        throw 'The wizard check accepted an incorrect expected language.'
    }
} catch {
    Write-Host "Installer wizard qualification failed: $($_.Exception.Message)"
    throw
} finally {
    Stop-Transcript | Out-Null
}

Copy-Item -LiteralPath @($transcript, $automaticScreenshot, $frenchScreenshot) -Destination $Artifacts
