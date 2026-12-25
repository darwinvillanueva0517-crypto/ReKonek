[CmdletBinding()]
param(
    [switch]$Install,
    [switch]$Launch,
    [switch]$Quick,
    [string]$Device
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$toolingRoot = Join-Path $projectRoot '.tooling'
$taskTemp = Join-Path $toolingRoot 'tmp'
$jdkRoot = Join-Path $toolingRoot 'jdk\jdk-17.0.21+9'
$sdkRoot = Join-Path $toolingRoot 'android-sdk'
$gradleHome = Join-Path $toolingRoot 'gradle-home'
$outputDir = Join-Path $projectRoot 'dist'
$adbPath = Join-Path $sdkRoot 'platform-tools\adb.exe'

if (-not (Test-Path -LiteralPath (Join-Path $jdkRoot 'bin\java.exe'))) {
    throw 'Portable JDK not found under .tooling. See README.md.'
}

New-Item -ItemType Directory -Force -Path $taskTemp, $gradleHome, $outputDir | Out-Null

$env:JAVA_HOME = $jdkRoot
$env:ANDROID_SDK_ROOT = $sdkRoot
$env:GRADLE_USER_HOME = $gradleHome
$env:TEMP = $taskTemp
$env:TMP = $taskTemp
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$taskTemp"

$gradlew = Join-Path $projectRoot 'gradlew.bat'

if ($Quick) {
    Write-Host "Mabilisang pag-build (assembleDebug lang)..." -ForegroundColor Cyan
    & $gradlew --no-daemon assembleDebug
} else {
    Write-Host "Buong build kasama ang tests at lint..." -ForegroundColor Cyan
    & $gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug
}

if ($LASTEXITCODE -ne 0) {
    throw "Nabigo ang Gradle build na may exit code $LASTEXITCODE"
}

$builtApk = Join-Path $projectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$deliverable = Join-Path $outputDir 'ReKonek-0.1.0-preview.apk'
Copy-Item -LiteralPath $builtApk -Destination $deliverable -Force
Write-Host "Handa na ang APK: $deliverable" -ForegroundColor Green

if ($Install -or $Launch) {
    if (-not (Test-Path -LiteralPath $adbPath)) {
        throw "Hindi makita ang adb.exe sa $adbPath"
    }

    $adbArgs = [System.Collections.Generic.List[string]]::new()
    if (-not [string]::IsNullOrWhiteSpace($Device)) {
        $adbArgs.Add('-s')
        $adbArgs.Add($Device)
    }

    $rawDevices = & $adbPath @adbArgs devices
    $deviceLines = ($rawDevices | Select-Object -Skip 1) | Where-Object { $_ -match '\S+' }
    $onlineDevices = $deviceLines | Where-Object { $_ -match '\s+device$' }

    if (-not $onlineDevices) {
        Write-Warning "Walang nakitang authorized Android device via ADB."
        Write-Host "Pakitiyak ang mga sumusunod sa iyong telepono:" -ForegroundColor Yellow
        Write-Host "  1. Nakasaksak ang phone via USB (o naka-connect sa Wireless ADB)." -ForegroundColor Yellow
        Write-Host "  2. Naka-ON ang Developer Options -> USB Debugging." -ForegroundColor Yellow
        Write-Host "  3. Na-tap ang 'Always allow / Allow' sa USB debugging prompt sa screen ng phone." -ForegroundColor Yellow
        Write-Host "`nADB output:`n$($rawDevices -join "`n")"
        return
    }

    Write-Host "`nNag-i-install ng update sa phone (hindi mawawala ang settings at data)..." -ForegroundColor Cyan
    $installArgs = [System.Collections.Generic.List[string]]::new()
    if (-not [string]::IsNullOrWhiteSpace($Device)) {
        $installArgs.Add('-s')
        $installArgs.Add($Device)
    }
    $installArgs.Add('install')
    $installArgs.Add('-r')
    $installArgs.Add('-d')
    $installArgs.Add($deliverable)

    & $adbPath @installArgs
    if ($LASTEXITCODE -ne 0) {
        Write-Error "Nabigong ma-install ang APK gamit ang ADB."
        return
    }
    Write-Host "Matagumpay na na-update ang ReKonek sa phone!" -ForegroundColor Green

    # Awtomatikong i-re-enable ang accessibility service pagkatapos ng update
    $serviceComponent = "com.rekonek.app/com.rekonek.app.service.ReKonekAccessibilityService"
    $baseTarget = if (-not [string]::IsNullOrWhiteSpace($Device)) { @('-s', $Device) } else { @() }
    $currentServices = (& $adbPath @baseTarget shell settings get secure enabled_accessibility_services)
    if ($currentServices -notmatch "com.rekonek.app") {
        $newServices = if ([string]::IsNullOrWhiteSpace($currentServices) -or $currentServices -eq 'null') { $serviceComponent } else { "$($currentServices):$($serviceComponent)" }
        & $adbPath @baseTarget shell settings put secure enabled_accessibility_services "$newServices" | Out-Null
        & $adbPath @baseTarget shell settings put secure accessibility_enabled 1 | Out-Null
    }

    if ($Launch) {
        Write-Host "Binubuksan ang ReKonek sa screen ng phone..." -ForegroundColor Cyan
        $launchArgs = [System.Collections.Generic.List[string]]::new()
        if (-not [string]::IsNullOrWhiteSpace($Device)) {
            $launchArgs.Add('-s')
            $launchArgs.Add($Device)
        }
        $launchArgs.Add('shell')
        $launchArgs.Add('am')
        $launchArgs.Add('start')
        $launchArgs.Add('-n')
        $launchArgs.Add('com.rekonek.app/.MainActivity')
        $launchArgs.Add('-a')
        $launchArgs.Add('android.intent.action.MAIN')
        $launchArgs.Add('-c')
        $launchArgs.Add('android.intent.category.LAUNCHER')

        & $adbPath @launchArgs | Out-Null
    }
}
