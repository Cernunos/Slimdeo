# SPDX-License-Identifier: AGPL-3.0-only
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][int]$Adapter,
    [string]$GpuName = 'AMD Radeon RX 7900 XTX',
    [string]$OutputDirectory = (Join-Path $env:TEMP ('slimdeo-amf-' + [Guid]::NewGuid().ToString('N'))),
    [string]$MediaDirectory,
    [string]$AmfFfmpeg,
    [string]$Corpus,
    [string]$PreparedKit,
    [ValidateRange(1, 10)][int]$Repeats = 3,
    [ValidateRange(1, 86400)][int]$TimeoutSeconds = 3600,
    [ValidateRange(1, 256)][int]$Processors = [Math]::Min(4, [Environment]::ProcessorCount)
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'launcher-checkpoint.ps1')
if (Test-Path -LiteralPath $OutputDirectory) { throw 'Use a new output directory.' }
$OutputDirectory = (New-Item -ItemType Directory -Path $OutputDirectory).FullName
$receipt = Join-Path $OutputDirectory 'launcher-checkpoint.json'
$clock = [Diagnostics.Stopwatch]::StartNew()
$phase = 'VALIDATING'
Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
Write-Host "Anonymous launcher diagnostic: $receipt"
try {
    if ($Adapter -lt 0) { throw 'Choose the Direct3D adapter index explicitly.' }
    $gpus = @(Get-CimInstance Win32_VideoController | Where-Object Name -eq $GpuName)
    if ($gpus.Count -ne 1 -or -not $gpus[0].DriverVersion) {
        throw 'The target GPU and installed driver must be identifiable. Check Get-CimInstance Win32_VideoController.'
    }
    $driver = $gpus[0].DriverVersion
    $root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
    $python = 'python'
    if ($PreparedKit) {
        $PreparedKit = (Resolve-Path -LiteralPath $PreparedKit).Path
        $python = Join-Path $PreparedKit 'python/python.exe'
        $java = Join-Path $PreparedKit 'runtime/bin/java.exe'
    }
    if ($Corpus) { $Corpus = (Resolve-Path -LiteralPath $Corpus).Path }
    if ($MediaDirectory) { $MediaDirectory = (Resolve-Path -LiteralPath $MediaDirectory).Path }
    if ($AmfFfmpeg) { $AmfFfmpeg = (Resolve-Path -LiteralPath $AmfFfmpeg).Path }
    if (-not $MediaDirectory -or -not $AmfFfmpeg) {
        # Same qualified version and checksum as .github/actions/qualified-ffmpeg.
        $archive = 'ffmpeg-n8.1.4-18-g22b33bc196-win64-gpl-8.1.zip'
        $release = 'https://github.com/FFmpeg-Builds/FFmpeg-Builds/releases/download/autobuild-2026-12-10-15-30'
        $download = Join-Path $OutputDirectory $archive
        $expected = '61a9217fc6a6f3988959354d247b569c1be9c5bfc3fe913b6901d54c9b564138'
        $phase = 'DOWNLOADING'
        Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
        Write-Host "Downloading qualification tools; launcher-checkpoint.json records the last phase."
        Invoke-WebRequest -Uri "$release/$archive" -OutFile $download
        $phase = 'VERIFYING_DOWNLOAD'
        Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
        if ((Get-FileHash -LiteralPath $download -Algorithm SHA256).Hash -ne $expected) {
            throw 'FFmpeg archive checksum mismatch.'
        }
        $tools = Join-Path $OutputDirectory 'tools'
        $phase = 'EXTRACTING'
        Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
        Expand-Archive -LiteralPath $download -DestinationPath $tools
        $bin = Join-Path $tools "$([IO.Path]::GetFileNameWithoutExtension($archive))/bin"
        if (-not $MediaDirectory) { $MediaDirectory = $bin }
        if (-not $AmfFfmpeg) { $AmfFfmpeg = Join-Path $bin 'ffmpeg.exe' }
    }

    Push-Location $root
    try {
        if (-not $PreparedKit) {
            $phase = 'COMPILING'
            Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
            & .\mvnw.cmd --batch-mode --no-transfer-progress "-DskipTests" compile
            if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
        }
        $results = Join-Path $OutputDirectory 'results'
        $arguments = @(
            'tools/av1-hardware-benchmark/compare_amf.py', $results,
            '--media', $MediaDirectory, '--amf-ffmpeg', $AmfFfmpeg,
            '--adapter', $Adapter, '--expected-gpu', $GpuName, '--driver-version', $driver,
            '--repeats', $Repeats, '--processors', $Processors, '--timeout-seconds', $TimeoutSeconds
        )
        if ($Corpus) { $arguments += @('--corpus', $Corpus) }
        if ($PreparedKit) { $arguments += @('--prepared', $PreparedKit, '--java', $java) }
        Write-Host "Rapports anonymises : $results\summary.json et $results\checkpoint.json"
        $phase = 'PYTHON'
        Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status RUNNING -ElapsedMilliseconds $clock.ElapsedMilliseconds
        & $python -E -s @arguments
        $code = $LASTEXITCODE
        Write-Host "Fin du processus de qualification (code $code)."
        if ($code -ne 0) { throw "Qualification incomplete (code $code)." }
        Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status COMPLETE -ElapsedMilliseconds $clock.ElapsedMilliseconds
    } finally {
        Pop-Location
    }
} catch {
    Write-LauncherCheckpoint -Path $receipt -Phase $phase -Status FAILED -ElapsedMilliseconds $clock.ElapsedMilliseconds
    throw
}
