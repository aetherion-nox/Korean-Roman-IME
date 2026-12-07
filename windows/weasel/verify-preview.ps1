# Use only in a fresh disposable CI desktop, with a synthetic dictionary input.
$ErrorActionPreference = 'Stop'
$tip = '{31C1E6F7-406A-4F5D-8791-4EBCF914E218}'
$profile = '{CCCA4756-C519-4A68-B4A3-CF8FE6D48E95}'
$key = 'HKLM:\Software\KoreanRomanIMEWeasel'
$setup = (Resolve-Path 'out/Korean-Roman-IME-Windows-v2.0.0-beta.1-x64-Setup.exe').Path
New-Item -ItemType Directory -Force out/screens | Out-Null
function Run-Installer($exe, $installerArgs) {
    $p = Start-Process $exe -ArgumentList $installerArgs -PassThru
    if (!$p.WaitForExit(180000) -or $p.ExitCode -ne 0) { throw "Setup did not succeed for $exe" }
}
function Assert-Registry($payload) {
    $classes = "HKLM\Software\Classes\CLSID\$tip\InprocServer32"
    foreach ($test in @(@{Arch='64'; Exe="$payload\KoreanRomanWeaselTIP.dll"},@{Arch='32'; Exe="$payload\x86\KoreanRomanWeaselTIP.dll"})) {
        $actual = reg.exe query $classes /ve "/reg:$($test.Arch)"
        if ($LASTEXITCODE -ne 0 -or -not (($actual | Out-String).Contains($test.Exe))) {
            throw "Incorrect x$($test.Arch) preview registration: $actual"
        }
    }
    if (!(Test-Path "HKLM:\Software\Microsoft\CTF\TIP\$tip\LanguageProfile\0x00000412\$profile")) {
        throw 'No Korean preview profile registered'
    }
}
function Wait-PreviewServer($payload) {
    for ($i = 0; $i -lt 30; $i++) {
        $server = Get-Process KoreanRomanWeaselServer -ErrorAction SilentlyContinue |
          Where-Object { $_.Path -eq "$payload\KoreanRomanWeaselServer.exe" } | Select-Object -First 1
        if ($server) { return $server }
        Start-Sleep -Seconds 1
    }
    throw "The preview server did not start from $payload"
}
function Check-CurrentPreview($payload, $label) {
    Assert-Registry $payload
    $server = Wait-PreviewServer $payload
    Write-Host "Preview $label registration and server verified, PID $($server.Id)"
    $previous = @('0804','A3F4CDED-B1E9-41EE-9CA6-7B4D0DE6CB0A','3D02CAB6-2B8E-4781-BA20-1C9267529467',
      "Get-Process -Name WeaselServer")
    $next = @('0412',$tip.Trim('{}'),$profile.Trim('{}'),"Get-Process -Name KoreanRomanWeaselServer")
    $harness = (Get-Content qa/weasel/chrome.ps1 -Raw)
    for ($i=0; $i -lt $previous.Count; $i++) {
        if (!$harness.Contains($previous[$i])) { throw 'Unexpected stock probe fixture' }
        $harness = $harness.Replace($previous[$i],$next[$i])
    }
    $script = Join-Path $PWD 'qa/weasel/preview-chrome.generated.ps1'
    Set-Content $script $harness -Encoding UTF8
    try {
        powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File $script -UseKoreanEngine
        if ($LASTEXITCODE -ne 0) { throw 'Installed package Chrome smoke test failed' }
        Get-ChildItem out/screens -Filter 'Weasel-Chrome*.png' | Rename-Item -NewName { "$label-" + $_.Name }
    } finally { Remove-Item $script -ErrorAction SilentlyContinue }
}
# The profile folder and user dictionary belong to the engine, not either installer.
$userRoot = Join-Path $env:LOCALAPPDATA 'KoreanRomanIME'
New-Item -ItemType Directory -Force $userRoot | Out-Null
$sentinel = Join-Path $userRoot ('qa-preserve-' + [Guid]::NewGuid() + '.txt')
[IO.File]::WriteAllText($sentinel, 'synthetic existing user data')
$canary = (Get-FileHash $sentinel).Hash
$stable = Join-Path $PWD 'out/qa-stable-korean-ime.exe'
$stock = Join-Path $PWD 'out/qa-stock-weasel.exe'
$stockClass = 'HKLM\Software\Classes\CLSID\{A3F4CDED-B1E9-41EE-9CA6-7B4D0DE6CB0A}\InprocServer32'
$stableKey = 'HKLM:\Software\KoreanRomanIME'
function Download-Verified($uri, $file, $expected) {
    curl.exe --fail --silent --show-error --location --retry 2 -o $file $uri
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash $file).Hash -ne $expected) {
        throw "QA baseline installer did not match its pinned checksum: $file"
    }
}
function Read-StockClass {
    $result = reg.exe query $stockClass /ve /reg:64
    if ($LASTEXITCODE -ne 0) { throw 'Stock Weasel registration missing' }
    return ($result | Out-String)
}
function Check-Preserved($stockBefore, $stableBefore) {
    if ((Read-StockClass) -ne $stockBefore) { throw 'Preview touched the stock Weasel registration' }
    if ((Get-ItemProperty $stableKey).PayloadDir -ne $stableBefore) { throw 'Preview touched the stable Korean IME registration' }
    if ((Get-FileHash $sentinel).Hash -ne $canary) { throw 'Preview touched synthetic existing user data' }
}
Run-Installer $setup '/S'
$first = (Get-ItemProperty $key).PayloadDir
Check-CurrentPreview $first 'clean'
Download-Verified 'https://github.com/rime/weasel/releases/download/0.17.4/weasel-0.17.4.0-installer.exe' $stock 'cf509534a8f5f8af9c98ed7cbb8f135439f145a8cbe7e50ede42bb5b5ab45c29'
Download-Verified 'https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/windows-v1.2.0/Korean-Roman-IME-Windows-v1.2.0-x64-Setup.exe' $stable 'f1fa3c8b4767832c07803db4169100e0f092dab6a603ac79e4f79769c3526f91'
Run-Installer $stock '/S'
Run-Installer $stable '/S'
$stockBefore = Read-StockClass
$stableBefore = (Get-ItemProperty $stableKey).PayloadDir
Run-Installer $setup '/S'
$second = (Get-ItemProperty $key).PayloadDir
if ($first -eq $second) { throw 'The reinstall overwrote the previously registered DLL path' }
Check-CurrentPreview $second 'upgrade'
Check-Preserved $stockBefore $stableBefore
$uninstaller = Join-Path (Split-Path (Split-Path $second)) 'Uninstall.exe'
Run-Installer $uninstaller '/S'
if (Test-Path $key) { throw 'Preview registration remains after uninstall' }
Check-Preserved $stockBefore $stableBefore
Write-Host 'Original Weasel, stable Korean IME and existing user-data sentinel survived preview setup and removal.'
