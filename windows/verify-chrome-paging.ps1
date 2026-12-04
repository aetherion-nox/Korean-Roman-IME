[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationFramework, UIAutomationClient, UIAutomationTypes
Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Runtime.InteropServices;

[ComImport, Guid("71C6E74C-0F28-11D8-A82A-00065B84435C"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface ITfProfilesQA {
    [PreserveSig] int ActivateProfile(uint type, ushort language, ref Guid service, ref Guid profile, IntPtr layout, uint flags);
}

public static class NativeQA {
    [DllImport("user32")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
    [DllImport("user32")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32")] public static extern bool AllowSetForegroundWindow(uint id);
    [DllImport("user32")] public static extern uint GetWindowThreadProcessId(IntPtr window, out uint process);
    public static uint GetPid(IntPtr window) { uint id; GetWindowThreadProcessId(window, out id); return id; }
    [DllImport("user32")] public static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr hwnd, StringBuilder buffer, int count);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr FindWindow(string cls, string title);
    [DllImport("user32")] public static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayout(string layout, uint flags);
    [DllImport("user32")] public static extern IntPtr GetKeyboardLayout(uint thread);
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    [DllImport("input.dll", EntryPoint="InstallLayoutOrTip", ExactSpelling=true, CharSet=CharSet.Unicode)]
    public static extern bool InstallLayoutOrTip(string profile, uint flags);
    public static int Activate() {
        Guid service = new Guid("F0303CA7-DA96-4EB2-AAE9-9AAD5B668009");
        Guid profile = new Guid("171D3698-0EB7-4A4E-BD62-CA665106AC94");
        var mgr = (ITfProfilesQA)Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("33C53A50-F456-4884-B049-85FD643ECFED")));
        try { return mgr.ActivateProfile(1, 0x0412, ref service, ref profile, IntPtr.Zero, 0x30000005); }
        finally { Marshal.ReleaseComObject(mgr); }
    }
    public static void Event(byte vk, byte scan, bool up) { keybd_event(vk, scan, up ? 2U : 0U, UIntPtr.Zero); }
    public static string Title(IntPtr hwnd) { var s = new StringBuilder(255); GetWindowText(hwnd, s, s.Capacity); return s.ToString(); }
}
'@
function Pump([int]$ms) {
    $deadline = [DateTime]::UtcNow.AddMilliseconds($ms)
    do {
        Start-Sleep -Milliseconds 25
    } while ([DateTime]::UtcNow -lt $deadline)
}
function Tap([byte]$vk, [byte]$scan=0) {
    [NativeQA]::Event($vk, $scan, $false)
    [NativeQA]::Event($vk, $scan, $true)
    Pump 70
}
function Type-Roman([string]$value) {
    foreach ($c in $value.ToUpperInvariant().ToCharArray()) { Tap ([byte]$c) }
}
function Do-Commit([string]$word, [int[]]$buttons, [string]$step) {
    Tap 27
    $edit.Clear()
    Type-Roman $word
    Pump 2200
    $panel = [NativeQA]::FindWindow('KoreanRomanIME.Candidates.cffd653c', $null)
    $visible = [NativeQA]::IsWindowVisible($panel)
    $pending = $edit.Text
    $state = $edit.Text
    foreach ($key in $buttons) {
        if ($key -eq 187) { Tap 187 13 } elseif ($key -eq 189) { Tap 189 12 } else { Tap $key }
        $state = $edit.Text
    }
    Tap 49
    Pump 250
    $value = $edit.Text
    Write-Host ("PAGING {0} {1}: visible={2} preedit=<{3}> after-key=<{4}> committed=<{5}>" -f $word,$step,$visible,$pending,$state,$value)
    return $value
}
$enabled = [NativeQA]::InstallLayoutOrTip('0412:{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}{171D3698-0EB7-4A4E-BD62-CA665106AC94}', 0)
Write-Host "Windows API enabled custom TIP for this test user: $enabled"

# The fresh Chrome profile has no logged-in data or extensions. CDP is used only
# to focus the input and read its value; all typing goes through Windows.
$chrome = @(
    "$env:ProgramFiles\Google\Chrome\Application\chrome.exe",
    "${env:ProgramFiles(x86)}\Google\Chrome\Application\chrome.exe"
) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (!$chrome) { throw 'Chrome is not installed on the Windows runner' }
Write-Host ("CHROME version " + (Get-Item $chrome).VersionInfo.ProductVersion)
$testProfile = Join-Path $env:RUNNER_TEMP 'chrome-ime-qa'
$cdp = 9238
$browser = Start-Process $chrome -ArgumentList @('--no-first-run','--no-default-browser-check','--disable-search-engine-choice-screen', "--remote-debugging-port=$cdp", "--user-data-dir=`"$testProfile`"", 'about:blank') -PassThru
$driver = Join-Path $PSScriptRoot 'chrome-ime-cdp.mjs'
function Cdp([string]$cmd, [string]$arg = '') {
    $out = if ($arg) { & node $driver $cdp $cmd $arg } else { & node $driver $cdp $cmd }
    if ($LASTEXITCODE -ne 0) { throw "Chrome $cmd failed" }
    return $out
}
function Handle-Chrome {
    foreach ($attempt in 1..30) {
        $script:browser.Refresh()
        if ($script:browser.MainWindowHandle -ne [IntPtr]::Zero) { return $script:browser.MainWindowHandle }
        Pump 250
    }
    throw 'Chrome window unavailable'
}
function Ensure-Foreground {
    $foreground = [NativeQA]::GetForegroundWindow()
    if ([NativeQA]::GetPid($foreground) -ne $script:browser.Id) {
        $null = [NativeQA]::SetForegroundWindow($script:chromeHandle)
        Pump 220
    }
    if ([NativeQA]::GetPid([NativeQA]::GetForegroundWindow()) -ne $script:browser.Id) {
        throw 'Chrome could not get keyboard focus'
    }
}
function Clear-Field {
    Tap 27
    [NativeQA]::Event(17, 0, $false)
    Tap 65
    [NativeQA]::Event(17, 0, $true)
    Tap 8
}
function Switch-Layout {
    [NativeQA]::Event(91, 0, $false)
    Tap 32
    [NativeQA]::Event(91, 0, $true)
    Pump 700
}
function Test-Page([string]$label, [string]$url) {
    Write-Host "CHROME SCENARIO $label"
    try {
        $box = Cdp 'open' $url
        Write-Host "CHROME FIELD $label $box"
        Ensure-Foreground
        $typed = ''
        foreach ($attempt in 0..3) {
            Clear-Field
            Type-Roman 'han'
            Pump 1800
            $typed = Cdp 'value'
            Write-Host "CHROME CONTROL $label layout=$attempt <$typed>"
            if ($typed -eq [string][char]0xD55C) { break }
            Switch-Layout
            Ensure-Foreground
        }
        if ($typed -ne [string][char]0xD55C) { throw 'Input method could not be activated in Chrome for this scenario' }
        Clear-Field
        Type-Roman 'ga'
        Pump 2400
        $panel = [NativeQA]::FindWindow('KoreanRomanIME.Candidates.cffd653c', 'Korean Roman IME')
        Write-Host "CHROME PANEL $label visible=$([NativeQA]::IsWindowVisible($panel))"
        Add-Content -Path $env:KOREAN_IME_PAGING_QA_LOG -Value "CASE_BEGIN $label"
        Tap 187 13
        Pump 550
        Tap 189 12
        Pump 350
        Tap 189 12
        Pump 320
        Add-Content -Path $env:KOREAN_IME_PAGING_QA_LOG -Value "CASE_END $label"
        Write-Host "CHROME PREEDIT $label <$(Cdp 'value')>"
        Tap 27
    } catch {
        Write-Host "CHROME SCENARIO UNVERIFIED $label $($_.Exception.Message)"
    }
}
try {
    $script:chromeHandle = Handle-Chrome
    $null = [NativeQA]::LoadKeyboardLayout('00000412', 1)
    Write-Host ('CHROME requested IME profile result: 0x{0:X8}' -f [NativeQA]::Activate())
    Ensure-Foreground
    Test-Page 'plain-input' 'data:text/html,%3Ctitle%3EChrome%20IME%20QA%3C%2Ftitle%3E%3Cinput%20id%3Dq%20name%3Dp%20style%3D%22margin%3A10vh%3Bfont-size%3A24px%22%3E'
    Test-Page 'yahoo-japan-home' 'https://www.yahoo.co.jp/'
    Test-Page 'yahoo-japan-web-search' 'https://search.yahoo.co.jp/'
} finally {
    if (!$browser.HasExited) { $null = $browser.CloseMainWindow() }
}
