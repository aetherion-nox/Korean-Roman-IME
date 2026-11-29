param([Parameter(Mandatory=$true)][string]$Installer)
$ErrorActionPreference = 'Stop'
$exe = (Resolve-Path $Installer).Path
$installed = Start-Process -FilePath $exe -ArgumentList '/S' -PassThru -Wait
if ($installed.ExitCode -ne 0) { throw "Installer returned $($installed.ExitCode)" }
$clsid = 'Registry::HKEY_LOCAL_MACHINE\SOFTWARE\Classes\CLSID\{CFFD653C-7DE8-4267-8863-B62A4F96C783}\InprocServer32'
$tip = 'Registry::HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\CTF\TIP\{CFFD653C-7DE8-4267-8863-B62A4F96C783}'
$install = (Get-ItemProperty 'HKLM:\Software\KoreanRomanIME').InstallDir
try {
    if ((Get-Item $clsid).GetValue('') -ne "$install\KoreanRomanTIP.dll") { throw 'Unexpected COM server path' }
    if (-not (Test-Path $tip)) { throw 'TSF registration missing' }
    if (-not (Test-Path "$install\assets\dictionary-release.version")) { throw 'Dictionary manifest missing' }
    $shortcut = Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Korean Roman IME Settings.lnk'
    if (-not (Test-Path $shortcut)) { throw 'Start menu shortcut missing' }
    $settings = Start-Process -FilePath "$install\KoreanRomanSettings.exe" -ArgumentList '--check' -PassThru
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
    $removed = Start-Process -FilePath "$install\Uninstall.exe" -ArgumentList '/S' -PassThru -Wait
    if ($removed.ExitCode -ne 0) { throw "Uninstaller returned $($removed.ExitCode)" }
}
if ((Test-Path $clsid) -or (Test-Path $tip)) { throw 'TSF registration survived uninstall' }
