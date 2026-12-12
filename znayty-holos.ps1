param([string]$Lang, [string]$Base)
# Finds nika-<Lang>.onnx (with nika-<Lang>.onnx.json next to it) on this computer and prints its full path.
# First the usual places, then all the disks. The folder that was found is kept in holosy-path.txt for the next time.
$ErrorActionPreference = 'SilentlyContinue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$name = 'nika-' + $Lang + '.onnx'
$memo = Join-Path $Base 'holosy-path.txt'

function Test-Voice([string]$file) {
    return (Test-Path -LiteralPath $file) -and (Test-Path -LiteralPath ($file + '.json'))
}

function Find-In([string]$root, [int]$depth) {
    $found = @()
    $stack = New-Object System.Collections.Stack
    $stack.Push(@($root, 0))
    $skip = @('windows', 'program files', 'program files (x86)', 'programdata', '$recycle.bin', 'system volume information', 'appdata', 'node_modules', '.git', '.gradle', 'winsxs')
    while ($stack.Count -gt 0) {
        $item = $stack.Pop()
        $dir = $item[0]
        $level = $item[1]
        try {
            foreach ($f in [IO.Directory]::EnumerateFiles($dir, $name)) {
                if (Test-Voice $f) { $found += (Get-Item -LiteralPath $f) }
            }
        } catch { }
        if ($depth -ge 0 -and $level -ge $depth) { continue }
        try {
            foreach ($d in [IO.Directory]::EnumerateDirectories($dir)) {
                $leaf = [IO.Path]::GetFileName($d).ToLowerInvariant()
                if ($skip -contains $leaf) { continue }
                try {
                    $attr = [IO.File]::GetAttributes($d)
                    if (($attr -band [IO.FileAttributes]::ReparsePoint) -ne 0) { continue }
                } catch { continue }
                $stack.Push(@($d, ($level + 1)))
            }
        } catch { }
    }
    return $found
}

function Pick($list) {
    $list = @($list | Where-Object { $_ })
    if ($list.Count -eq 0) { return $null }
    return ($list | Sort-Object LastWriteTime -Descending | Select-Object -First 1).FullName
}

# 1. The folder that was found last time.
if (Test-Path -LiteralPath $memo) {
    foreach ($line in [IO.File]::ReadAllLines($memo)) {
        $p = $line.Trim()
        if ($p -eq '') { continue }
        $hit = Pick (Find-In $p 2)
        if ($hit) { Write-Output $hit; exit 0 }
    }
}

# 2. The usual places (also the Desktop and the Documents of OneDrive).
$u = $env:USERPROFILE
$places = @(
    (Join-Path $Base 'golosy'), (Join-Path $Base '..'),
    (Join-Path $u 'Downloads'), (Join-Path $u 'Desktop'), (Join-Path $u 'Documents'),
    (Join-Path $u 'OneDrive'), [Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('MyDocuments'),
    $u)
$all = @()
foreach ($pl in $places) {
    if ($pl -and (Test-Path -LiteralPath $pl)) { $all += (Find-In ([IO.Path]::GetFullPath($pl)) 6) }
}
$hit = Pick $all
if (-not $hit) {
    # 3. All the disks of the computer.
    [Console]::Error.WriteLine('searching all disks')
    foreach ($drv in [IO.DriveInfo]::GetDrives()) {
        if (-not $drv.IsReady) { continue }
        if ($drv.DriveType -ne 'Fixed' -and $drv.DriveType -ne 'Removable') { continue }
        $all += (Find-In $drv.RootDirectory.FullName -1)
    }
    $hit = Pick $all
}
if ($hit) {
    $folder = Split-Path -Parent (Split-Path -Parent $hit)
    try {
        $old = @()
        if (Test-Path -LiteralPath $memo) { $old = [IO.File]::ReadAllLines($memo) }
        if ($old -notcontains $folder) { [IO.File]::WriteAllLines($memo, @($folder) + $old) }
    } catch { }
    Write-Output $hit
}
exit 0
