# SPDX-License-Identifier: AGPL-3.0-only
#Requires -Version 5.1

[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Installer,
    [ValidateSet('auto', 'fr', 'en')] [string] $Language = 'auto',
    [string] $Screenshot,
    [ValidateSet('fr', 'en')] [string] $ExpectedLanguage,
    [ValidatePattern('^[0-9a-f]{64}$')] [string] $ExpectedSha256
)

$ErrorActionPreference = 'Stop'
if ($PSEdition -eq 'Core') {
    # Windows PowerShell has the .NET Framework UI Automation and capture assemblies.
    $forward = @('-NoProfile', '-File', $PSCommandPath, '-Installer', $Installer, '-Language', $Language)
    if ($Screenshot) { $forward += @('-Screenshot', $Screenshot) }
    if ($ExpectedLanguage) { $forward += @('-ExpectedLanguage', $ExpectedLanguage) }
    if ($ExpectedSha256) { $forward += @('-ExpectedSha256', $ExpectedSha256) }
    & powershell.exe @forward
    exit $LASTEXITCODE
}

Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Drawing
if (-not [Environment]::UserInteractive) {
    throw 'The Slimdeo wizard check needs an interactive Windows desktop.'
}

$package = Get-Item -LiteralPath $Installer
if ($package.PSIsContainer -or $package.Extension -ne '.exe') {
    throw 'Select the exact Slimdeo EXE produced by jpackage.'
}

function Get-RegisteredSlimdeo {
    $uninstallKeys = @(
        'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall',
        'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall',
        'HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall'
    )
    foreach ($key in $uninstallKeys) {
        Get-ChildItem -LiteralPath $key -ErrorAction SilentlyContinue | Where-Object {
            $_.GetValue('DisplayName') -eq 'Slimdeo'
        }
    }
}

function Wait-For([scriptblock] $Find, [string] $Description) {
    $clock = [Diagnostics.Stopwatch]::StartNew()
    do {
        try { $item = & $Find }
        catch [System.Windows.Automation.ElementNotAvailableException] { $item = $null }
        if ($item) { return $item }
        Start-Sleep -Milliseconds 250
    } while ($clock.Elapsed.TotalSeconds -lt 45)
    throw "Timed out waiting for $Description."
}

function Get-SetupWindow {
    foreach ($translation in $translations.Values) {
        $condition = [Windows.Automation.PropertyCondition]::new(
            [Windows.Automation.AutomationElement]::NameProperty, $translation.SlimdeoTitle)
        $windows = [Windows.Automation.AutomationElement]::RootElement.FindAll(
            [Windows.Automation.TreeScope]::Children, $condition)
        foreach ($window in $windows) {
            $owner = Get-Process -Id $window.Current.ProcessId -ErrorAction SilentlyContinue
            if ($owner -and ($owner.Id -eq $started.Id -or ($owner.ProcessName -eq 'msiexec' -and
                    $owner.SessionId -eq $session -and $owner.StartTime -ge $launchTime))) {
                return $window
            }
        }
    }
}

function Get-WizardControl($Window, [string] $Label, $ControlType) {
    $selector = [Windows.Automation.PropertyCondition]::new(
        [Windows.Automation.AutomationElement]::ControlTypeProperty, $ControlType)
    $controls = $Window.FindAll([Windows.Automation.TreeScope]::Descendants, $selector)
    foreach ($control in $controls) {
        $name = ([string]$control.Current.Name).Replace('&', '') -replace '\s+', ' '
        if ($name.Trim() -eq $Label.Replace('&', '')) { return $control }
    }
}

function Invoke-WizardButton($Button) {
    $invoke = $Button.GetCurrentPattern([Windows.Automation.InvokePattern]::Pattern)
    $invoke.Invoke()
}

function Test-WizardArtwork([Drawing.Bitmap] $Bitmap) {
    # Sample the navy panel and the mint play mark, independent of OS text rendering.
    $navy = 0
    $mint = 0
    for ($x = [int]($Bitmap.Width * 0.06); $x -lt $Bitmap.Width * 0.29; $x += 4) {
        for ($y = [int]($Bitmap.Height * 0.20); $y -lt $Bitmap.Height * 0.76; $y += 4) {
            $color = $Bitmap.GetPixel($x, $y)
            if ($color.R -lt 65 -and $color.G -lt 95 -and $color.B -gt $color.R + 15) { $navy++ }
            if ($color.G -gt 175 -and $color.B -gt 150 -and $color.G -gt $color.R + 45) { $mint++ }
        }
    }
    return $navy -ge 24 -and $mint -ge 6
}

function Save-VerifiedScreenshot($Window, [string] $Output) {
    if (-not ('SlimdeoWizardCapture' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class SlimdeoWizardCapture
{
    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    public static extern bool PrintWindow(IntPtr window, IntPtr targetContext, uint flags);
}
'@
    }
    $bounds = $Window.Current.BoundingRectangle
    $handle = [IntPtr] $Window.Current.NativeWindowHandle
    $bitmap = [Drawing.Bitmap]::new([int]$bounds.Width, [int]$bounds.Height)
    try {
        $graphics = [Drawing.Graphics]::FromImage($bitmap)
        try {
            $context = $graphics.GetHdc()
            try { $rendered = [SlimdeoWizardCapture]::PrintWindow($handle, $context, 0) }
            finally { $graphics.ReleaseHdc($context) }
            if (-not $rendered -or -not (Test-WizardArtwork $bitmap)) {
                $graphics.CopyFromScreen([int]$bounds.X, [int]$bounds.Y, 0, 0, $bitmap.Size)
            }
        } finally { $graphics.Dispose() }
        if (-not (Test-WizardArtwork $bitmap)) { throw 'The captured wizard does not show the Slimdeo artwork.' }
        $image = [IO.File]::Open([IO.Path]::GetFullPath($Output), [IO.FileMode]::CreateNew)
        try { $bitmap.Save($image, [Drawing.Imaging.ImageFormat]::Png) }
        finally { $image.Dispose() }
    } finally { $bitmap.Dispose() }
}

if (@(Get-RegisteredSlimdeo).Count -ne 0) {
    throw 'The interactive cancellation check needs a desktop without a Slimdeo installation.'
}

$requiredLanguage = $Language
$launch = @{ FilePath = $package.FullName; PassThru = $true }
if ($Language -eq 'auto') {
    $currentLanguage = [Globalization.CultureInfo]::CurrentUICulture.TwoLetterISOLanguageName
    $requiredLanguage = if ($currentLanguage -eq 'fr') { 'fr' } else { 'en' }
} else {
    $launch.ArgumentList = "SLIMDEO_WIZARD_LANGUAGE=$Language"
}
if ($ExpectedLanguage) { $requiredLanguage = $ExpectedLanguage }

$translations = @{}
foreach ($locale in @('en', 'fr')) {
    [xml]$strings = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot "setup-$locale.wxl")
    $labels = @{}
    foreach ($entry in $strings.WixLocalization.String) { $labels[$entry.Id] = $entry.InnerText }
    $translations[$locale] = $labels
}
$hash = (Get-FileHash -LiteralPath $package.FullName -Algorithm SHA256).Hash
if ($ExpectedSha256 -and $hash -ne $ExpectedSha256) {
    throw 'The installer SHA-256 differs from the qualified package manifest.'
}
$installedLauncher = Join-Path $env:LOCALAPPDATA 'Slimdeo-Desktop\Slimdeo.exe'
$desktopShortcut = Join-Path ([Environment]::GetFolderPath('DesktopDirectory')) 'Slimdeo.lnk'
if ((Test-Path -LiteralPath $installedLauncher) -or (Test-Path -LiteralPath $desktopShortcut)) {
    throw 'The test desktop already contains a Slimdeo launcher or shortcut.'
}
$session = (Get-Process -Id $PID).SessionId
$launchTime = [DateTime]::Now
$log = $null
$started = $null
$cancelled = $false
try {
    if ($Language -eq 'auto') {
        $log = [IO.Path]::GetTempFileName()
        $launch.ArgumentList = @('/L*V', ('"{0}"' -f $log))
    }
    $started = Start-Process @launch
    $welcome = Wait-For { Get-SetupWindow } 'the Slimdeo installer window'
    $observedLanguage = if ($welcome.Current.Name -eq $translations.fr.SlimdeoTitle) { 'fr' } else { 'en' }
    $labels = $translations[$observedLanguage]
    $text = [Windows.Automation.ControlType]::Text
    $button = [Windows.Automation.ControlType]::Button
    $cancel = Wait-For { Get-WizardControl $welcome $labels.SlimdeoCancel $button } 'the Cancel button'
    if (-not (Get-WizardControl $welcome $labels.SlimdeoWelcome $text) -or
            -not (Get-WizardControl $welcome $labels.SlimdeoWelcomeDescription $text) -or
            -not (Get-WizardControl $welcome $labels.SlimdeoInstall $button)) {
        throw "The Slimdeo welcome controls do not match the $observedLanguage window title."
    }
    if ($Screenshot) { Save-VerifiedScreenshot $welcome $Screenshot }

    Invoke-WizardButton $cancel
    $cancelled = $true
    $closed = Wait-For {
        if ($started.HasExited) { return $true }
        $stopped = Get-SetupWindow
        if ($stopped -and (Get-WizardControl $stopped $labels.SlimdeoStopped $text)) {
            $close = Get-WizardControl $stopped $labels.SlimdeoClose $button
            if ($close) { Invoke-WizardButton $close }
        }
        return $started.HasExited
    } 'the cancelled installer to close'
    if (-not $closed -or @(Get-RegisteredSlimdeo).Count -ne 0 -or
            (Test-Path -LiteralPath $installedLauncher) -or (Test-Path -LiteralPath $desktopShortcut) -or
            $started.ExitCode -notin @(0, 1602)) {
        throw "The interactive Cancel action did not leave Slimdeo uninstalled (code $($started.ExitCode))."
    }
    if ($hash -ne (Get-FileHash -LiteralPath $package.FullName -Algorithm SHA256).Hash) {
        throw 'The installer changed during qualification.'
    }
    if ($log -and -not (Select-String -Quiet -LiteralPath $log -Pattern "SLIMDEO_WIZARD_LANGUAGE.*\b$observedLanguage\b")) {
        throw 'Windows Installer did not record the language observed in the Slimdeo wizard.'
    }
    if ($observedLanguage -ne $requiredLanguage) {
        throw "The Slimdeo wizard displayed '$observedLanguage' instead of '$requiredLanguage' and was cancelled."
    }
    Write-Output "Verified the $observedLanguage welcome dialog ($Language selection) and cancellation of $($package.Name), SHA-256 $hash."
} finally {
    if ($started -and -not $started.HasExited) {
        $window = Get-SetupWindow
        if ($window) {
            try {
                $close = $window.GetCurrentPattern([Windows.Automation.WindowPattern]::Pattern)
                $close.Close()
            } catch [System.Windows.Automation.ElementNotAvailableException] { }
        } elseif (-not $cancelled) {
            $null = $started.CloseMainWindow()
        }
    }
    if ($started) { $started.Dispose() }
    if ($log) { Remove-Item -LiteralPath $log }
}
