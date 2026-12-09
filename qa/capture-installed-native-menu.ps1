param([switch]$DisplayHost)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationFramework, UIAutomationClient, UIAutomationTypes, System.Drawing
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Text;
[ComImport, Guid("71C6E74C-0F28-11D8-A82A-00065B84435C"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IQAProfiles {
    [PreserveSig] int ActivateProfile(uint type, ushort lang, ref Guid service, ref Guid profile, IntPtr layout, uint flags);
}
public static class UI {
    [DllImport("user32")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32")] public static extern bool SetForegroundWindow(IntPtr hwnd);
    [DllImport("user32")] public static extern bool SetProcessDPIAware();
    [DllImport("user32")] public static extern bool SetCursorPos(int x,int y);
    [DllImport("user32")] public static extern void mouse_event(uint f,uint dx,uint dy,uint data,UIntPtr extra);
    [DllImport("user32")] public static extern void keybd_event(byte key,byte scan,uint flags,UIntPtr extra);
    [DllImport("user32")] public static extern int GetSystemMetrics(int i);
    [DllImport("user32",CharSet=CharSet.Unicode)] public static extern IntPtr FindWindow(string cls,string title);
    [DllImport("user32",CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr hwnd,StringBuilder text,int len);
    [DllImport("user32")] public static extern bool GetWindowRect(IntPtr h,out Rect r);
    [DllImport("user32",CharSet=CharSet.Unicode)] public static extern IntPtr LoadKeyboardLayout(string id,uint flags);
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left,Top,Right,Bottom; }
    [DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
    [DllImport("input.dll",EntryPoint="InstallLayoutOrTip",ExactSpelling=true,CharSet=CharSet.Unicode)]
    public static extern bool InstallLayoutOrTip(string id,uint flags);
    public static IntPtr Tray() { return FindWindow("Shell_TrayWnd",null); }
    public static string Title(IntPtr hwnd) { var s=new StringBuilder(512); GetWindowText(hwnd,s,s.Capacity); return s.ToString(); }
    public static int Activate() {
      var service=new Guid("F0303CA7-DA96-4EB2-AAE9-9AAD5B668009");
      var profile=new Guid("171D3698-0EB7-4A4E-BD62-CA665106AC94");
      var mgr=(IQAProfiles)Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("33C53A50-F456-4884-B049-85FD643ECFED")));
      try { return mgr.ActivateProfile(1,0x0412,ref service,ref profile,IntPtr.Zero,0x30000005); }
      finally { Marshal.ReleaseComObject(mgr); }
    }
}
'@
$null = [UI]::SetProcessDPIAware()
$hostTitle = 'Korean Roman IME - native menu capture (synthetic)'
if ($DisplayHost) {
    $null = [UI]::InstallLayoutOrTip('0412:{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}{171D3698-0EB7-4A4E-BD62-CA665106AC94}', 0)
    $w = New-Object Windows.Window
    $w.Title = $hostTitle
    $w.WindowState = 'Maximized'
    $edit = New-Object Windows.Controls.TextBox
    $edit.Text = 'Windows 1.2.0-based QA build. Native IME context menu.'
    $edit.Margin = 28
    $edit.FontSize = 22
    $w.Content = $edit
    $w.Add_ContentRendered({
        $h = (New-Object Windows.Interop.WindowInteropHelper $w).Handle
        $null = $w.Activate()
        $null = [UI]::SetForegroundWindow($h)
        $null = $edit.Focus()
        $null = [UI]::LoadKeyboardLayout('00000412',1)
        $hr = [UI]::Activate()
        if ($hr -ne 0) { throw ('ActivateProfile returned 0x{0:X8}' -f $hr) }
        Set-Content out/menu-capture/host-ready.txt $h.ToInt64()
    })
    $null = $w.ShowDialog()
    exit
}
function Screenshot([string]$name) {
    $bmp = [Drawing.Bitmap]::new([UI]::GetSystemMetrics(0),[UI]::GetSystemMetrics(1))
    $g = [Drawing.Graphics]::FromImage($bmp)
    try { $g.CopyFromScreen(0,0,0,0,$bmp.Size); $bmp.Save((Join-Path (Resolve-Path out/menu-capture).Path $name),[Drawing.Imaging.ImageFormat]::Png) }
    finally { $g.Dispose(); $bmp.Dispose() }
}
function MenuItems {
    $c = [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::ControlTypeProperty,[Windows.Automation.ControlType]::MenuItem)
    $list = [Windows.Automation.AutomationElement]::RootElement.FindAll([Windows.Automation.TreeScope]::Descendants,$c)
    foreach ($item in $list) {
        try {
            $data = $item.Current
            if (!$data.IsOffscreen -and !$data.BoundingRectangle.IsEmpty -and $data.Name) { $item }
        } catch [Windows.Automation.ElementNotAvailableException] {}
    }
}
function Mouse([int]$x,[int]$y,[switch]$Right) {
    if (![UI]::SetCursorPos($x,$y)) { throw 'Could not place cursor on native control' }
    Start-Sleep -Milliseconds 170
    if ($Right) {
        [UI]::mouse_event(8,0,0,0,[UIntPtr]::Zero)
        [UI]::mouse_event(16,0,0,0,[UIntPtr]::Zero)
    } else {
        [UI]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
        [UI]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
    }
}
New-Item -ItemType Directory -Force out/menu-capture | Out-Null
$child = Start-Process powershell.exe -ArgumentList "-NoProfile -STA -ExecutionPolicy Bypass -File ""$PSCommandPath"" -DisplayHost" -WindowStyle Hidden -RedirectStandardOutput out/menu-capture/host-stdout.txt -RedirectStandardError out/menu-capture/host-stderr.txt -PassThru
try {
    $h = [IntPtr]::Zero
    for ($i=0;$i -lt 60;$i++) {
        if (Test-Path out/menu-capture/host-ready.txt) {
            $value = (Get-Content -Raw out/menu-capture/host-ready.txt).Trim()
            if ($value -match '^\d+
        Start-Sleep -Milliseconds 250
    }
    if ($h -eq [IntPtr]::Zero -or !(Test-Path out/menu-capture/host-ready.txt)) { throw 'Original Korean profile activation was not verified' }
    $null = [UI]::SetForegroundWindow($h)
    Start-Sleep -Milliseconds 550
    if ([UI]::GetForegroundWindow() -ne $h) { throw 'WPF synthetic host not foreground' }

    $tray = [UI]::Tray()
    $trayRect = New-Object 'UI+Rect'
    if ($tray -eq [IntPtr]::Zero -or ![UI]::GetWindowRect($tray,[ref]$trayRect)) { throw 'No real Windows taskbar' }
    $x = $trayRect.Right - 164
    $y = [int](($trayRect.Top + $trayRect.Bottom)/2)
    $location = 'previous verified mode-indicator taskbar position'
    try {
        $shell = [Windows.Automation.AutomationElement]::FromHandle($tray)
        $all = $shell.FindAll([Windows.Automation.TreeScope]::Descendants,[Windows.Automation.Condition]::TrueCondition)
        $found = @($all | Where-Object { $_.Current.Name -match '^Korean Roman IME$' -and !$_.Current.IsOffscreen -and !$_.Current.BoundingRectangle.IsEmpty })
        if ($found.Count -eq 1) {
            $b=$found[0].Current.BoundingRectangle
            # Adjacent product selector is not the actual Hangul mode glyph.
            if ($b.Left -le $x -and $b.Right -ge $x) { $y=[int](($b.Top+$b.Bottom)/2); $location='UIA-confirmed Korean Roman IME taskbar control' }
        }
    } catch {}
    Write-Host "Physical right-click at ($x,$y), $location"
    Mouse -x $x -y $y -Right
    Start-Sleep -Milliseconds 750
    Screenshot '01-right-click-as-observed.png'
    $items = @(MenuItems)
    $names = @($items | ForEach-Object { $_.Current.Name })
    $settings = @($items | Where-Object { ($_.Current.Name -replace '&','') -match '^(Settings|Open Settings)(\s*\.{3}|\s*…)?$' })
    $mode = @($items | Where-Object { ($_.Current.Name -replace '&','') -match '(Toggle|Switch).*(English|Korean)' })
    Set-Content out/menu-capture/menu-observed.json -Encoding UTF8 -Value (([ordered]@{ x=$x; y=$y; location=$location; items=$names; exactPreviewMenu=($settings.Count -eq 1 -and $mode.Count -ge 1) }) | ConvertTo-Json)
    if ($settings.Count -ne 1 -or $mode.Count -lt 1) {
        throw ('Right-click did not expose the verified IME-owned Settings and mode items. Visible menu items: ' + ($names -join ' | '))
    }
    Copy-Item out/menu-capture/01-right-click-as-observed.png out/menu-capture/01-verified-native-ime-menu.png
    $b = $settings[0].Current.BoundingRectangle
    Mouse -x ([int](($b.Left+$b.Right)/2)) -y ([int](($b.Top+$b.Bottom)/2))
    for ($i=0;$i -lt 90;$i++) {
        $front = [UI]::GetForegroundWindow()
        $element = [Windows.Automation.AutomationElement]::FromHandle($front)
        $title = [UI]::Title($front)
        if ($element -and $title -match '(?i)Korean Roman IME.*Settings|韓語羅馬字輸入法設置|韩语罗马字输入法设置|한국어 로마자 입력기|韓国語ローマ字') {
            $proc=Get-Process -Id $element.Current.ProcessId
            if ($proc.ProcessName -match '^javaw?$' -and $proc.Path -like "$env:QA_PAYLOAD\*") {
                Screenshot '02-settings-opened-by-native-menu.png'
                Set-Content out/menu-capture/settings-observed.json -Encoding UTF8 -Value (([ordered]@{title=$title; process=$proc.ProcessName; installedPayloadMatch=$true; clicked=$settings.Count }) | ConvertTo-Json)
                Write-Host "Settings opened from the same menu: $title ($($proc.ProcessName))"
                exit 0
            }
        }
        Start-Sleep -Milliseconds 300
    }
    Screenshot '02-settings-click-unverified.png'
    throw 'The clicked Settings item did not open a verified Settings window belonging to the pinned payload'
} finally {
    Stop-Process -Id $child.Id -ErrorAction SilentlyContinue
}) { $h = [IntPtr]::new([long]$value); break }
        }
        if ($child.HasExited) { throw "WPF fixture exited: $($child.ExitCode)" }
        Start-Sleep -Milliseconds 250
    }
    if ($h -eq [IntPtr]::Zero -or !(Test-Path out/menu-capture/host-ready.txt)) { throw 'Original Korean profile activation was not verified' }
    $null = [UI]::SetForegroundWindow($h)
    Start-Sleep -Milliseconds 550
    if ([UI]::GetForegroundWindow() -ne $h) { throw 'WPF synthetic host not foreground' }

    $tray = [UI]::FindWindow('Shell_TrayWnd',$null)
    $trayRect = New-Object 'UI+Rect'
    if ($tray -eq [IntPtr]::Zero -or ![UI]::GetWindowRect($tray,[ref]$trayRect)) { throw 'No real Windows taskbar' }
    $x = $trayRect.Right - 164
    $y = [int](($trayRect.Top + $trayRect.Bottom)/2)
    $location = 'previous verified mode-indicator taskbar position'
    try {
        $shell = [Windows.Automation.AutomationElement]::FromHandle($tray)
        $all = $shell.FindAll([Windows.Automation.TreeScope]::Descendants,[Windows.Automation.Condition]::TrueCondition)
        $found = @($all | Where-Object { $_.Current.Name -match '^Korean Roman IME$' -and !$_.Current.IsOffscreen -and !$_.Current.BoundingRectangle.IsEmpty })
        if ($found.Count -eq 1) {
            $b=$found[0].Current.BoundingRectangle
            # Adjacent product selector is not the actual Hangul mode glyph.
            if ($b.Left -le $x -and $b.Right -ge $x) { $y=[int](($b.Top+$b.Bottom)/2); $location='UIA-confirmed Korean Roman IME taskbar control' }
        }
    } catch {}
    Write-Host "Physical right-click at ($x,$y), $location"
    Mouse -x $x -y $y -Right
    Start-Sleep -Milliseconds 750
    Screenshot '01-right-click-as-observed.png'
    $items = @(MenuItems)
    $names = @($items | ForEach-Object { $_.Current.Name })
    $settings = @($items | Where-Object { ($_.Current.Name -replace '&','') -match '^(Settings|Open Settings)(\s*\.{3}|\s*…)?$' })
    $mode = @($items | Where-Object { ($_.Current.Name -replace '&','') -match '(Toggle|Switch).*(English|Korean)' })
    Set-Content out/menu-capture/menu-observed.json -Encoding UTF8 -Value (([ordered]@{ x=$x; y=$y; location=$location; items=$names; exactPreviewMenu=($settings.Count -eq 1 -and $mode.Count -ge 1) }) | ConvertTo-Json)
    if ($settings.Count -ne 1 -or $mode.Count -lt 1) {
        throw ('Right-click did not expose the verified IME-owned Settings and mode items. Visible menu items: ' + ($names -join ' | '))
    }
    Copy-Item out/menu-capture/01-right-click-as-observed.png out/menu-capture/01-verified-native-ime-menu.png
    $b = $settings[0].Current.BoundingRectangle
    Mouse -x ([int](($b.Left+$b.Right)/2)) -y ([int](($b.Top+$b.Bottom)/2))
    for ($i=0;$i -lt 90;$i++) {
        $front = [UI]::GetForegroundWindow()
        $element = [Windows.Automation.AutomationElement]::FromHandle($front)
        $title = [UI]::Title($front)
        if ($element -and $title -match '(?i)Korean Roman IME.*Settings|韓語羅馬字輸入法設置|韩语罗马字输入法设置|한국어 로마자 입력기|韓国語ローマ字') {
            $proc=Get-Process -Id $element.Current.ProcessId
            if ($proc.ProcessName -match '^javaw?$' -and $proc.Path -like "$env:QA_PAYLOAD\*") {
                Screenshot '02-settings-opened-by-native-menu.png'
                Set-Content out/menu-capture/settings-observed.json -Encoding UTF8 -Value (([ordered]@{title=$title; process=$proc.ProcessName; installedPayloadMatch=$true; clicked=$settings.Count }) | ConvertTo-Json)
                Write-Host "Settings opened from the same menu: $title ($($proc.ProcessName))"
                exit 0
            }
        }
        Start-Sleep -Milliseconds 300
    }
    Screenshot '02-settings-click-unverified.png'
    throw 'The clicked Settings item did not open a verified Settings window belonging to the pinned payload'
} finally {
    Stop-Process -Id $child.Id -ErrorAction SilentlyContinue
}