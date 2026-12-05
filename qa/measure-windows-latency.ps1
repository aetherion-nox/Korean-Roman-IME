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
$script:out = (Resolve-Path 'out/latency').Path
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

function Sample([string]$raw,[string]$expected,[int]$n) {
    Tap 27
    $edit.Clear()
    Pump 20
    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    foreach ($c in $raw.ToUpperInvariant().ToCharArray()) {
        [NativeQA]::Event([byte]$c, 0, $false)
        [NativeQA]::Event([byte]$c, 0, $true)
    }
    $compose = $null
    $candidate = $null
    do {
        $null = $window.Dispatcher.Invoke([Action]{}, [System.Windows.Threading.DispatcherPriority]::Background)
        if ($edit.Text -eq $expected) {
            if ($null -eq $compose) { $compose = $timer.Elapsed.TotalMilliseconds }
            if ([NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero) {
                $candidate = $timer.Elapsed.TotalMilliseconds
                break
            }
        }
        Start-Sleep -Milliseconds 2
    } while ($timer.ElapsedMilliseconds -lt 3500)
    if ($null -eq $compose -or $null -eq $candidate) {
        Write-Host "IME_SAMPLE_MISSING raw=$raw iteration=$n text=$($edit.Text) compose=$compose"
    }
    return [pscustomobject]@{raw=$raw;trial=$n;compose_ms=$compose;visible_panel_ms=$candidate}
}
try {
    # Use the first key after startup as a separate cold-probe sample.
    $a = [string][char]0xC544
    $han = [string][char]0xD55C
    $results = @((Sample 'a' $a -1))
    for ($n = 0; $n -lt 12; $n++) {
        $results += Sample 'a' $a $n
        $results += Sample 'han' $han $n
    }
    foreach ($q in @('a','han')) {
        if (@($results | Where-Object { $_.raw -eq $q -and $_.trial -ge 0 -and $null -ne $_.visible_panel_ms }).Count -lt 8) {
            throw "Fewer than eight actual composition and window observations for $q"
        }
    }
    $results | ConvertTo-Json | Set-Content (Join-Path $script:out 'windows-real-typing.json') -Encoding UTF8
} finally {
    $window.Close()
}
