[CmdletBinding()]
param(
    [string]$Device
)

$scriptPath = Join-Path $PSScriptRoot 'build-apk.ps1'
if (-not [string]::IsNullOrWhiteSpace($Device)) {
    & $scriptPath -Quick -Install -Launch -Device $Device
} else {
    & $scriptPath -Quick -Install -Launch
}
