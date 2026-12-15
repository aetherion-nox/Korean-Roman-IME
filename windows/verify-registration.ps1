param(
    [Parameter(Mandatory=$true)][string]$Installer,
    [string]$PreviousInstaller,
    [string]$KeyTest32,
    [string]$KeyTest
)
$ErrorActionPreference = 'Stop'
function Install-Silently($Path) {
    $proc = Start-Process -FilePath (Resolve-Path $Path).Path -ArgumentList '/S' -PassThru
    if (-not $proc.WaitForExit(90000)) {
        $proc.Kill()
        throw 'Installer timed out'
    }
    if ($proc.ExitCode -ne 0) { throw "Installer returned $($proc.ExitCode)" }
}
$lock = $null
$previousDll = $null
$clsid = 'Registry::HKEY_LOCAL_MACHINE\SOFTWARE\Classes\CLSID\{CFFD653C-7DE8-4267-8863-B62A4F96C783}\InprocServer32'
$oldClsid = $clsid
$clsid32 = 'Registry::HKEY_LOCAL_MACHINE\SOFTWARE\Classes\WOW6432Node\CLSID\{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}\InprocServer32'
$clsid = $clsid.Replace("CFFD653C-7DE8-4267-8863-B62A4F96C783", "F0303CA7-DA96-4EB2-AAE9-9AAD5B668009")
$tip = 'Registry::HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\CTF\TIP\{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}'
$location = 'HKLM:\Software\KoreanRomanIME'
$install = $null
try {
    if ($PreviousInstaller) {
        Install-Silently $PreviousInstaller
        $install = (Get-ItemProperty $location).InstallDir
        $previousClass = if (Test-Path $oldClsid) { $oldClsid } else { $clsid }
        $previousDll = (Get-Item $previousClass).GetValue('')
        # Hold the old DLL open without write/delete sharing throughout the upgrade.
        $lock = [IO.File]::Open($previousDll, 'Open', 'Read', 'Read')
        Write-Host "Locked previous DLL: $previousDll"
    }
    Install-Silently $Installer
    $app = Get-ItemProperty $location
    if ($install -and $install -ne $app.InstallDir) { throw 'Upgrade changed the installation directory' }
    if ($lock -and $app.PreviousTipStillPresent -ne 1) { throw 'Upgrade missed locked previous DLL' }
    $install = $app.InstallDir
    $payload = $app.PayloadDir
    $dll = "$payload\KoreanRomanTIP.dll"
    if ((Get-Item $clsid).GetValue('') -ne $dll -or $dll -eq $previousDll) { throw 'Unexpected COM server path' }
    Write-Host "Registered new DLL: $dll"
    if ($PreviousInstaller -and (Test-Path $oldClsid)) { throw 'Old COM class is still registered' }
    if ($KeyTest) {
        & (Resolve-Path $KeyTest).Path $dll
        if ($LASTEXITCODE -ne 0) { throw 'Native key callback test failed' }
    }
    $dll32 = "$payload\x86\KoreanRomanTIP.dll"
    if ((Get-Item $clsid32).GetValue('') -ne $dll32) { throw 'Unexpected 32-bit COM server path' }
    if ($KeyTest32) {
        & (Resolve-Path $KeyTest32).Path $dll32
        if ($LASTEXITCODE -ne 0) { throw '32-bit native key callback test failed' }
    }
    if (-not (Test-Path $tip)) { throw 'TSF registration missing' }
    if (-not (Test-Path "$payload\assets\dictionary-release.version")) { throw 'Dictionary manifest missing' }
    $shortcut = Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Korean Roman IME Settings.lnk'
    if (-not (Test-Path $shortcut)) { throw 'Start menu shortcut missing' }
    $settings = Start-Process -FilePath "$payload\KoreanRomanSettings.exe" -ArgumentList '--check' -PassThru
    if (-not $settings.WaitForExit(35000)) {
        $settings.Kill()
        throw 'Timed out while opening the settings window'
    }
    if ($settings.ExitCode -ne 0) {
        $log = Join-Path $env:LOCALAPPDATA 'KoreanRomanIME\engine.log'
        if (Test-Path $log) { Get-Content $log }
        throw "Settings launcher returned $($settings.ExitCode)"
    }
} finally {
    if ($lock) { $lock.Dispose() }
    if ($install -and (Test-Path "$install\Uninstall.exe")) {
        $removed = Start-Process -FilePath "$install\Uninstall.exe" -ArgumentList '/S' -PassThru -Wait
        if ($removed.ExitCode -ne 0) { throw "Uninstaller returned $($removed.ExitCode)" }
    }
}
if ((Test-Path $clsid) -or (Test-Path $clsid32) -or (Test-Path $tip)) { throw 'TSF registration survived uninstall' }
