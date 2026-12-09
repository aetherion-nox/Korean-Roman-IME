# Run after installing one A/B arm in a disposable Windows session.
param([Parameter(Mandatory)][ValidateSet('baseline','candidate')][string]$Arm)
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
    [DllImport("user32")] public static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayout(string layout, uint flags);
    [DllImport("user32")] public static extern IntPtr GetKeyboardLayout(uint thread);
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    [DllImport("input.dll", EntryPoint="InstallLayoutOrTip", ExactSpelling=true, CharSet=CharSet.Unicode)]
    public static extern bool InstallLayoutOrTip(string profile, uint flags);
    [StructLayout(LayoutKind.Sequential)]
    public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32")] public static extern bool GetWindowRect(IntPtr hwnd, out Rect rect);
    [DllImport("user32")] public static extern short GetKeyState(int key);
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
        $null = $window.Dispatcher.Invoke([Action]{}, [System.Windows.Threading.DispatcherPriority]::Background)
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

$script:out = (New-Item -ItemType Directory -Force "out/screens/$Arm").FullName
$null = [NativeQA]::SetProcessDPIAware()
$enabled = [NativeQA]::InstallLayoutOrTip('0412:{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}{171D3698-0EB7-4A4E-BD62-CA665106AC94}', 0)
$window = New-Object Windows.Window
$window.Title = 'Windows desktop editor - Korean Roman IME test'
$window.Topmost = $true
$window.Width = 575; $window.Height = 180
$window.WindowStartupLocation = 'CenterScreen'
$edit = New-Object Windows.Controls.TextBox
$edit.FontSize = 26
$edit.Margin = 20
$window.Content = $edit
$window.Show()
$null = $window.Activate()
$handle = (New-Object Windows.Interop.WindowInteropHelper $window).Handle
$null = [NativeQA]::SetForegroundWindow($handle)
$null = $edit.Focus()
Pump 600
if ([NativeQA]::GetForegroundWindow() -ne $handle -or !$edit.IsKeyboardFocused) { throw 'Could not focus test editor' }
$null = [NativeQA]::LoadKeyboardLayout('00000412', 1)
Write-Host ('EDITOR profile result: 0x{0:X8}' -f [NativeQA]::Activate())
Pump 1500
try {
    $hangul = [string][char]0xd55c + [string][char]0xad84 # 한궄
    $jamo = [string][char]0x3131 + [string][char]0x314f # ㄱㅏ
    Type-Roman 'hanguk'
    Pump 1400
    if ([NativeQA]::GetForegroundWindow() -ne $handle) { throw 'Lost editor focus' }
    Save-Panel 'Korean-candidates.png' | Out-Null
    Save-Desktop 'Mode-Korean.png'
    Tap 50
    Pump 575
    if ($edit.Text -cne $hangul) { throw "Expected exact non-first Korean candidate, got <$($edit.Text)>" }

    Type-Roman 'hanguk'
    Pump 650
    Save-Panel 'Cancel-before.png' | Out-Null
    Tap 27
    Pump 475
    if ($edit.Text -cne $hangul -or [NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero) {
        throw 'Escape did not preserve the committed text or close candidates'
    }

    Tap 20 0x3a
    Type-Roman 'ga'
    Pump 650
    Save-Panel 'Jamo-candidates.png' | Out-Null
    Save-Desktop 'Mode-Jamo.png'
    Tap 49
    Pump 575
    if ($edit.Text -cne ($hangul + $jamo)) { throw "Expected the exact separate jamo, got <$($edit.Text)>" }

    Tap 20 0x3a
    Tap 16 0x2a
    if ([NativeQA]::GetKeyState(20) -band 1) { Tap 20 0x3a }
    Type-Roman 'a'
    Pump 475
    Save-Desktop 'Mode-English-lower.png'
    if ($edit.Text -cne ($hangul + $jamo + 'a')) { throw 'English lower-case was not passed through' }
    Tap 20 0x3a
    Type-Roman 'a'
    Pump 475
    Save-Desktop 'Mode-English-upper.png'
    if ($edit.Text -cne ($hangul + $jamo + 'aA')) { throw 'English upper-case was not passed through' }
    if ([NativeQA]::GetKeyState(20) -band 1) { Tap 20 0x3a }
    Tap 16 0x2a
    Write-Host "Installed ${Arm}: visible Korean/Jamo panels, exact non-first commit, Escape, and all four input modes."
} catch {
    Save-Desktop 'Unexpected-WPF-state.png'
    throw
} finally { $window.Close() }
