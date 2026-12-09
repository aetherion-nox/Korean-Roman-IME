# Use only in a fresh disposable CI desktop, with a synthetic dictionary input.
$ErrorActionPreference = 'Stop'
$tip = '{31C1E6F7-406A-4F5D-8791-4EBCF914E218}'
$profile = '{CCCA4756-C519-4A68-B4A3-CF8FE6D48E95}'
$key = 'HKLM:\Software\KoreanRomanIMEWeasel'
$failures = [Collections.Generic.List[string]]::new()
$setup = (Resolve-Path 'out/Korean-Roman-IME-Windows-v2.0.0-beta.2-x64-Setup.exe').Path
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
# Called only on this disposable runner. Print no endpoint secret.
function Trace-SettingsHandoff($phase) {
    $root = Join-Path $env:LOCALAPPDATA 'KoreanRomanIME'
    $endpoint = Join-Path $root 'engine.endpoint'
    Write-Host "Settings handoff: $phase"
    if (Test-Path -LiteralPath $endpoint) {
        $fields = (Get-Content -LiteralPath $endpoint -Encoding UTF8 -Raw).Trim() -split ' ', 5
        Write-Host "Endpoint fields=$($fields.Length); port=$($fields[0]); payload=$($fields[4])"
        $port = 0
        if ([int]::TryParse($fields[0], [ref]$port)) {
            Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
                ForEach-Object { Write-Host "Endpoint listener PID=$($_.OwningProcess)" }
        }
    } else { Write-Host 'Endpoint file is absent' }
    Get-Process -Name java,javaw,KoreanRomanSettings -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -like '*Korean Roman IME*' -or $_.Path -like '*KoreanRomanIME*' } |
        ForEach-Object { Write-Host "Process $($_.Name) PID=$($_.Id) path=$($_.Path)" }
    $engineLog = Join-Path $root 'engine.log'
    if (Test-Path -LiteralPath $engineLog) { Get-Content -LiteralPath $engineLog -Tail 16 }
}
function Check-SettingsEntry($payload, $label) {
    $shortcut = Join-Path ([Environment]::GetFolderPath('CommonPrograms')) 'Korean Roman IME 2.0 Preview Settings.lnk'
    $entry = (New-Object -ComObject WScript.Shell).CreateShortcut($shortcut)
    $expectedExe = "$payload\KoreanRomanSettings.exe"
    if ($entry.TargetPath -ne $expectedExe) { throw "Wrong settings shortcut target: $($entry.TargetPath)" }
    if (!$entry.IconLocation.StartsWith("$payload\ime.ico,", [StringComparison]::OrdinalIgnoreCase)) {
        throw "Wrong settings shortcut icon: $($entry.IconLocation)"
    }
    if ($label -eq 'upgrade') { Trace-SettingsHandoff 'before launch' }
    $setup = Start-Process $entry.TargetPath -ArgumentList '--check' -PassThru
    if (!$setup.WaitForExit(30000) -or $setup.ExitCode -ne 0) {
        Trace-SettingsHandoff "$label launcher failure"
        throw 'Installed Settings launcher did not open'
    }
    $endpoint = Join-Path $env:LOCALAPPDATA 'KoreanRomanIME\engine.endpoint'
    $details = (Get-Content -LiteralPath $endpoint -Encoding UTF8 -Raw).Trim()
    # Do not log the socket authentication token.
    $fields = $details -split ' ', 5
    if ($fields.Length -ne 5 -or $fields[4] -ne "$payload\assets") {
        throw 'Installed Settings launcher opened the wrong Java payload'
    }
    Write-Host "The installed $label shortcut opened its own Settings build."
}
function Check-CurrentPreview($payload, $label, [switch]$DesktopApps) {
    Assert-Registry $payload
    $server = Wait-PreviewServer $payload
    Write-Host "Preview $label registration and server verified, PID $($server.Id)"
    python qa/weasel/installed-branding.py "$payload"
    if ($LASTEXITCODE -ne 0) { throw 'Installed branding failed' }
    & qa/weasel/installed-native-menus.ps1 -Payload $payload
    Check-SettingsEntry $payload $label
    $previous = @('0804','A3F4CDED-B1E9-41EE-9CA6-7B4D0DE6CB0A','3D02CAB6-2B8E-4781-BA20-1C9267529467',
      "Get-Process -Name WeaselServer")
    $next = @('0412',$tip.Trim('{}'),$profile.Trim('{}'),"Get-Process -Name KoreanRomanWeaselServer")
    $probes = @(@{ Name = 'chrome'; Root = 'chrome'; Arguments = @('-UseKoreanEngine') })
    if ($DesktopApps) {
        $probes += @{ Name = 'notepad'; Root = 'desktop'; Arguments = @('Notepad','-UseKoreanEngine','-VerifyClassicContinuation') }
        $probes += @{ Name = 'search'; Root = 'desktop'; Arguments = @('Search','-UseKoreanEngine') }
    }
    foreach ($probe in $probes) {
        $harness = Get-Content "qa/weasel/$($probe.Root).ps1" -Raw
        for ($i=0; $i -lt $previous.Count; $i++) {
            if (!$harness.Contains($previous[$i])) { throw 'Unexpected stock probe fixture' }
            $harness = $harness.Replace($previous[$i],$next[$i])
        }
        $script = Join-Path $PWD "qa/weasel/preview-$($probe.Name).generated.ps1"
        $probeArgs = $probe.Arguments
        Set-Content $script $harness -Encoding UTF8
        try {
            powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File $script @probeArgs
            if ($LASTEXITCODE -ne 0) {
                $failures.Add("$label/$($probe.Name)")
                Write-Warning "Installed package $label/$($probe.Name) failed; continuing to independently verify other apps and uninstall."
            }
        } finally {
            Get-ChildItem out/screens -Filter "Weasel-$($probe.Name)*.png" |
              Rename-Item -NewName { "$label-" + $_.Name }
            Remove-Item $script -ErrorAction SilentlyContinue
        }
    }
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
Check-CurrentPreview $first 'clean' -DesktopApps
Download-Verified 'https://github.com/rime/weasel/releases/download/0.17.4/weasel-0.17.4.0-installer.exe' $stock 'cf509534a8f5f8af9c98ed7cbb8f135439f145a8cbe7e50ede42bb5b5ab45c29'
Download-Verified 'https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/windows-v1.2.0/Korean-Roman-IME-Windows-v1.2.0-x64-Setup.exe' $stable 'f1fa3c8b4767832c07803db4169100e0f092dab6a603ac79e4f79769c3526f91'
Run-Installer $stock '/S'
Run-Installer $stable '/S'
$stockBefore = Read-StockClass
$stableBefore = (Get-ItemProperty $stableKey).PayloadDir
# Reproduce the stale-UI report with the stable Java Settings already running.
$engineEndpoint = Join-Path $userRoot 'engine.endpoint'
# End the first phase on the disposable runner, by exact installed paths.
# Otherwise the still-active preview can bring its broker back before the
# previous stable Settings has been started. This is fixture cleanup only.
$firstExecutables = @("$first\KoreanRomanWeaselServer.exe", "$first\runtime\bin\javaw.exe", "$first\runtime\bin\java.exe")
Get-Process -Name KoreanRomanWeaselServer,javaw,java -ErrorAction SilentlyContinue |
    Where-Object { $_.Path -and $firstExecutables -contains $_.Path } |
    ForEach-Object {
        Stop-Process -Id $_.Id -Force
        if (!$_.WaitForExit(15000)) { throw 'First phase process did not exit' }
    }
if (Test-Path -LiteralPath $engineEndpoint) {
    $oldFields = (Get-Content -LiteralPath $engineEndpoint -Encoding UTF8 -Raw).Trim() -split ' ', 5
    if ($oldFields.Length -eq 5 -and $oldFields[4] -eq "$first\assets") {
        Remove-Item -LiteralPath $engineEndpoint
    }
}
$oldSettings = Start-Process "$stableBefore\KoreanRomanSettings.exe" -ArgumentList '--check' -PassThru
if (!$oldSettings.WaitForExit(30000) -or $oldSettings.ExitCode -ne 0) { throw 'Could not seed stable Settings' }
$oldEndpoint = (Get-Content -LiteralPath $engineEndpoint -Encoding UTF8 -Raw).Trim() -split ' ', 5
if ($oldEndpoint.Length -ne 4) { throw 'Expected an earlier Settings endpoint without payload identification' }
Run-Installer $setup '/S'
$second = (Get-ItemProperty $key).PayloadDir
if ($first -eq $second) { throw 'The reinstall overwrote the previously registered DLL path' }
Check-CurrentPreview $second 'upgrade' -DesktopApps
Check-Preserved $stockBefore $stableBefore
$installedRoot = Split-Path (Split-Path $second)
# The default NSIS uninstaller relaunches itself and the parent exits early.
# Run a temporary copy with the actual directory as the final, unquoted argument.
$uninstaller = Join-Path $env:RUNNER_TEMP 'qa-korean-preview-uninstall.exe'
Copy-Item (Join-Path $installedRoot 'Uninstall.exe') $uninstaller
try { Run-Installer $uninstaller "/S _?=$installedRoot" }
finally { Remove-Item $uninstaller -ErrorAction SilentlyContinue }
if (Test-Path $key) { throw 'Preview configuration remains after uninstall' }
if (Test-Path "HKLM:\Software\Microsoft\CTF\TIP\$tip\LanguageProfile\0x00000412\$profile") {
    throw 'Korean preview profile remains after uninstall'
}
foreach ($view in 'Registry64','Registry32') {
    $machine = [Microsoft.Win32.RegistryKey]::OpenBaseKey('LocalMachine', $view)
    try {
        $registered = $machine.OpenSubKey("Software\Classes\CLSID\$tip\InprocServer32")
        if ($registered) {
            $registered.Dispose()
            throw "Preview native class remains registered for $view"
        }
    } finally { $machine.Dispose() }
}
Check-Preserved $stockBefore $stableBefore
Write-Host 'Original Weasel, stable Korean IME and existing user-data sentinel survived preview setup and removal.'
if ($failures.Count) { throw ("Candidate acceptance failures: " + ($failures -join ', ')) }
# Keep the exact cleanly tested bytes as a staging artifact, not a GitHub Release.
Copy-Item -LiteralPath $setup -Destination out/screens
$checksum = (Get-FileHash -Algorithm SHA256 -LiteralPath $setup).Hash.ToLowerInvariant()
$fileName = [IO.Path]::GetFileName($setup)
Set-Content -Path "out/screens/$fileName.sha256" -Encoding ascii -Value "$checksum  $fileName"
Write-Host "Staged tested installer SHA-256: $checksum"
