# SPDX-License-Identifier: AGPL-3.0-only
# A separate bounded receipt until Python owns its campaign directory.
function Write-LauncherCheckpoint {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][ValidateSet('VALIDATING','DOWNLOADING','VERIFYING_DOWNLOAD','EXTRACTING','COMPILING','PYTHON')][string]$Phase,
        [Parameter(Mandatory = $true)][ValidateSet('RUNNING','COMPLETE','FAILED')][string]$Status,
        [Parameter(Mandatory = $true)][long]$ElapsedMilliseconds
    )
    $record = [ordered]@{
        schema = 1; format = 'slimdeo-launcher-checkpoint'; phase = $Phase
        state = $Status; elapsed_ms = $ElapsedMilliseconds
    }
    $bytes = [Text.Encoding]::UTF8.GetBytes(($record | ConvertTo-Json -Compress))
    $temporary = $Path + '.' + [Guid]::NewGuid().ToString('N') + '.tmp'
    try {
        $stream = [IO.File]::Open($temporary, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
        try {
            $stream.Write($bytes, 0, $bytes.Length)
            $stream.Flush($true)
        } finally { $stream.Dispose() }
        if ([IO.File]::Exists($Path)) {
            [IO.File]::Replace($temporary, $Path, [NullString]::Value)
        } else {
            [IO.File]::Move($temporary, $Path)
        }
    } finally {
        if ([IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
    }
}
