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
    [StructLayout(LayoutKind.Sequential)]
    public struct Point { public int x,y; }
    [DllImport("user32")] public static extern IntPtr WindowFromPoint(Point point);
    public static bool Exposed(IntPtr h) {
        Rect r;
        if (!GetWindowRect(h, out r) || r.Right-r.Left < 120 || r.Bottom-r.Top < 20) return false;
        return WindowFromPoint(new Point{x=(r.Left+r.Right)/2, y=(r.Top+r.Bottom)/2}) == h;
    }
    public static IntPtr VisibleCandidate() {
        IntPtr h = IntPtr.Zero;
        IntPtr foreground = GetForegroundWindow();
        uint pid = GetPid(foreground);
        while ((h=FindWindowEx(IntPtr.Zero,h,"KoreanRomanIME.Candidates.cffd653c","Korean Roman IME")) != IntPtr.Zero) {
            if (IsWindowVisible(h) && GetPid(h) == pid && Exposed(h)) return h;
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
    [StructLayout(LayoutKind.Sequential)]
    public struct Gui { public int cbSize; public int flags; public IntPtr active, focus, capture, menuOwner, moveSize, caret; public Rect caretRect; }
    [DllImport("user32")] public static extern bool GetGUIThreadInfo(uint id, ref Gui info);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr h, StringBuilder s, int n);
    [DllImport("user32")] public static extern bool EnumChildWindows(IntPtr h, EnumChild proc, IntPtr data);
    public delegate bool EnumChild(IntPtr h, IntPtr data);
    [DllImport("user32")] public static extern IntPtr SendMessage(IntPtr h, uint message, IntPtr w, IntPtr l);
    public static string ClassName(IntPtr h) { var s = new StringBuilder(256); GetClassName(h,s,s.Capacity); return s.ToString(); }
    public static IntPtr Focused() { var info = new Gui(); info.cbSize = Marshal.SizeOf(typeof(Gui)); return GetGUIThreadInfo(0,ref info)?info.focus:IntPtr.Zero; }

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
$null = [NativeQA]::SetProcessDPIAware()
$folder = Join-Path ([Environment]::GetFolderPath("MyDocuments")) ("ImeQa-" + [guid]::NewGuid().ToString('N'))
$null = New-Item -Type Directory -Path $folder
$file = Join-Path $folder 'draft.txt'
[IO.File]::WriteAllText($file, 'ime-rename-fixture')
$script:explorer = $null
$script:h = [IntPtr]::Zero
$script:results = @()
function Ctrl-Key([byte]$key) {
    [NativeQA]::Event(17,0,$false)
    try { Tap $key } finally { [NativeQA]::Event(17,0,$true) }
    Pump 200
}
function Require-Focus {
    if ($script:h -eq [IntPtr]::Zero -or [NativeQA]::GetForegroundWindow() -ne $script:h) {
        throw 'Explorer does not have foreground focus'
    }
    $node = [Windows.Automation.AutomationElement]::FocusedElement
    Write-Host ('Focused: ' + $node.Current.ControlType.ProgrammaticName + ' ' + $node.Current.AutomationId + ' ' + $node.Current.ClassName)
    if (!$node -or !$node.Current.HasKeyboardFocus -or $node.Current.IsPassword) { throw 'Could not verify focused editor' }
}
function Capture([string]$name) {
    $image = [Drawing.Bitmap]::new([NativeQA]::GetSystemMetrics(0),[NativeQA]::GetSystemMetrics(1))
    $g = [Drawing.Graphics]::FromImage($image)
    try {
        $g.CopyFromScreen(0,0,0,0,$image.Size)
        $image.Save((Join-Path (Resolve-Path 'out/screens').Path "Explorer-$name.png"),[Drawing.Imaging.ImageFormat]::Png)
    } finally { $g.Dispose(); $image.Dispose() }
}
function Test-Panel([string]$name,[string]$raw,[byte]$digit) {
    Require-Focus
    $editor = [Windows.Automation.AutomationElement]::FocusedElement
    if ($editor.Current.ControlType -ne [Windows.Automation.ControlType]::Edit -and
        $editor.Current.ControlType -ne [Windows.Automation.ControlType]::Document) {
        throw "Unexpected focus for $name"
    }
    if ($name -ne 'rename') {
        $info = $editor.Current
        $searchField = ($info.AutomationId + ' ' + $info.Name + ' ' + $info.ClassName)
        if ($searchField -notmatch 'Search') {
            $parent = [Windows.Automation.TreeWalker]::ControlViewWalker.GetParent($editor)
            if (!$parent -or ($parent.Current.AutomationId + ' ' + $parent.Current.Name + ' ' + $parent.Current.ClassName) -notmatch 'Search') {
                throw "Cannot confirm folder search field: $searchField"
            }
        }
    }
    Type-Roman $raw
    $panel = [IntPtr]::Zero
    for ($i=0; $i -lt 50; $i++) {
        Pump 120
        $panel = [NativeQA]::VisibleCandidate()
        if ($panel -ne [IntPtr]::Zero -and $i -ge 10) { break }
    }
    Require-Focus
    Capture "$name-before"
    $visible = $panel -ne [IntPtr]::Zero
    Write-Host "$name raw=$raw exposed=$visible"
    if (!$visible) { throw "Candidate panel missing or covered: $name" }
    Tap $digit
    Pump 700
    Capture "$name-after"
    if ([NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero) { throw 'Candidate selection did not close the panel' }
}
function Read-Field {
    Require-Focus
    Set-Clipboard -Value '__EMPTY__'
    Ctrl-Key 65
    Ctrl-Key 67
    return Get-Clipboard -Raw
}
try {
    $shell = New-Object -ComObject Shell.Application
    if (![NativeQA]::FindWindow('Shell_TrayWnd',$null).ToInt64()) { Start-Process explorer.exe; Pump 3500 }
    $leaf = Split-Path $folder -Leaf
    Start-Process explorer.exe -ArgumentList "/select,`"$file`""
    for ($i=0; $i -lt 60; $i++) {
        Pump 300
        if ($i -eq 20) { $shell.Open($folder) }
        $native = [NativeQA]::FindWindow('CabinetWClass',$leaf)
        if ($native -ne [IntPtr]::Zero) { $script:h = $native; break }
        $script:explorer = @($shell.Windows()) | Where-Object {
            try { (Split-Path $_.Document.Folder.Self.Path -Leaf) -eq $leaf } catch { $false }
        } | Select-Object -First 1
        if ($script:explorer) { break }
    }
    if ($script:explorer) { $script:h = [IntPtr]($script:explorer.HWND) }
    if ($script:h -eq [IntPtr]::Zero) {
        Get-Process explorer | Format-List Id,MainWindowTitle,SessionId
        Capture 'fixture-failure'
        throw 'Explorer desktop unavailable or fixture window not found'
    }
    $null = [NativeQA]::SetForegroundWindow($script:h)
    Pump 700
    $null = [NativeQA]::LoadKeyboardLayout('00000412',1)
    if ([NativeQA]::Activate() -ne 0) { throw 'Could not activate the Korean Roman IME profile' }
    Pump 1200
    if ($script:explorer) {
        $item = $script:explorer.Document.Folder.ParseName('draft.txt')
        $script:explorer.Document.SelectItem($item, 29)
    } else { Tap 36 }
    Pump 500
    Require-Focus
    Tap 113
    Pump 650
    $name = [string][char]0xC544
    try {
        Test-Panel 'rename' 'a' 49
        Tap 13
        Pump 1100
        Capture 'rename-final'
        $dest = Join-Path $folder ($name + '.txt')
        if (!(Test-Path -LiteralPath $dest) -or [IO.File]::ReadAllText($dest) -ne 'ime-rename-fixture') { throw 'Incorrect renamed file or extension' }
        $script:results += @{case='rename';passed=$true;actual=($name + '.txt')}
    } catch {
        Write-Host $_
        $script:results += @{case='rename';passed=$false;error="$($_.Exception.Message)"}
        if ([NativeQA]::GetForegroundWindow() -eq $script:h) { Tap 27 }
    }
    Require-Focus
    Ctrl-Key 69
    Pump 800
    try {
        Test-Panel 'search' 'a' 49
        $actual = Read-Field
        if ($actual -cne $name) { throw "Incorrect search text <$actual>" }
        $script:results += @{case='search';passed=$true;actual=$actual}
    } catch {
        Write-Host $_
        $script:results += @{case='search';passed=$false;error="$($_.Exception.Message)"}
    }
    Require-Focus
    Ctrl-Key 69
    Ctrl-Key 65
    Tap 8
    Pump 400
    Tap 20
    try {
        Test-Panel 'jamo-bs' 'bs' 49
        $actual = Read-Field
        if ($actual -cne [string][char]0x3144) { throw "Incorrect jamo text <$actual>" }
        $script:results += @{case='jamo-bs';passed=$true;actual=$actual}
        Ctrl-Key 69
        Ctrl-Key 65
        Tap 8
        Pump 400
        Test-Panel 'jamo-latin' 'bs' 50
        $actual = Read-Field
        if ($actual -cne 'bs') { throw "Incorrect second candidate <$actual>" }
        $script:results += @{case='jamo-latin';passed=$true;actual=$actual}
    } finally {
        if ([NativeQA]::GetForegroundWindow() -eq $script:h) { Tap 27; Tap 20 }
    }
    if (@($script:results | Where-Object { !$_.passed }).Count -ne 0) { throw 'Explorer regression' }
} finally {
    $script:results | ConvertTo-Json | Tee-Object -FilePath 'out/screens/explorer-result.json'
    if ($script:h -ne [IntPtr]::Zero) {
        $trace = Join-Path $env:TEMP ('KoreanRomanIME-tsf-' + [NativeQA]::GetPid($script:h) + '.log')
        if (Test-Path $trace) {
            Get-Content $trace -Encoding Unicode | Select-Object -Last 100 | Write-Host
            Copy-Item $trace out/screens/explorer-tsf.log
        }
    }
    if ($script:explorer) { $script:explorer.Quit() }
}
