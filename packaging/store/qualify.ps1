# SPDX-License-Identifier: AGPL-3.0-only
#Requires -Version 5.1

[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Package,
    [Parameter(Mandatory)] [string] $Receipt
)

$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -cne 'true' -or $env:RUNNER_ENVIRONMENT -cne 'github-hosted' -or
        $env:RUNNER_OS -cne 'Windows') {
    throw 'The test certificate may only be trusted on a GitHub-hosted Windows runner.'
}
if ($PSEdition -eq 'Core') {
    & powershell.exe -NoProfile -File $PSCommandPath -Package $Package -Receipt $Receipt
    exit $LASTEXITCODE
}

$name = 'Cernunos.Slimdeo.Test'
$publisher = 'CN=Slimdeo Packaging Test'
$product = Get-Item -LiteralPath $Package
$receiptPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Receipt)
if ($product.PSIsContainer -or $product.Extension -ne '.msix' -or (Test-Path -LiteralPath $receiptPath)) {
    throw 'Select an unsigned test MSIX and a new receipt path.'
}
if (Get-AppxPackage -Name $name) {
    throw 'The test package must be absent before qualification.'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::OpenRead($product.FullName)
try {
    $manifests = @($archive.Entries | Where-Object FullName -eq 'AppxManifest.xml')
    if ($manifests.Count -ne 1 -or ($archive.Entries | Where-Object FullName -eq 'AppxSignature.p7x')) {
        throw 'Expected an unsigned MSIX with one package manifest.'
    }
    $xmlSettings = [Xml.XmlReaderSettings]::new()
    $xmlSettings.DtdProcessing = [Xml.DtdProcessing]::Prohibit
    $xmlSettings.XmlResolver = $null
    $xmlSettings.MaxCharactersInDocument = 65536
    $stream = $manifests[0].Open()
    try {
        $reader = [Xml.XmlReader]::Create($stream, $xmlSettings)
        try {
            $manifest = [Xml.XmlDocument]::new()
            $manifest.XmlResolver = $null
            $manifest.Load($reader)
        } finally { $reader.Dispose() }
    } finally { $stream.Dispose() }
    $namespace = [Xml.XmlNamespaceManager]::new($manifest.NameTable)
    $namespace.AddNamespace('appx', 'http://schemas.microsoft.com/appx/manifest/foundation/windows10')
    $identities = $manifest.SelectNodes('/appx:Package/appx:Identity', $namespace)
    if ($identities.Count -ne 1 -or $identities[0].GetAttribute('Name') -cne $name -or
            $identities[0].GetAttribute('Publisher') -cne $publisher -or
            $identities[0].GetAttribute('ProcessorArchitecture') -cne 'x64') {
        throw 'Only the dedicated x64 test identity is allowed.'
    }
    $version = $identities[0].GetAttribute('Version')
} finally { $archive.Dispose() }

function Find-SignTool {
    $onPath = Get-Command signtool.exe -CommandType Application -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }
    $sdk = Join-Path ${env:ProgramFiles(x86)} 'Windows Kits\10\bin'
    $versions = Get-ChildItem -LiteralPath $sdk -Directory | Where-Object Name -Match '^\d+(\.\d+){3}$' |
        Sort-Object { [version]$_.Name } -Descending
    $architectures = if ($env:RUNNER_ARCH -eq 'ARM64') { @('arm64', 'x64') } else { @('x64') }
    foreach ($sdkVersion in $versions) {
        foreach ($architecture in $architectures) {
            $candidate = Join-Path $sdkVersion.FullName "$architecture\signtool.exe"
            if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
        }
    }
    throw 'SignTool was not found in the Windows SDK.'
}

Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

[ComImport]
[Guid("2E941141-7F97-4756-BA1D-9DECDE894A3D")]
[InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface ISlimdeoPackageActivation
{
    [PreserveSig]
    int ActivateApplication(
        [MarshalAs(UnmanagedType.LPWStr)] string appUserModelId,
        [MarshalAs(UnmanagedType.LPWStr)] string arguments,
        uint options,
        out uint processId);
}

public static class SlimdeoPackageActivation
{
    public static uint Start(string appUserModelId, string arguments)
    {
        var type = Type.GetTypeFromCLSID(new Guid("45BA127D-10A8-46EA-8AB7-56EA9078943C"), true);
        var manager = (ISlimdeoPackageActivation)Activator.CreateInstance(type);
        try
        {
            uint processId;
            Marshal.ThrowExceptionForHR(manager.ActivateApplication(appUserModelId, arguments, 0, out processId));
            return processId;
        }
        finally
        {
            Marshal.FinalReleaseComObject(manager);
        }
    }
}
'@

function Invoke-SlimdeoPackage([string] $AppId, [string[]] $Arguments, [string] $Report) {
    # Windows path components cannot contain quotes. Quote every named argument to preserve spaces.
    $commandLine = ($Arguments | ForEach-Object { '"' + $_ + '"' }) -join ' '
    $launchId = [SlimdeoPackageActivation]::Start($AppId, $commandLine)
    $process = Get-Process -Id $launchId -ErrorAction SilentlyContinue
    if ($process) {
        try {
            if (-not $process.WaitForExit(120000)) {
                if ($process.ProcessName -ieq 'Slimdeo') { $process.Kill() }
                throw "Timed out waiting for $AppId to exit."
            }
        } finally { $process.Dispose() }
    }
    $values = @{}
    foreach ($line in Get-Content -LiteralPath $Report -Encoding UTF8) {
        $fields = $line -split '=', 2
        if ($fields.Count -ne 2 -or $values.ContainsKey($fields[0])) { throw "Invalid report: $Report" }
        $values[$fields[0]] = $fields[1]
    }
    return $values
}

function Expand-ReferenceMediaTools([string] $UnsignedPackage, [string] $Destination) {
    # WindowsApps executables run in Slimdeo's package context. Use copies from the
    # same MSIX for fixture generation and independent output checks in this script.
    [void][IO.Directory]::CreateDirectory($Destination)
    $packageArchive = [IO.Compression.ZipFile]::OpenRead($UnsignedPackage)
    try {
        foreach ($entry in $packageArchive.Entries) {
            if ($entry.FullName -cmatch '^app/media/(ffmpeg\.exe|ffprobe\.exe|[A-Za-z0-9._-]+\.dll)$') {
                $target = Join-Path $Destination $Matches[1]
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target)
            }
        }
    } finally { $packageArchive.Dispose() }
    foreach ($tool in @('ffmpeg.exe', 'ffprobe.exe')) {
        if (-not (Test-Path -LiteralPath (Join-Path $Destination $tool) -PathType Leaf)) {
            throw "The unsigned MSIX does not contain the reference tool $tool."
        }
    }
}

$unsignedHash = (Get-FileHash -LiteralPath $product.FullName -Algorithm SHA256).Hash
$signTool = Find-SignTool
# Use the runner's shared scratch directory so the packaged process and this script read the same receipts.
$work = Join-Path $env:RUNNER_TEMP ('slimdeo-store-' + [Guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($work)
$certificate = $null
$source = $null
$sourceHash = $null
try {
    $signedPackage = Join-Path $work 'Slimdeo-test-signed.msix'
    $publicCertificate = Join-Path $work 'slimdeo-test.cer'
    [IO.File]::Copy($product.FullName, $signedPackage)
    $certificate = New-SelfSignedCertificate -Type CodeSigningCert -Subject $publisher `
        -CertStoreLocation 'Cert:\CurrentUser\My' -KeyExportPolicy NonExportable -NotAfter ([DateTime]::Now.AddHours(2))
    & $signTool sign /fd SHA256 /s My /sha1 $certificate.Thumbprint $signedPackage
    if ($LASTEXITCODE -ne 0) { throw 'SignTool could not sign the temporary test copy.' }
    Export-Certificate -Cert $certificate -FilePath $publicCertificate | Out-Null
    Import-Certificate -FilePath $publicCertificate -CertStoreLocation 'Cert:\LocalMachine\TrustedPeople' | Out-Null

    Add-AppxPackage -Path $signedPackage
    $installed = @(Get-AppxPackage -Name $name)
    if ($installed.Count -ne 1 -or $installed[0].Publisher -cne $publisher -or
            $installed[0].Version.ToString() -ne $version) {
        throw 'The test package did not register the expected publisher and version.'
    }
    $app = $installed[0]
    $appId = $app.PackageFamilyName + '!Slimdeo'
    $runtime = Join-Path $app.InstallLocation 'runtime'
    $ffmpeg = Join-Path $app.InstallLocation 'app\media\ffmpeg.exe'
    $ffprobe = Join-Path $app.InstallLocation 'app\media\ffprobe.exe'
    $state = Join-Path $work 'state'
    $windowReport = Join-Path $work 'window.txt'
    $window = Invoke-SlimdeoPackage $appId @("--state-dir=$state", '--language=fr', "--smoke-window=$windowReport") $windowReport
    if ($window.status -ne 'ready' -or $window.language -ne 'fr' -or $window.javaVersion -notmatch '^25(\.|\+)' -or
            $window.javaHome -ne $runtime) {
        throw 'The registered application did not open its French window with the embedded runtime.'
    }

    $referenceTools = Join-Path $work 'reference-media'
    Expand-ReferenceMediaTools $product.FullName $referenceTools
    $referenceFfmpeg = Join-Path $referenceTools 'ffmpeg.exe'
    $referenceFfprobe = Join-Path $referenceTools 'ffprobe.exe'
    $source = Join-Path $work 'Original avec audio.mkv'
    & $referenceFfmpeg -nostdin -v error -n -f lavfi -i 'testsrc2=size=320x180:rate=25' `
        -f lavfi -i 'sine=frequency=350:sample_rate=48000' -t 4 -c:v ffv1 -pix_fmt yuv420p -c:a pcm_s16le $source
    if ($LASTEXITCODE -ne 0) { throw 'The reference FFmpeg could not create the qualification source.' }
    $sourceHash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
    $output = Join-Path $work 'AV1 qualifie.mkv'
    $conversionReport = Join-Path $work 'conversion.txt'
    $conversion = Invoke-SlimdeoPackage $appId @("--state-dir=$state", "--qualify-input=$source",
        "--qualify-output=$output", "--qualify-report=$conversionReport") $conversionReport
    if ($conversion.status -ne 'published' -or $conversion.bundledMedia -ne 'true' -or
            $conversion.ffmpegPath -ne $ffmpeg -or $conversion.ffprobePath -ne $ffprobe -or
            $conversion.targetVmaf -ne '95' -or $conversion.javaHome -ne $runtime) {
        throw 'The registered application did not publish with its embedded tools.'
    }
    $score = [decimal]::Parse($conversion.vmaf, [Globalization.CultureInfo]::InvariantCulture)
    $sourceSize = (Get-Item -LiteralPath $source).Length
    $outputSize = (Get-Item -LiteralPath $output).Length
    if ($score -lt 95 -or $score -gt 100 -or $outputSize -le 0 -or $outputSize -ge $sourceSize -or
            $outputSize -ne [long]$conversion.candidateBytes -or $sourceSize -ne [long]$conversion.sourceBytes) {
        throw 'The published candidate did not meet the full-video score and size checks.'
    }
    $codec = & $referenceFfprobe -v error -select_streams v:0 -show_entries stream=codec_name -of 'default=nw=1:nk=1' $output
    if ($LASTEXITCODE -ne 0 -or ($codec -join [Environment]::NewLine) -ne 'av1') {
        throw 'The output did not contain AV1 video.'
    }
} finally {
    try {
        Get-AppxPackage -Name $name | Where-Object Publisher -CEQ $publisher |
            ForEach-Object { Remove-AppxPackage -Package $_.PackageFullName }
        if (Get-AppxPackage -Name $name) { throw 'The test package is still registered after removal.' }
        if ($sourceHash -and (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $sourceHash) {
            throw 'Qualification modified the original media.'
        }
    } finally {
        try {
            if ($certificate) {
                $trusted = 'Cert:\LocalMachine\TrustedPeople\' + $certificate.Thumbprint
                $private = 'Cert:\CurrentUser\My\' + $certificate.Thumbprint
                try {
                    if (Test-Path -LiteralPath $trusted) { Remove-Item -LiteralPath $trusted }
                } finally {
                    if (Test-Path -LiteralPath $private) { Remove-Item -LiteralPath $private -DeleteKey }
                }
            }
        } finally { Remove-Item -LiteralPath $work -Recurse -Force }
    }
}

if ((Get-FileHash -LiteralPath $product.FullName -Algorithm SHA256).Hash -ne $unsignedHash) {
    throw 'The unsigned submission test package changed during qualification.'
}
$lines = @(
    "Test MSIX identity: $name ($version)"
    "Unsigned package SHA-256: $unsignedHash"
    'Installed on the GitHub-hosted Windows runner with a temporary local test certificate.'
    "French window and bundled Java $($window.javaVersion) verified through package activation."
    "Published AV1 with packaged FFmpeg $($conversion.ffmpegVersion), whole-video VMAF $score."
    "Reduced the test video from $sourceSize to $outputSize bytes. The original SHA-256 was unchanged."
    'Test package and certificate removed. No signed copy retained.'
)
[void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($receiptPath))
$file = [IO.File]::Open($receiptPath, [IO.FileMode]::CreateNew)
try {
    $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join "`n") + "`n")
    $file.Write($bytes, 0, $bytes.Length)
} finally { $file.Dispose() }
$lines
