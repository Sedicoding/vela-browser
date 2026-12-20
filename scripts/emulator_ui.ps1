param(
    [Parameter(Mandatory = $true)][ValidateSet('nodes', 'tap', 'tapDesc', 'wait', 'text', 'key', 'dump')][string]$Action,
    [string]$Match = '',
    [int]$Index = 0,
    [switch]$Exact,
    [string]$Text = '',
    [string]$Key = '',
    [int]$TimeoutSec = 20,
    [switch]$Desc
)

$ErrorActionPreference = 'Continue'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
if (-not (Test-Path -LiteralPath $adb)) {
    $adb = 'C:\Users\SEDIORE\.vela-toolchain\android-sdk\platform-tools\adb.exe'
}
$uiPath = Join-Path $env:TEMP 'vela_ui_dump.xml'

function Get-UiNodes {
    & $adb shell uiautomator dump /sdcard/vela_ui.xml 2>&1 | Out-Null
    & $adb pull /sdcard/vela_ui.xml $uiPath 2>&1 | Out-Null
    if (-not (Test-Path -LiteralPath $uiPath)) { return @() }
    [xml]$xml = Get-Content -LiteralPath $uiPath -Raw -Encoding UTF8
    $nodes = @()
    foreach ($n in $xml.SelectNodes('//node')) {
        $t = [string]$n.text
        $d = [string]$n.'content-desc'
        if ([string]::IsNullOrWhiteSpace($t) -and [string]::IsNullOrWhiteSpace($d)) { continue }
        $rect = [string]$n.bounds
        $cx = 0; $cy = 0
        if ($rect -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
            $cx = [int]([int]$Matches[1] + ([int]$Matches[3] - [int]$Matches[1]) / 2)
            $cy = [int]([int]$Matches[2] + ([int]$Matches[4] - [int]$Matches[2]) / 2)
        }
        $nodes += [pscustomobject]@{ Text = $t; Desc = $d; CenterX = $cx; CenterY = $cy; Bounds = $rect; Class = [string]$n.class }
    }
    return $nodes
}

function Find-Node([object[]]$nodes, [string]$pattern, [switch]$byDesc, [switch]$exact, [int]$idx) {
    $hits = @()
    foreach ($n in $nodes) {
        $value = if ($byDesc) { $n.Desc } else { $n.Text }
        if ($byDesc -and [string]::IsNullOrWhiteSpace($value) -and -not [string]::IsNullOrWhiteSpace($n.Text)) {
            # Icons usually expose content-desc; fall back to text too only when explicitly asked.
        }
        if ([string]::IsNullOrWhiteSpace($value)) { continue }
        $ok = if ($exact) { $value -eq $pattern } else { $value -match $pattern }
        if ($ok) { $hits += $n }
    }
    if ($hits.Count -le $idx) { return $null }
    return $hits[$idx]
}

switch ($Action) {
    'nodes' {
        $nodes = Get-UiNodes
        $filtered = if ($Match) { $nodes | Where-Object { $_.Text -match $Match -or $_.Desc -match $Match } } else { $nodes }
        $filtered | ForEach-Object {
            $label = if ($_.Desc) { "[desc] $($_.Desc)" } else { $_.Text }
            "{0} @ ({1},{2}) {3}" -f $label, $_.CenterX, $_.CenterY, $_.Bounds
        }
    }
    'dump' {
        Get-UiNodes | ConvertTo-Json -Depth 3
    }
    'tap' {
        $nodes = Get-UiNodes
        $node = Find-Node $nodes $Match -exact:$Exact -idx $Index
        if (-not $node) { Write-Error "No node matching '$Match' (index $Index)"; exit 2 }
        & $adb shell input tap $node.CenterX $node.CenterY | Out-Null
        "tapped '$($node.Text)' at $($node.CenterX),$($node.CenterY)"
    }
    'tapDesc' {
        $nodes = Get-UiNodes
        $node = Find-Node $nodes $Match -byDesc -exact:$Exact -idx $Index
        if (-not $node) { Write-Error "No content-desc matching '$Match' (index $Index)"; exit 2 }
        & $adb shell input tap $node.CenterX $node.CenterY | Out-Null
        "tapped desc '$($node.Desc)' at $($node.CenterX),$($node.CenterY)"
    }
    'wait' {
        $deadline = (Get-Date).AddSeconds($TimeoutSec)
        $found = $null
        do {
            $nodes = Get-UiNodes
            $found = Find-Node $nodes $Match -byDesc:$Desc -exact:$Exact -idx $Index
            if ($found) { break }
            Start-Sleep -Milliseconds 700
        } while ((Get-Date) -lt $deadline)
        if (-not $found) { Write-Error "Timed out waiting for '$Match'"; exit 3 }
        $label = if ($found.Desc) { $found.Desc } else { $found.Text }
        "found '$label' at $($found.CenterX),$($found.CenterY)"
    }
    'text' {
        $escaped = $Text -replace ' ', '%s'
        & $adb shell input text $escaped | Out-Null
        "typed '$Text'"
    }
    'key' {
        & $adb shell input keyevent $Key | Out-Null
        "sent key $Key"
    }
}
