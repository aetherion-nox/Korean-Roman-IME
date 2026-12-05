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
    $stable = 0
    $prev = ''
    for ($trial=0; $trial -lt 28; $trial++) {
        Tap 27; $edit.Clear()
        Type-Roman 'a'
        Pump 1600
        $value = $edit.Text
        if ($value -ne [string][char]0xC544) { throw "Unexpected preedit <$value>" }
        if ([NativeQA]::VisibleCandidate() -eq [IntPtr]::Zero) {
            Write-Host "WARMUP trial=$trial preedit=<$value> panel=pending"
            if ($trial -in @(0, 8, 20)) { Save-Desktop "Windows-editor-a-pending-$trial.png" }
            Pump 2000
            continue
        }
        $first = Save-Panel 'candidate-warmup.png' 
        Tap 187 13
        Pump 300
        $next = Save-Panel 'candidate-warmup-next.png'
        Write-Host "WARMUP trial=$trial first=$first next=$next"
        if ($first -eq $prev -and $first -ne $next) { $stable++ } else { $stable = 0 }
        $prev = $first
        if ($stable -ge 2) { break }
        Pump 2200
    }
    Tap 27; $edit.Clear()
    Type-Roman 'a'
    Pump 2300
    if ([NativeQA]::GetForegroundWindow() -ne $handle) { throw "Lost foreground" }
    $first = Save-Panel 'Windows-editor-a-page-1.png'
    Save-Desktop 'Windows-editor-a-first-screen.png'
    $hashes = @($first)
    for ($page=2; $page -le 12; $page++) {
        Tap 187 13
        Pump 420
        $name = "Windows-editor-a-page-$page.png"
        $current = Save-Panel $name
        if ($current -eq $hashes[-1]) {
            Remove-Item (Join-Path $script:out $name)
            break
        }
        if ($current -in $hashes) { throw 'Paging unexpectedly wrapped' }
        $hashes += $current
    }
    if ($hashes.Count -lt 2) { throw 'The official build did not show multiple pages in this environment' }
    Tap 189 12
    Pump 250
    $previous = Save-Panel 'candidate-page-up.png'
    if ($previous -ne $hashes[-2]) { throw 'Unshifted minus did not return to the previous observed candidate page' }
    for ($i=0;$i -lt $hashes.Count;$i++) { Tap 189 12 }
    Pump 250
    $again = Save-Panel 'candidate-back-first.png'
    if ($again -ne $hashes[0]) { throw 'Could not return to the first page' }
    Tap 49
    Pump 350
    $committed = $edit.Text
    $candidate = [NativeQA]::VisibleCandidate()
    if ($committed -ne [string][char]0xC544 -or [NativeQA]::IsWindowVisible($candidate)) { throw "Selection did not commit expected Hangul: <$committed>" }
    Write-Host "WINDOWS EDITOR UI PASS pages=$($hashes.Count) committed=<$committed>"
    [ordered]@{ version='1.0.5'; editor="WPF TextBox"; key='a'; committed=$committed; pages=$hashes.Count; panelHashes=$hashes } |
        ConvertTo-Json | Set-Content (Join-Path $script:out 'Windows-editor-a-result.json') -Encoding UTF8
    Remove-Item (Join-Path $script:out 'candidate-*.png') -ErrorAction SilentlyContinue
 } catch {
    Save-Desktop 'Windows-editor-a-diagnostic.png'
    throw
 } finally { $window.Close() }
