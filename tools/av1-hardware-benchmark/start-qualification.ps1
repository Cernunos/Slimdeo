# SPDX-License-Identifier: AGPL-3.0-only
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
$revision = (Get-Content -Raw (Join-Path $PSScriptRoot 'revision.json') | ConvertFrom-Json).revision
$installed = Join-Path $env:LOCALAPPDATA 'Slimdeo-Desktop/app'
$config = Join-Path $installed 'Slimdeo.cfg'
if (-not (Test-Path -LiteralPath $config) -or
    -not ((Get-Content -Raw -LiteralPath $config).Contains("-Dslimdeo.source.revision=$revision"))) {
    throw 'Installez d abord le nouvel EXE Slimdeo issu de la meme execution GitHub.'
}
$media = Join-Path $installed 'media'
$gpus = @(Get-CimInstance Win32_VideoController | Where-Object Name -like '*AMD*')
if ($gpus.Count -eq 0) { throw 'Aucune carte AMD detectee. Le parcours Slimdeo normal utilise le CPU.' }
$gpu = $gpus[0]
if ($gpus.Count -gt 1) {
    for ($i=0; $i -lt $gpus.Count; $i++) { Write-Host "$($i+1). $($gpus[$i].Name)" }
    $choice = [int](Read-Host 'Choisir le modele Radeon (numero de la liste)')
    if ($choice -lt 1 -or $choice -gt $gpus.Count) { throw 'Choix invalide.' }
    $gpu = $gpus[$choice-1]
}
Write-Host "GPU : $($gpu.Name) / $($gpu.DriverVersion)"
Write-Host 'L essai compare CPU et Radeon, conserve les originaux et utilise ses propres dossiers temporaires.'
Write-Host 'Le binaire FFmpeg de qualification sera telecharge et verifie. Seuls launcher-checkpoint.json et les rapports summary.json et checkpoint.json sont a partager, meme si le test est interrompu.'
$dialog = New-Object System.Windows.Forms.OpenFileDialog
$dialog.Title = 'Choisir 3 a 5 videos courtes (Annuler = mires uniquement)'
$dialog.Multiselect = $true
$dialog.Filter = 'Videos|*.mp4;*.mov;*.mkv;*.avi;*.wmv;*.mts;*.m2ts|Tous les fichiers|*.*'
$selected = @()
try {
    if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $selected = @($dialog.FileNames) }
} finally { $dialog.Dispose() }
$adapter = Read-Host 'Indice DXGI Radeon (Entree = 0)'
if (-not $adapter) { $adapter = 0 }
$adapter = [int]$adapter
if ($adapter -lt 0) { throw 'Indice invalide.' }
$base = Join-Path ([Environment]::GetFolderPath('MyDocuments')) ('Slimdeo-qualification-' + [Guid]::NewGuid().ToString('N'))
$manifest = $null
if ($selected.Count -gt 0) {
    $manifest = Join-Path $env:TEMP ('slimdeo-selection-' + [Guid]::NewGuid().ToString('N') + '.tsv')
    $rows = @("id`tgroup`tpath`tprofile`tcohort")
    for ($i=0; $i -lt $selected.Count; $i++) {
        $id = 'capture' + ($i+1).ToString('000')
        $rows += "$id`t$id`t$($selected[$i])`tuser-video`treserve"
    }
    $rows | Set-Content -LiteralPath $manifest -Encoding UTF8
}
try {
    $arguments = @{Adapter=$adapter; GpuName=$gpu.Name; MediaDirectory=$media; OutputDirectory=$base;
        PreparedKit=$PSScriptRoot; Repeats=3; Processors=[Math]::Min(256,[Environment]::ProcessorCount)}
    if ($manifest) { $arguments.Corpus=$manifest }
    & (Join-Path $PSScriptRoot 'tools/av1-hardware-benchmark/run-windows.ps1') @arguments
    Write-Host "Termine. Rapports a transmettre : $base\results\summary.json et checkpoint.json"
} finally {
    if ($manifest) { Remove-Item -LiteralPath $manifest -ErrorAction SilentlyContinue }
}
