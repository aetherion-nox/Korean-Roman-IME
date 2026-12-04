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
    [DllImport("user32")] public static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr hwnd, StringBuilder buffer, int count);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr FindWindow(string cls, string title);
    [DllImport("user32")] public static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayout(string layout, uint flags);
    [DllImport("user32")] public static extern IntPtr GetKeyboardLayout(uint thread);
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
function Do-Commit([string]$word, [int[]]$buttons, [string]$step) {
    Tap 27
    $edit.Clear()
    Type-Roman $word
    Pump 2200
    $panel = [NativeQA]::FindWindow('KoreanRomanIME.Candidates.cffd653c', 'Korean Roman IME')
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
$window = New-Object Windows.Window
$window.Title = 'Korean Roman IME keyboard verification'
$window.Topmost = $true
$window.Width = 560; $window.Height = 160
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
if ([NativeQA]::GetForegroundWindow() -ne $handle -or !$edit.IsKeyboardFocused) { throw 'Test editor could not obtain desktop keyboard focus' }
$layout = [NativeQA]::LoadKeyboardLayout('00000412', 1)
Write-Host ('Requested Korean keyboard layout: 0x{0:X}' -f $layout.ToInt64())
$profileResult = [NativeQA]::Activate()
Write-Host ('TSF profile ActivateProfile result: 0x{0:X8}' -f $profileResult)
Pump 1800
Write-Host ('Current editor layout: 0x{0:X}' -f ([NativeQA]::GetKeyboardLayout(0)).ToInt64())
$ok = $false
try {
    $prefsPath = Join-Path $env:LOCALAPPDATA 'KoreanRomanIME'
    $null = New-Item -ItemType Directory -Path $prefsPath -Force
    $keysPath = Join-Path $prefsPath 'candidate-page-keys.txt'
    $originalKeys = if (Test-Path $keysPath) { [IO.File]::ReadAllBytes($keysPath) } else { $null }
    $null = Do-Commit 'ga' @() 'warmup'
    Pump 3500
    foreach ($word in @('ga','han','hak','geon')) {
        $base = Do-Commit $word @() 'first'
        # Explicitly bind PageDown for the positive control; it is not a default.
        [IO.File]::WriteAllText($keysPath, "v1 45 65537`n")
        Pump 850
        try { $page = Do-Commit $word @(34) 'PageDown control' }
        finally {
            if ($null -eq $originalKeys) { Remove-Item $keysPath -ErrorAction SilentlyContinue }
            else { [IO.File]::WriteAllBytes($keysPath, [byte[]]$originalKeys) }
        }
        Pump 850
        if ($base -notmatch '[\uAC00-\uD7A3\u3400-\u9FFF]' -or $page -eq $base -or $page -match '[0-9]') { continue }
        $equals = Do-Commit $word @(187) 'unshifted equals'
        $prev = Do-Commit $word @(187,189) 'unshifted equals then minus'
        $edge = Do-Commit $word @(189) 'unshifted minus at first page'
        Tap 27
        $edit.Clear()
        Tap 189 12; Tap 187 13
        $plain = $edit.Text
        Write-Host "PAGING outside composition: <$plain>"
        $ok = $equals -eq $page -and $prev -eq $base -and $edge -eq $base -and $plain -eq '-='
        break
    }
    [NativeQA]::Event(91, 0, $false)
    Tap 83
    [NativeQA]::Event(91, 0, $true)
    Pump 1800
    $node = [Windows.Automation.AutomationElement]::FocusedElement
    if ($null -eq $node) {
        Write-Host 'SEARCH UNVERIFIED: no focused UI element'
    } else {
        $name = (Get-Process -Id $node.Current.ProcessId -ErrorAction SilentlyContinue).ProcessName
        Write-Host ("SEARCH focus: process={0} control={1} foreground=<{2}>" -f $name,$node.Current.ControlType.ProgrammaticName,[NativeQA]::Title([NativeQA]::GetForegroundWindow()))
        if ($name -in @('SearchHost','SearchApp','SearchUI')) {
            Type-Roman 'han'
            Pump 1500
            Tap 49
            Pump 450
            $node = [Windows.Automation.AutomationElement]::FocusedElement
            $pattern = $null
            if ($node -and $node.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$pattern)) {
                $observed = $pattern.Current.Value
                Write-Host "SEARCH value: <$observed>"
                if ($observed -eq [string][char]0xD55C) { Write-Host 'SEARCH PASS: Hangul committed to Windows Search' }
                else { Write-Host 'SEARCH FAIL: no expected Hangul commit' }
            } else { Write-Host 'SEARCH UNVERIFIED: focused Search control has no readable ValuePattern' }
            Tap 27
        } else { Write-Host 'SEARCH UNVERIFIED: Windows Search did not receive focus' }
    }
} finally { $window.Close() }
if (!$ok) { throw 'PAGING did not pass: inspect the known-multipage control and real editor results above' }
Write-Host 'PAGING PASS: unshifted next/previous, first-page no-op, and ordinary punctuation outside composition'
