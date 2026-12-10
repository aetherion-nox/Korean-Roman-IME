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
    [StructLayout(LayoutKind.Sequential)]
    public struct Gui { public int cbSize; public int flags; public IntPtr active, focus, capture, menuOwner, moveSize, caret; public Rect caretRect; }
    [DllImport("user32")] public static extern bool GetGUIThreadInfo(uint id, ref Gui info);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr h, StringBuilder s, int n);
    [DllImport("user32")] public static extern bool EnumChildWindows(IntPtr h, EnumChild proc, IntPtr data);
    public delegate bool EnumChild(IntPtr h, IntPtr data);
    [DllImport("user32")] public static extern IntPtr SendMessage(IntPtr h, uint message, IntPtr w, IntPtr l);
    public static string ClassName(IntPtr h) { var s = new StringBuilder(256); GetClassName(h,s,s.Capacity); return s.ToString(); }
    public static IntPtr Focused() { var info = new Gui(); info.cbSize = Marshal.SizeOf(typeof(Gui)); return GetGUIThreadInfo(0,ref info)?info.focus:IntPtr.Zero; }
    public static IntPtr Editor(IntPtr parent) {
        IntPtr result=IntPtr.Zero;
        EnumChildWindows(parent,delegate(IntPtr child, IntPtr data) {
            if (IsWindowVisible(child) && ClassName(child)=="Scintilla") { result=child; return false; }
            return true;
        },IntPtr.Zero);
        return result;
    }
    public static long Length(IntPtr editor) { return SendMessage(editor,2183,IntPtr.Zero,IntPtr.Zero).ToInt64(); }
    public static void Copy(IntPtr editor) { SendMessage(editor,2013,IntPtr.Zero,IntPtr.Zero); SendMessage(editor,2178,IntPtr.Zero,IntPtr.Zero); }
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
$exe = @("$env:ProgramFiles\Notepad++\notepad++.exe", "${env:ProgramFiles(x86)}\Notepad++\notepad++.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (!$exe) { throw 'Notepad++ is not installed' }
$p = Start-Process $exe -ArgumentList @('-multiInst','-nosession','-noPlugin') -PassThru
try {
    for ($i=0; $i -lt 40; $i++) { $p.Refresh(); if ($p.MainWindowHandle -ne [IntPtr]::Zero) { break }; Pump 250 }
    $h = $p.MainWindowHandle
    if ($h -eq [IntPtr]::Zero) { throw 'Notepad++ window unavailable' }
    $null = (New-Object -ComObject WScript.Shell).AppActivate($p.Id)
    $null = [NativeQA]::SetForegroundWindow($h)
    Pump 600
    if ([NativeQA]::GetForegroundWindow() -ne $h) { throw 'Notepad++ focus not verified' }
    $editor = [NativeQA]::Editor($h)
    if ($editor -eq [IntPtr]::Zero) { throw 'No visible Scintilla editor in Notepad++' }
    $rect = New-Object 'NativeQA+Rect'
    if (![NativeQA]::GetWindowRect($editor,[ref]$rect)) { throw 'Editor bounds unavailable' }
    $null = [NativeQA]::SetCursorPos($rect.Left + [Math]::Min(80, [int](($rect.Right-$rect.Left)/2)), $rect.Top + [Math]::Min(40, [int](($rect.Bottom-$rect.Top)/2)))
    [NativeQA]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
    [NativeQA]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
    Pump 500
    if ([NativeQA]::Focused() -ne $editor) { throw ('Scintilla did not receive keyboard focus; focused=' + [NativeQA]::ClassName([NativeQA]::Focused())) }
    # Verify the selected control can actually receive ordinary editing commands
    # before enabling the IME, independently of clipboard result assertions.
    Set-Clipboard -Value 'ime-focus-check'
    [NativeQA]::Event(17,0,$false); Tap 86; [NativeQA]::Event(17,0,$true)
    Pump 300
    if ([NativeQA]::Length($editor) -ne 15) { throw 'Test control did not receive ordinary paste; cannot assess IME' }
    [NativeQA]::Event(17,0,$false); Tap 65; [NativeQA]::Event(17,0,$true); Tap 8
    Pump 200
    if ([NativeQA]::Length($editor) -ne 0) { throw 'Test control did not clear' }
    $null = [NativeQA]::LoadKeyboardLayout('00000412', 1)
    $activation = [NativeQA]::Activate()
    Write-Host ('Notepad++ profile activation: 0x{0:X8}' -f $activation)
    if ($activation -ne 0) { throw 'TSF activation failed' }
    Pump 1400
    [uint32]$editorPid = 0
    $editorThread = [NativeQA]::GetWindowThreadProcessId($editor,[ref]$editorPid)
    Write-Host ('Editor keyboard layout: 0x{0:X}; focus class {1}' -f ([NativeQA]::GetKeyboardLayout($editorThread)).ToInt64(), [NativeQA]::ClassName([NativeQA]::Focused()))
    $results = @()
    foreach ($word in @('a','hanguk')) {
        Tap 27
        [NativeQA]::Event(17,0,$false); Tap 65; [NativeQA]::Event(17,0,$true); Tap 8
        Type-Roman $word
        Pump 2400
        if ([NativeQA]::GetForegroundWindow() -ne $h -or [NativeQA]::Focused() -ne $editor) { throw 'Notepad++ lost editor focus' }
        $visible = [NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero
        $bounds = New-Object 'NativeQA+Rect'
        if ([NativeQA]::GetWindowRect($h,[ref]$bounds)) {
            $bitmap = [System.Drawing.Bitmap]::new($bounds.Right-$bounds.Left,$bounds.Bottom-$bounds.Top)
            $g = [System.Drawing.Graphics]::FromImage($bitmap)
            try { $g.CopyFromScreen($bounds.Left,$bounds.Top,0,0,$bitmap.Size); $bitmap.Save((Join-Path (Resolve-Path 'out/screens').Path "NotepadPlus-$word-before.png"), [System.Drawing.Imaging.ImageFormat]::Png) } finally { $g.Dispose(); $bitmap.Dispose() }
        }
        $digit = if ($word -eq 'a') { 49 } else { 51 }
        Tap $digit; Pump 500
        $committedLength = [NativeQA]::Length($editor)
        Set-Clipboard -Value '__IME_QA_EMPTY__'
        # Read the real document via Scintilla's select/copy commands.
        # All actual composition and selection keystrokes still go through Windows.
        [NativeQA]::Copy($editor)
        Pump 250
        $actual = Get-Clipboard -Raw
        $expected = if ($word -eq 'a') { [string][char]0xC544 } else { 'hanguk' }
        $results += [ordered]@{host='Notepad++';raw=$word;visible_panel=$visible;document_bytes=$committedLength;committed=$actual;expected=$expected}
    }
    $results | ConvertTo-Json -Depth 4 | Tee-Object -FilePath 'out/screens/notepadplus-result.json'
    foreach ($r in $results) { if (!$r.visible_panel -or $r.committed -ne $r.expected) { throw "Notepad++ candidate/commit regression for $($r.raw)" } }
} finally {
    $trace = Join-Path $env:TEMP ("KoreanRomanIME-tsf-" + $p.Id + ".log")
    if (Test-Path $trace) {
        Get-Content $trace -Encoding Unicode | Select-Object -Last 120 | Write-Host
        Copy-Item $trace 'out/screens/notepadplus-tsf.log' -Force
    } else { Write-Host 'No opt-in TSF trace from Notepad++ process (DLL might not have activated, or log unavailable)' }
    if (!$p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue }
}
