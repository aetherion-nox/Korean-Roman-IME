[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationFramework, UIAutomationClient, UIAutomationTypes, System.Drawing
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
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr FindWindowEx(IntPtr parent, IntPtr after, string cls, string title);
    public static IntPtr VisibleCandidate() {
        IntPtr h = IntPtr.Zero;
        IntPtr foreground = GetForegroundWindow();
        uint pid = GetPid(foreground);
        while ((h=FindWindowEx(IntPtr.Zero,h,"KoreanRomanIME.Candidates.cffd653c","Korean Roman IME")) != IntPtr.Zero) {
            if (IsWindowVisible(h) && GetPid(h) == pid) return h;
        }
        return IntPtr.Zero;
    }
    [DllImport("user32")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
    [DllImport("user32")] public static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayout(string layout, uint flags);
    [DllImport("user32")] public static extern IntPtr GetKeyboardLayout(uint thread);
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    [DllImport("input.dll", EntryPoint="InstallLayoutOrTip", ExactSpelling=true, CharSet=CharSet.Unicode)]
    public static extern bool InstallLayoutOrTip(string profile, uint flags);
    [StructLayout(LayoutKind.Sequential)]
    public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32")] public static extern bool GetWindowRect(IntPtr hwnd, out Rect rect);
    [DllImport("user32")] public static extern int GetSystemMetrics(int which);
    [DllImport("user32")] public static extern bool SetProcessDPIAware();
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
$testProfile = Join-Path $env:RUNNER_TEMP ('chrome-ime-qa-' + [Guid]::NewGuid().ToString('N'))
$cdp = 9238
$browser = Start-Process $chrome -ArgumentList @('--no-first-run','--no-default-browser-check','--disable-search-engine-choice-screen', "--remote-debugging-port=$cdp", "--user-data-dir=`"$testProfile`"", 'about:blank') -PassThru
$driver = Join-Path $PSScriptRoot 'chrome-ime-cdp.mjs'
function Cdp([string]$cmd, [string]$arg = '') {
    $out = if ($arg) { & node $driver $cdp $cmd $arg } else { & node $driver $cdp $cmd }
    if ($LASTEXITCODE -ne 0) { throw "Chrome $cmd failed" }
    return $out
}
function Handle-Chrome {
    foreach ($attempt in 1..120) {
        $targetWindow = Get-Process chrome -ErrorAction SilentlyContinue |
            Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero -and $_.MainWindowTitle -like 'Windows IME candidate test*' } |
            Select-Object -First 1
        if ($targetWindow) {
            $script:browser = $targetWindow
            return $targetWindow.MainWindowHandle
        }
        $script:browser.Refresh()
        if ($script:browser.MainWindowHandle -ne [IntPtr]::Zero) { return $script:browser.MainWindowHandle }
        Pump 250
    }
    throw 'Chrome window unavailable'
}
function Ensure-Foreground {
    $foreground = [NativeQA]::GetForegroundWindow()
    if ($foreground -eq $script:chromeHandle) { return }
    $null = (New-Object -ComObject WScript.Shell).AppActivate($script:browser.Id)
    $null = [NativeQA]::SetForegroundWindow($script:chromeHandle)
    Pump 500
    $foreground = [NativeQA]::GetForegroundWindow()
    if ($foreground -ne $script:chromeHandle) {
        $rect = New-Object 'NativeQA+Rect'
        if ([NativeQA]::GetWindowRect($script:chromeHandle,[ref]$rect)) {
            $null = [NativeQA]::SetCursorPos($rect.Left + 180, $rect.Top + 170)
            [NativeQA]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
            [NativeQA]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
            Pump 500
        }
    }
    $foreground = [NativeQA]::GetForegroundWindow()
    if ($foreground -ne $script:chromeHandle -and [NativeQA]::GetPid($foreground) -ne $script:browser.Id) {
        throw ("Chrome did not get keyboard focus; foreground=" + [NativeQA]::Title($foreground))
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
function Save-Rect([string]$name,[int]$left,[int]$top,[int]$width,[int]$height) {
    if ($width -lt 1 -or $height -lt 1) { throw "Bad screenshot bounds $width x $height" }
    $bitmap = [System.Drawing.Bitmap]::new($width, $height)
    $bitmap.SetResolution(96,96)
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    try {
        $graphics.CopyFromScreen($left,$top,0,0,$bitmap.Size)
        $bitmap.Save((Join-Path $script:out $name), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $graphics.Dispose(); $bitmap.Dispose() }
}
function Save-Desktop([string]$name) {
    Save-Rect $name 0 0 ([NativeQA]::GetSystemMetrics(0)) ([NativeQA]::GetSystemMetrics(1))
}
function Save-Panel([string]$name) {
    $handle = [NativeQA]::VisibleCandidate()
    if ($handle -eq [IntPtr]::Zero -or ![NativeQA]::IsWindowVisible($handle)) { throw 'Native candidate window not visible' }
    $rect = New-Object 'NativeQA+Rect'
    if (![NativeQA]::GetWindowRect($handle,[ref]$rect)) { throw 'Candidate bounds unavailable' }
    Save-Rect $name $rect.Left $rect.Top ($rect.Right-$rect.Left) ($rect.Bottom-$rect.Top)
    (Get-FileHash (Join-Path $script:out $name)).Hash
}
$script:out = (Resolve-Path 'out/screens').Path
$null = [NativeQA]::SetProcessDPIAware()
try {
    $null = [NativeQA]::LoadKeyboardLayout('00000412', 1)
    Write-Host ('CHROME profile result: 0x{0:X8}' -f [NativeQA]::Activate())
    $url = 'data:text/html,%3Ctitle%3EWindows%20IME%20candidate%20test%3C%2Ftitle%3E%3Ch2%20style%3D%22margin%3A40px%2024px%2010px%22%3EKorean%20Roman%20IME%3A%20single-key%20candidate%20test%3C%2Fh2%3E%3Cinput%20id%3Dq%20name%3Dp%20style%3D%22margin%3A16px%2024px%3Bfont-size%3A28px%22%3E'
    Write-Host (Cdp 'open' $url)
    $script:chromeHandle = Handle-Chrome
    Ensure-Foreground
    $typed = ''
    foreach ($attempt in 0..4) {
        Clear-Field
        Type-Roman 'han'
        Pump 1500
        $typed = Cdp 'value'
        $panel = [NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero
        Write-Host "CHROME CONTROL layout=$attempt <$typed> panel=$panel"
        if ($typed -eq [string][char]0xD55C) { break }
        Switch-Layout
        Ensure-Foreground
    }
    $result = @()
    if ($typed -eq [string][char]0xD55C) {
        foreach ($word in @('a','hanguk')) {
            Clear-Field
            Type-Roman $word
            Pump 2400
            Ensure-Foreground
            $pre = Cdp 'value'
            $visible = [NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero
            Save-Desktop "Chrome-$word-before.png"
            Tap 51
            Pump 420
            $commit = Cdp 'value'
            Save-Desktop "Chrome-$word-after.png"
            $result += [ordered]@{ host='Chrome'; raw=$word; visible_panel=$visible; preedit=$pre; pressed_digit=3; after_digit=$commit }
        }
    } else {
        Save-Desktop 'Chrome-not-activated.png'
        $result += [ordered]@{host='Chrome'; status='profile not activated'; observed=$typed}
    }
    $result | ConvertTo-Json -Depth 4 | Tee-Object -FilePath (Join-Path $script:out 'chrome-result.json')
} finally { if (!$browser.HasExited) { $null = $browser.CloseMainWindow() } }
