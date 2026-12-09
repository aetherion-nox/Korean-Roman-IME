param([Parameter(Mandatory)][ValidateSet('Notepad','Search')][string]$HostApp,[switch]$UseKoreanEngine,[switch]$VerifyClassicContinuation,[switch]$VerifyLegacyMouse)
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationFramework, UIAutomationClient, UIAutomationTypes, System.Drawing, System.Windows.Forms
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
    private delegate bool EnumProc(IntPtr hwnd, IntPtr arg);
    [DllImport("user32")] private static extern bool EnumWindows(EnumProc visit, IntPtr arg);
    [DllImport("user32", EntryPoint="GetWindowLongW")] private static extern int WindowStyle(IntPtr hwnd,int index);
    public static IntPtr VisibleCandidate(uint server) {
        IntPtr found = IntPtr.Zero;
        EnumWindows(delegate(IntPtr h, IntPtr arg) {
            uint owner = GetPid(h);
            if ((owner != server && owner != GetPid(GetForegroundWindow())) || !IsWindowVisible(h) ||
                (WindowStyle(h, -20) & 0x08080080) != 0x08080080) return true;
            Rect r;
            if (!GetWindowRect(h, out r) || r.Right - r.Left < 50 || r.Bottom - r.Top < 20 ||
                r.Right <= 0 || r.Bottom <= 0 || r.Left >= GetSystemMetrics(0) || r.Top >= GetSystemMetrics(1)) return true;
            found = h; return false;
        },IntPtr.Zero);
        return found;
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
    [DllImport("user32")] public static extern uint GetDpiForWindow(IntPtr window);
    [DllImport("user32")] public static extern int GetSystemMetrics(int which);
    [DllImport("user32")] public static extern bool SetProcessDPIAware();
    [DllImport("user32")] private static extern bool AttachThreadInput(uint a, uint b, bool attach);
    [DllImport("user32")] private static extern bool BringWindowToTop(IntPtr h);
    [DllImport("user32")] private static extern bool ShowWindow(IntPtr h, int command);
    [DllImport("kernel32")] private static extern uint GetCurrentThreadId();
    public static void Raise(IntPtr h) {
        uint ignored; uint remote = GetWindowThreadProcessId(GetForegroundWindow(), out ignored);
        uint own = GetCurrentThreadId();
        bool attached = remote != 0 && remote != own && AttachThreadInput(own, remote, true);
        try { ShowWindow(h, 9); BringWindowToTop(h); SetForegroundWindow(h); }
        finally { if (attached) AttachThreadInput(own, remote, false); }
    }
    public static int Activate() {
        Guid service = new Guid("A3F4CDED-B1E9-41EE-9CA6-7B4D0DE6CB0A");
        Guid profile = new Guid("3D02CAB6-2B8E-4781-BA20-1C9267529467");
        var mgr = (ITfProfilesQA)Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("33C53A50-F456-4884-B049-85FD643ECFED")));
        try { return mgr.ActivateProfile(1, 0x0804, ref service, ref profile, IntPtr.Zero, 0x30000005); }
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
    $handle = [NativeQA]::VisibleCandidate($server.Id)
    if ($handle -eq [IntPtr]::Zero -or ![NativeQA]::IsWindowVisible($handle)) { throw 'Native candidate window not visible' }
    $rect = New-Object 'NativeQA+Rect'
    if (![NativeQA]::GetWindowRect($handle,[ref]$rect)) { throw 'Candidate bounds unavailable' }
    Save-Rect $name $rect.Left $rect.Top ($rect.Right-$rect.Left) ($rect.Bottom-$rect.Top)
    (Get-FileHash (Join-Path $script:out $name)).Hash
}
function Click-LegacyPanel([switch]$RightmostTab,[switch]$RightClickFirstRow) {
    $handle = [NativeQA]::VisibleCandidate($server.Id)
    $rect = New-Object 'NativeQA+Rect'
    if ($handle -eq [IntPtr]::Zero -or ![NativeQA]::GetWindowRect($handle,[ref]$rect)) {
        throw 'Missing clickable candidate window'
    }
    $dpi = [NativeQA]::GetDpiForWindow($handle)
    if (!$dpi) { $dpi = 96 }
    $before = [NativeQA]::GetForegroundWindow()
    $x = if ($RightmostTab) { $rect.Right - 12 } else { $rect.Left + 42 }
    $y = $rect.Top + [int]($(if ($RightmostTab) { 51 } else { 16 }) * $dpi / 96)
    if (![NativeQA]::SetCursorPos($x, $y)) { throw 'Could not position mouse over candidate window' }
    if ($RightClickFirstRow) {
        [NativeQA]::mouse_event(8,0,0,0,[UIntPtr]::Zero)
        [NativeQA]::mouse_event(16,0,0,0,[UIntPtr]::Zero)
    } else {
        [NativeQA]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
        [NativeQA]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
    }
    Pump 525
    if ([NativeQA]::GetForegroundWindow() -ne $before) { throw 'Candidate interaction stole keyboard focus' }
}
$server = Get-Process -Name WeaselServer -ErrorAction Stop | Select-Object -First 1
$script:out = (Resolve-Path 'out/screens').Path
$null = [NativeQA]::SetProcessDPIAware()

$profile = '0804:{A3F4CDED-B1E9-41EE-9CA6-7B4D0DE6CB0A}{3D02CAB6-2B8E-4781-BA20-1C9267529467}'
$enabled = [NativeQA]::InstallLayoutOrTip($profile,0)
Write-Host "Windows API enabled stock Weasel for test user: $enabled"
function Focused-Editor {
    $element = [Windows.Automation.AutomationElement]::FocusedElement
    $name = (Get-Process -Id $element.Current.ProcessId -ErrorAction SilentlyContinue).ProcessName
    if ($name -notin $script:allowed) { throw "Expected $script:HostApp input focus, found $name" }
    return $element
}
function Read-Editor {
    $element = Focused-Editor
    $pattern = $null
    if ($element.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$pattern)) {
        return $pattern.Current.Value
    }
    if ($element.TryGetCurrentPattern([Windows.Automation.TextPattern]::Pattern,[ref]$pattern)) {
        return $pattern.DocumentRange.GetText(256).TrimEnd([char]13,[char]10)
    }
    throw "$script:HostApp focused editor has no readable text pattern"
}
$notepad = $null
try {
    $null = [NativeQA]::LoadKeyboardLayout('00000804',1)
    Write-Host ('Enable Weasel profile result: 0x{0:X8}' -f [NativeQA]::Activate())
    if ($HostApp -eq 'Notepad') {
        $script:allowed = @('Notepad')
        $inputFile = Join-Path $env:RUNNER_TEMP ('weasel-synthetic-' + [Guid]::NewGuid().ToString('N') + '.txt')
        New-Item -ItemType File $inputFile | Out-Null
        $np = Start-Process notepad.exe -ArgumentList ('"' + $inputFile + '"') -PassThru
        foreach ($i in 1..30) {
            $notepad = Get-Process Notepad -ErrorAction SilentlyContinue | Where-Object {
                $_.MainWindowTitle -like ('*' + [IO.Path]::GetFileNameWithoutExtension($inputFile) + '*') -and $_.MainWindowHandle -ne [IntPtr]::Zero
            } | Select-Object -First 1
            if ($notepad) { break }
            Pump 300
        }
        if (!$notepad) { throw 'Could not open synthetic text file in Notepad' }
        $focused = $false
        foreach ($i in 1..5) {
            [NativeQA]::Raise($notepad.MainWindowHandle)
            $rect = New-Object 'NativeQA+Rect'
            if ([NativeQA]::GetWindowRect($notepad.MainWindowHandle,[ref]$rect)) {
                $null = [NativeQA]::SetCursorPos($rect.Left + 135, $rect.Top + 120)
                [NativeQA]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
                [NativeQA]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
            }
            Pump 500
            try { $null = Focused-Editor; $focused = $true; break } catch {}
        }
        if (!$focused) { throw 'Notepad editor did not get focus' }
    } else {
        $script:allowed = @('SearchHost','SearchApp','SearchUI')
        $opened = $false
        foreach ($i in 1..4) {
            [NativeQA]::Event(91,0,$false)
            Tap 83
            [NativeQA]::Event(91,0,$true)
            Pump 1800
            try { $null = Focused-Editor; $opened = $true; break } catch {}
        }
        if (!$opened) { throw 'Windows Search did not expose its focused text field' }
    }
    Pump 700
    $editor = Focused-Editor
    Write-Host "Focused $HostApp control: $($editor.Current.ClassName)"
    $expected = if ($UseKoreanEngine) { ([string][char]0xD55C) + [char]0xAD84 } else { ([string][char]0x97D3) + [char]0x570B }
    $pass = $false
    foreach ($attempt in 0..3) {
        $null = Focused-Editor
        # Reset old composition, then clear the synthetic editor.
        if ($attempt -gt 0) {
            if ($HostApp -eq 'Search') {
                Tap 27
                [NativeQA]::Event(91,0,$false)
                Tap 83
                [NativeQA]::Event(91,0,$true)
                Pump 800
            } else { Tap 27 }
            [NativeQA]::Event(17,0,$false)
            Tap 65
            [NativeQA]::Event(17,0,$true)
            Tap 8
        }
        Type-Roman 'hanguk'
        Pump 1150
        $visible = [NativeQA]::VisibleCandidate($server.Id) -ne [IntPtr]::Zero
        $preedit = Read-Editor
        Save-Desktop "Weasel-$HostApp-trial-$attempt-before.png"
        Tap 50
        Pump 575
        if ($HostApp -eq 'Notepad') {
            $null = Focused-Editor
            # UIA on classic Notepad can return an empty value after TSF commit.
            # Save only this synthetic test file and require the exact on-disk text.
            [NativeQA]::Event(17,0,$false)
            Tap 83
            [NativeQA]::Event(17,0,$true)
            Pump 500
            $commit = [IO.File]::ReadAllText($inputFile)
            if (!$commit) {
                # Capture only data from the newly created synthetic editor,
                # on this disposable CI VM. Never use a real user's clipboard.
                $null = Focused-Editor
                [Windows.Forms.Clipboard]::Clear()
                [NativeQA]::Event(17,0,$false)
                try { Tap 65; Tap 67 } finally { [NativeQA]::Event(17,0,$true) }
                Pump 350
                $commit = [Windows.Forms.Clipboard]::GetText()
                [Windows.Forms.Clipboard]::Clear()
                Tap 39
            }
        } else {
            $commit = Read-Editor
        }
        Write-Host "$HostApp trial $attempt native panel=$visible; preedit=<$preedit>; second candidate=<$commit>"
        if ($commit -eq $expected) {
            Save-Desktop "Weasel-$HostApp-trial-$attempt-after.png"
            $pass = $true
            if (!$visible -and $HostApp -eq 'Notepad') { throw 'Exact candidate selected but no visible panel found' }
            if (!$visible) { Write-Host 'Search selection worked; visually check screenshot for system-drawn candidate panel.' }
            break
        }
        Switch-Layout
    }
    if (!$pass) { throw "Second candidate did not commit correctly in $HostApp" }
    if ($HostApp -eq 'Notepad' -and $VerifyClassicContinuation) {
        Type-Roman 'hanguk'
        Pump 850
        if ([NativeQA]::VisibleCandidate($server.Id) -eq [IntPtr]::Zero) {
            throw 'The candidate panel did not reopen after committing the first word'
        }
        Tap 27
        Pump 300
        if ([NativeQA]::VisibleCandidate($server.Id) -ne [IntPtr]::Zero) {
            throw 'Escape did not close the candidate panel'
        }
        Type-Roman 'hanguk'
        Pump 850
        if ([NativeQA]::VisibleCandidate($server.Id) -eq [IntPtr]::Zero) {
            throw 'The candidate panel did not reopen after cancellation'
        }
        Tap 50
        Pump 575
        $null = Focused-Editor
        [NativeQA]::Event(17,0,$false)
        try { Tap 83 } finally { [NativeQA]::Event(17,0,$true) }
        Pump 500
        $actual = [IO.File]::ReadAllText($inputFile)
        if ($actual -cne ($expected + $expected)) {
            throw "Notepad committed unwanted text during cancellation or lost the second choice: <$actual>"
        }
        Write-Host "Notepad cancellation preserved text; a second choice appended exactly <$actual>."
        Save-Desktop 'Weasel-Notepad-continuation.png'
        # Exercise stable letter mode through the installed TIP, not a broker-only test.
        Tap 117 0x40
        Type-Roman 'ga'
        Pump 850
        if ([NativeQA]::VisibleCandidate($server.Id) -eq [IntPtr]::Zero) {
            throw 'Standalone-letter candidate panel did not appear after F6'
        }
        Save-Desktop 'Weasel-Notepad-jamo-visible.png'
        Tap 49
        Pump 575
        $null = Focused-Editor
        [NativeQA]::Event(17,0,$false)
        try { Tap 83 } finally { [NativeQA]::Event(17,0,$true) }
        Pump 500
        $letters = [string][char]0x3131 + [string][char]0x314F # ㄱㅏ, not 가 (one syllable).
        $jamoText = [IO.File]::ReadAllText($inputFile)
        if ($jamoText -cne ($actual + $letters)) {
            throw "Standalone-letter candidate did not commit exact separate letters: <$jamoText>"
        }
        # Same list's second row must preserve original Latin input.
        Type-Roman 'ga'
        Pump 850
        Tap 50
        Pump 575
        $null = Focused-Editor
        [NativeQA]::Event(17,0,$false)
        try { Tap 83 } finally { [NativeQA]::Event(17,0,$true) }
        Pump 500
        $secondRow = [IO.File]::ReadAllText($inputFile)
        if ($secondRow -cne ($jamoText + 'ga')) {
            throw "Standalone-letter second candidate did not commit original Roman input: <$secondRow>"
        }
        Tap 117 0x40
        Type-Roman 'hanguk'
        Pump 850
        Tap 50
        Pump 575
        $null = Focused-Editor
        [NativeQA]::Event(17,0,$false)
        try { Tap 83 } finally { [NativeQA]::Event(17,0,$true) }
        Pump 500
        if ([IO.File]::ReadAllText($inputFile) -cne ($secondRow + $expected)) {
            throw 'Leaving standalone-letter mode did not restore normal Korean candidates'
        }
        Write-Host 'Notepad standalone-letter panel displayed and both numbered candidates committed exactly.'
        Save-Desktop 'Weasel-Notepad-jamo-committed.png'
        Clear-Field
        Type-Roman 'hada'
        Pump 850
        $basePanel = Save-Panel 'Weasel-Notepad-forms-before.png'
        Tap 32
        Pump 600
        $initialTab = Save-Panel 'Weasel-Notepad-forms-open.png'
        if ($initialTab -eq $basePanel) { throw 'Space did not open a distinct conjugation pane' }
        Tap 39
        Pump 400
        $nextTab = Save-Panel 'Weasel-Notepad-forms-next.png'
        if ($nextTab -eq $initialTab) { throw 'Right arrow did not change the conjugation tab' }
        Tap 37
        Pump 400
        $restoredTab = Save-Panel 'Weasel-Notepad-forms-restored.png'
        if ($restoredTab -ne $initialTab) { throw 'Returning to the first tab changed its rendered rows' }
        if ($VerifyLegacyMouse) {
            # Use actual mouse input and compare to the same rows selected via
            # the already tested keyboard path, without assuming a tab count.
            foreach ($unused in 1..12) { Tap 39 }
            $lastByKeyboard = Save-Panel 'Weasel-Notepad-forms-last-keyboard.png'
            Tap 37
            $previousByKeyboard = Save-Panel 'Weasel-Notepad-forms-prev-keyboard.png'
            if ($lastByKeyboard -eq $previousByKeyboard) { throw 'No distinct last category to click' }
            Click-LegacyPanel -RightmostTab
            $lastByMouse = Save-Panel 'Weasel-Notepad-forms-last-mouse.png'
            if ($lastByMouse -ne $lastByKeyboard) { throw 'Click did not select the rightmost conjugation tab' }
            Tap 27
            Pump 425
            Click-LegacyPanel -RightClickFirstRow
            $openedByMouse = Save-Panel 'Weasel-Notepad-forms-right-click.png'
            if ($openedByMouse -ne $initialTab) { throw 'Right-click did not open the candidate action panel' }
            Write-Host 'Real left-click selected the intended tab; right-click opened forms without moving focus.'
        }
        Tap 27
        Pump 450
        Save-Panel 'Weasel-Notepad-forms-escaped.png' | Out-Null
        Tap 32
        Pump 450
        Tap 39
        Tap 50
        Pump 575
        $null = Focused-Editor
        [NativeQA]::Event(17,0,$false)
        try { Tap 83 } finally { [NativeQA]::Event(17,0,$true) }
        Pump 500
        $form = [string][char]0xd569 + [string][char]0xb2c8 + [string][char]0xb2e4
        if ([IO.File]::ReadAllText($inputFile) -cne $form) {
            throw 'Second conjugation form in the adjacent style did not commit the original 합니다 form'
        }
        Write-Host 'Installed conjugation UI opened; Left/Right rendered different tabs, restored rows, and selected the exact second form.'
    }
} catch {
    Save-Desktop "Weasel-$HostApp-error.png"
    throw
} finally { if ($HostApp -eq 'Search') { Tap 27 } }
