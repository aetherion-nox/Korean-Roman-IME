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
    $null = [NativeQA]::LoadKeyboardLayout('00000412', 1)
    Write-Host ('Notepad++ profile activation: 0x{0:X8}' -f [NativeQA]::Activate())
    Pump 1400
    $results = @()
    foreach ($word in @('a','hanguk')) {
        Tap 27
        [NativeQA]::Event(17,0,$false); Tap 65; [NativeQA]::Event(17,0,$true); Tap 8
        Type-Roman $word
        Pump 2400
        if ([NativeQA]::GetForegroundWindow() -ne $h) { throw 'Notepad++ lost focus' }
        $visible = [NativeQA]::VisibleCandidate() -ne [IntPtr]::Zero
        $bounds = New-Object 'NativeQA+Rect'
        if ([NativeQA]::GetWindowRect($h,[ref]$bounds)) {
            $bitmap = [System.Drawing.Bitmap]::new($bounds.Right-$bounds.Left,$bounds.Bottom-$bounds.Top)
            $g = [System.Drawing.Graphics]::FromImage($bitmap)
            try { $g.CopyFromScreen($bounds.Left,$bounds.Top,0,0,$bitmap.Size); $bitmap.Save((Join-Path (Resolve-Path 'out/screens').Path "NotepadPlus-$word-before.png"), [System.Drawing.Imaging.ImageFormat]::Png) } finally { $g.Dispose(); $bitmap.Dispose() }
        }
        $digit = if ($word -eq 'a') { 49 } else { 51 }
        Tap $digit; Pump 500
        Set-Clipboard -Value '__IME_QA_EMPTY__'
        [NativeQA]::Event(17,0,$false); Tap 65; Tap 67; [NativeQA]::Event(17,0,$true)
        Pump 250
        $actual = Get-Clipboard -Raw
        $expected = if ($word -eq 'a') { [string][char]0xC544 } else { 'hanguk' }
        $results += [ordered]@{host='Notepad++';raw=$word;visible_panel=$visible;committed=$actual;expected=$expected}
    }
    $results | ConvertTo-Json -Depth 4 | Tee-Object -FilePath 'out/screens/notepadplus-result.json'
    foreach ($r in $results) { if (!$r.visible_panel -or $r.committed -ne $r.expected) { throw "Notepad++ candidate/commit regression for $($r.raw)" } }
} finally { if (!$p.HasExited) { Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue } }
