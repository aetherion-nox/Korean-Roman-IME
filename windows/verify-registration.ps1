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
} finally {
    $removed = Start-Process -FilePath "$install\Uninstall.exe" -ArgumentList '/S' -PassThru -Wait
    if ($removed.ExitCode -ne 0) { throw "Uninstaller returned $($removed.ExitCode)" }
}
if ((Test-Path $clsid) -or (Test-Path $tip)) { throw 'TSF registration survived uninstall' }
