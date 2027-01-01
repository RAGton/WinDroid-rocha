#Requires -Version 5.1
<#
.SYNOPSIS
    Safe APK installer for Motorola Razr 70 (Android 16) with signature-mismatch protection.

.DESCRIPTION
    1. Verifies `adb devices -l` and checks that the connected target matches `motorola_razr_70`.
    2. Optionally runs `app\gradlew.bat assembleRelease` when `-Build` is passed.
    3. Attempts an in-place upgrade (`adb install -r`) so unpacked Windows (~3 GB) and user files stay intact.
    4. If the APK signature differs (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), STOPS and warns without uninstalling.
       Clean uninstall + reinstall is only allowed when `-Force` is passed AND confirmed interactively.
    5. On any failure, dumps `adb logcat -d` into `work/logs/` (git-ignored).
#>
[CmdletBinding()]
param(
    [string]$ApkPath = "",
    [string]$Serial = "",
    [string]$ExpectedModel = "motorola_razr_70",
    [string]$PackageName = "run.w10m.app",
    [switch]$Build,
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$AppDir = Join-Path $RepoRoot "app"
$LogDir = Join-Path $RepoRoot "work\logs"

function Find-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $localAppData = [Environment]::GetFolderPath("LocalApplicationData")
    $sdkRoots = @(
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk" }),
        $(if ($localAppData) { Join-Path $localAppData "Android\Sdk" })
    )
    foreach ($root in $sdkRoots) {
        if (-not [string]::IsNullOrWhiteSpace($root)) {
            $candidate = Join-Path $root "platform-tools\adb.exe"
            if (Test-Path -LiteralPath $candidate) {
                return $candidate
            }
        }
    }
    throw "adb.exe not found on PATH or standard Android SDK locations. Install platform-tools first."
}

function Save-FailureLogcat {
    param(
        [string]$AdbExe,
        [string]$DeviceSerial,
        [string]$Reason,
        [string]$CommandOutput
    )
    New-Item -ItemType Directory -Force -Path $LogDir | Out-Null
    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $outFile = Join-Path $LogDir "razr-install-$stamp.log"
    $header = @(
        "=== WinDroid Razr 70 Install Failure ===",
        "Timestamp : $(Get-Date -Format o)",
        "Device    : $DeviceSerial",
        "Reason    : $Reason",
        "--- adb install output ---",
        $CommandOutput,
        "--- adb logcat -d ---"
    ) -join [Environment]::NewLine
    Set-Content -Path $outFile -Value $header -Encoding UTF8
    try {
        $logcat = & $AdbExe -s $DeviceSerial logcat -d 2>&1
        Add-Content -Path $outFile -Value ($logcat -join [Environment]::NewLine) -Encoding UTF8
    } catch {
        Add-Content -Path $outFile -Value "Failed to capture logcat: $_" -Encoding UTF8
    }
    Write-Warning "Diagnostic log saved to: $outFile"
}

$adb = Find-Adb
Write-Host "[razr] Using adb: $adb"

# 1. Check connected devices and verify model
$rawDevices = & $adb devices -l 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "adb devices -l failed: $($rawDevices -join "`n")"
}

$authorized = @()
$unauthorized = @()
foreach ($line in $rawDevices) {
    $trimmed = "$line".Trim()
    if (-not $trimmed -or $trimmed -like "List of devices*" -or $trimmed -like "*daemon*") { continue }
    if ($trimmed -match '^(\S+)\s+(device|unauthorized|offline)\b(.*)$') {
        $entry = [PSCustomObject]@{
            Serial = $Matches[1]
            State  = $Matches[2]
            Meta   = $Matches[3].Trim()
            Model  = if ($Matches[3] -match '\bmodel:(\S+)') { $Matches[1] } else { "" }
        }
        if ($entry.State -eq "device") {
            $authorized += $entry
        } else {
            $unauthorized += $entry
        }
    }
}

if ($authorized.Count -eq 0) {
    if ($unauthorized.Count -gt 0) {
        $list = ($unauthorized | ForEach-Object { "$($_.Serial) ($($_.State))" }) -join ", "
        throw "Device(s) connected but not authorized/online: $list. Unlock the phone and accept USB debugging."
    }
    throw "No Android device connected over ADB. Connect the Motorola Razr 70 with USB debugging enabled."
}

$target = $null
if ($Serial) {
    $target = $authorized | Where-Object { $_.Serial -eq $Serial } | Select-Object -First 1
    if (-not $target) {
        throw "Device serial '$Serial' not found among authorized devices: $(($authorized.Serial) -join ', ')"
    }
} elseif ($authorized.Count -eq 1) {
    $target = $authorized[0]
} else {
    $matching = @($authorized | Where-Object { $_.Model -ieq $ExpectedModel })
    if ($matching.Count -eq 1) {
        $target = $matching[0]
    } else {
        throw "Multiple ADB devices connected ($(($authorized.Serial) -join ', ')). Pass -Serial <serial>."
    }
}

$detectedModel = $target.Model
$propModel = (& $adb -s $target.Serial shell getprop ro.product.model 2>$null | Out-String).Trim()
$normalizedPropModel = ($propModel -replace '\s+', '_').ToLowerInvariant()
if (($detectedModel -ine $ExpectedModel) -and ($normalizedPropModel -ine $ExpectedModel)) {
    throw "Connected device $($target.Serial) reports model '$detectedModel' / '$propModel', expected '$ExpectedModel'. Aborting."
}
Write-Host "[razr] Verified device: $($target.Serial) (model=$ExpectedModel)"

# 2. Optional Gradle build (gradlew.bat lives under app\, not repo root)
if ($Build) {
    $gradlew = Join-Path $AppDir "gradlew.bat"
    if (-not (Test-Path $gradlew)) {
        throw "Gradle wrapper not found at $gradlew"
    }
    Write-Host "[razr] Building release APK via app\gradlew.bat assembleRelease ..."
    Push-Location $AppDir
    try {
        & $gradlew assembleRelease
        if ($LASTEXITCODE -ne 0) {
            throw "gradlew.bat assembleRelease failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

# 3. Locate release APK
if (-not $ApkPath) {
    $defaultApk = Join-Path $AppDir "build\outputs\apk\release\WinDroid-release.apk"
    if (Test-Path $defaultApk) {
        $ApkPath = $defaultApk
    } else {
        $found = Get-ChildItem -Path (Join-Path $AppDir "build\outputs\apk\release") -Filter "*-release.apk" -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending |
            Select-Object -First 1
        if ($found) { $ApkPath = $found.FullName }
    }
}

if (-not $ApkPath -or -not (Test-Path $ApkPath)) {
    throw "Release APK not found. Build it first from '$AppDir' with:`n  Push-Location app; .\gradlew.bat assembleRelease; Pop-Location"
}

$resolvedApk = (Resolve-Path $ApkPath).Path
$hash = (Get-FileHash -Algorithm SHA256 -Path $resolvedApk).Hash.ToLowerInvariant()
$sizeMb = [Math]::Round((Get-Item $resolvedApk).Length / 1MB, 2)
Write-Host "[razr] APK: $resolvedApk ($sizeMb MB, sha256=$hash)"

# 4. Attempt safe in-place upgrade (adb install -r)
Write-Host "[razr] Running: adb -s $($target.Serial) install -r `"$resolvedApk`""
$installLines = & $adb -s $target.Serial install -r $resolvedApk 2>&1
$installCode = $LASTEXITCODE
$installText = ($installLines | Out-String).Trim()

if ($installCode -eq 0 -and $installText -match '\bSuccess\b') {
    Write-Host "[razr] Installed in-place successfully (Windows drive and user data preserved)." -ForegroundColor Green
    exit 0
}

$isSigMismatch = $installText -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES|signatures do not match'

if ($isSigMismatch) {
    Save-FailureLogcat -AdbExe $adb -DeviceSerial $target.Serial -Reason "Signature mismatch on adb install -r" -CommandOutput $installText
    Write-Host ""
    Write-Warning "SIGNATURE MISMATCH: The installed '$PackageName' on $($target.Serial) was signed with a different key."
    Write-Warning "Uninstalling '$PackageName' WILL DELETE the ~3 GB unpacked Windows system and all unexported files inside Windows."
    if (-not $Force) {
        Write-Host "Stopped safely without uninstalling. Back up your files via WinDroid File Transfer first." -ForegroundColor Yellow
        Write-Host "If you intentionally want a clean wipe and reinstall, re-run with: .\scripts\install_razr.ps1 -Force" -ForegroundColor Yellow
        exit 2
    }

    $confirm = Read-Host "DATA LOSS WARNING: Type APAGAR (in uppercase) to uninstall '$PackageName' and wipe Windows data, or anything else to cancel"
    if ($confirm -cne "APAGAR") {
        Write-Host "[razr] Clean uninstall cancelled; device left untouched." -ForegroundColor Yellow
        exit 3
    }

    Write-Host "[razr] Uninstalling '$PackageName' as confirmed..."
    $unLines = & $adb -s $target.Serial uninstall $PackageName 2>&1
    $unCode = $LASTEXITCODE
    $unText = ($unLines | Out-String).Trim()
    if ($unCode -ne 0 -or $unText -notmatch '\bSuccess\b') {
        Save-FailureLogcat -AdbExe $adb -DeviceSerial $target.Serial -Reason "adb uninstall failed" -CommandOutput $unText
        throw "adb uninstall $PackageName failed: $unText"
    }

    Write-Host "[razr] Installing fresh APK..."
    $freshLines = & $adb -s $target.Serial install $resolvedApk 2>&1
    $freshCode = $LASTEXITCODE
    $freshText = ($freshLines | Out-String).Trim()
    if ($freshCode -eq 0 -and $freshText -match '\bSuccess\b') {
        Write-Host "[razr] Fresh install completed with new signing key." -ForegroundColor Green
        exit 0
    }
    Save-FailureLogcat -AdbExe $adb -DeviceSerial $target.Serial -Reason "Fresh adb install failed after uninstall" -CommandOutput $freshText
    throw "Fresh adb install failed: $freshText"
}

# 5. Any other failure: capture logcat and fail safely
Save-FailureLogcat -AdbExe $adb -DeviceSerial $target.Serial -Reason "adb install -r failed (exit=$installCode)" -CommandOutput $installText
throw "adb install -r failed (exit=$installCode):`n$installText"
