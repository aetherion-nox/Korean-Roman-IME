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
    [DllImport("user32")] public static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr hwnd, StringBuilder buffer, int count);
    [DllImport("user32", CharSet=CharSet.Unicode)] public static extern IntPtr FindWindow(string cls, string title);
    [DllImport("user32")] public static extern uint GetSysColor(int index);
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

function Save-Search([string]$file) {
    $bitmap = [System.Drawing.Bitmap]::new([int][System.Windows.SystemParameters]::PrimaryScreenWidth, [int][System.Windows.SystemParameters]::PrimaryScreenHeight)
    $g = [System.Drawing.Graphics]::FromImage($bitmap)
    try {
        $g.CopyFromScreen(0,0,0,0,$bitmap.Size)
        $bitmap.Save((Join-Path (Resolve-Path 'out/screens').Path $file), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $g.Dispose(); $bitmap.Dispose() }
}
$enabled = [NativeQA]::InstallLayoutOrTip('0412:{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}{171D3698-0EB7-4A4E-BD62-CA665106AC94}', 0)
Write-Host "Windows API enabled custom TIP for this test user: $enabled"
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
try {
    $null = Do-Commit 'han' @() 'editor control'
    [NativeQA]::Event(91, 0, $false)
    Tap 83
    [NativeQA]::Event(91, 0, $true)
    Pump 1900
    for ($i = 0; $i -lt 4; $i++) {
        $node = [Windows.Automation.AutomationElement]::FocusedElement
        if (!$node) { Write-Host 'SEARCH UNVERIFIED: no focused element'; break }
        $process = (Get-Process -Id $node.Current.ProcessId -ErrorAction SilentlyContinue).ProcessName
        if ($process -notin @('SearchHost','SearchApp','SearchUI')) {
            Write-Host "SEARCH UNVERIFIED: focus was $process"
            break
        }
        [NativeQA]::Event(17, 0, $false)
        Tap 65
        [NativeQA]::Event(17, 0, $true)
        Tap 8
        Type-Roman 'han'
        Pump 1450
        $candidate = [NativeQA]::FindWindow('KoreanRomanIME.Candidates.cffd653c', $null)
        $candidateVisible = [NativeQA]::IsWindowVisible($candidate)
        Write-Host "SEARCH trial ${i}: native candidate visible=$candidateVisible"
        Save-Search "Search-trial-$i.png"
        Tap 50
        Pump 425
        $node = [Windows.Automation.AutomationElement]::FocusedElement
        $pattern = $null
        if ($node -and $node.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$pattern)) {
            $observed = $pattern.Current.Value
            Write-Host ("SEARCH layout trial {0}: value=<{1}>" -f $i,$observed)
            if ($observed -eq 'han') {
                Save-Search "Search-trial-$i-after.png"
                [ordered]@{ trial=$i; value=$observed; highlight=[NativeQA]::GetSysColor(13) } |
                    ConvertTo-Json | Set-Content 'out/screens/search-result.json' -Encoding UTF8
                Write-Host 'SEARCH PASS: second candidate (raw roman input) committed to Windows Search'
                break
            }
        } else {
            Write-Host 'SEARCH UNVERIFIED: focused Search control has no readable ValuePattern'
            break
        }
        if ($i -eq 3) {
            Write-Host 'SEARCH FAIL: no expected Hangul commit across keyboard switcher attempts'
            break
        }
        [NativeQA]::Event(91, 0, $false)
        Tap 32
        Pump 500
        try {
            $byName = [Windows.Automation.PropertyCondition]::new(
                [Windows.Automation.AutomationElement]::NameProperty, 'Korean Roman IME')
            $item = [Windows.Automation.AutomationElement]::RootElement.FindFirst(
                [Windows.Automation.TreeScope]::Descendants, $byName)
            $itemProcess = if ($item) { (Get-Process -Id $item.Current.ProcessId -ErrorAction SilentlyContinue).ProcessName } else { 'none' }
            Write-Host ("SEARCH switcher trial {0}: exact Korean Roman IME label found={1} process={2}" -f $i, ($null -ne $item), $itemProcess)
        } finally {
            [NativeQA]::Event(91, 0, $true)
        }
        Pump 650
    }
    Tap 27
} finally { $window.Close() }
