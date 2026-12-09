param([ValidateSet('chrome','search','explorer')][string]$Surface)
$ErrorActionPreference='Stop'
[Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
Add-Type -AssemblyName PresentationCore,PresentationFramework,UIAutomationClient,UIAutomationTypes,System.Drawing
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
    delegate bool EnumCallback(IntPtr window,IntPtr arg);
    [DllImport("user32")] static extern bool EnumWindows(EnumCallback callback,IntPtr data);
    [DllImport("user32")] static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32")] public static extern uint GetWindowThreadProcessId(IntPtr window,out uint id);
    [DllImport("user32",CharSet=CharSet.Unicode)] static extern int GetClassName(IntPtr hwnd,StringBuilder name,int len);
    [StructLayout(LayoutKind.Sequential)]
    struct MenuBarInfo {
        public int size;
        public Rect rect;
        public IntPtr menu, popupWindow;
        public uint focusFlags;
    }
    [DllImport("user32")] static extern bool GetMenuBarInfo(IntPtr hwnd,int idObject,int idItem,ref MenuBarInfo info);
    [DllImport("user32")] public static extern int GetMenuItemCount(IntPtr menu);
    [DllImport("user32",CharSet=CharSet.Unicode)] static extern int GetMenuString(IntPtr menu,uint item,StringBuilder text,int count,uint flags);
    [DllImport("user32")] static extern bool GetMenuItemRect(IntPtr hwnd,IntPtr menu,uint item,out Rect rect);
    public static string ClassName(IntPtr hwnd) { var name=new StringBuilder(128); GetClassName(hwnd,name,name.Capacity); return name.ToString(); }
    public static IntPtr PopupMenu(IntPtr hwnd) {
        var info = new MenuBarInfo { size = Marshal.SizeOf(typeof(MenuBarInfo)) };
        return GetMenuBarInfo(hwnd,-4,0,ref info) ? info.menu : IntPtr.Zero;
    }
    public static string FirstMenuText(IntPtr menu) {
        var s = new StringBuilder(128); GetMenuString(menu, 0, s, s.Capacity, 0x400); return s.ToString();
    }
    public static bool FirstMenuRect(IntPtr window,IntPtr menu,out Rect r) {
        return GetMenuItemRect(window,menu,0,out r) || GetMenuItemRect(IntPtr.Zero,menu,0,out r);
    }
    [DllImport("user32", CharSet=CharSet.Unicode)] static extern IntPtr FindWindowEx(IntPtr parent,IntPtr after,string cls,string title);
    [DllImport("user32")] public static extern IntPtr GetKeyboardLayout(uint thread);
    public static IntPtr Candidate() {
        IntPtr h = IntPtr.Zero;
        while ((h=FindWindowEx(IntPtr.Zero,h,"KoreanRomanIME.Candidates.cffd653c","Korean Roman IME")) != IntPtr.Zero)
            if (IsWindowVisible(h)) return h;
        return IntPtr.Zero;
    }
    public static long Layout(IntPtr hwnd) { uint p; var t=GetWindowThreadProcessId(hwnd,out p); return GetKeyboardLayout(t).ToInt64(); }
    public static uint WindowPid(IntPtr window) { uint id; GetWindowThreadProcessId(window,out id); return id; }
    public static IntPtr[] VisibleWindows() {
       var windows = new System.Collections.Generic.List<IntPtr>();
       EnumWindows(delegate(IntPtr h,IntPtr unused) { if (IsWindowVisible(h)) windows.Add(h); return true; }, IntPtr.Zero);
       return windows.ToArray();
    }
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

$root=(New-Item -ItemType Directory -Force "out/proof/$Surface").FullName
$expected=[string][char]0xd55c + [string][char]0xad84
$proof=[ordered]@{surface=$Surface; selection='hanguk then 2'; focus=$false; candidateHwnd=$false; commit=$false; escape='not attempted'}
$null=[UI]::SetProcessDPIAware()
function Event([byte]$key,[byte]$scan,[bool]$up) {
    $flags=if($up){2}else{0}
    if($key -eq 0x5b){$flags=$flags -bor 1}
    [UI]::keybd_event($key,$scan,$flags,[UIntPtr]::Zero)
}
function Tap([byte]$key,[byte]$scan=0) {
    Event $key $scan $false
    Start-Sleep -Milliseconds 55
    Event $key $scan $true
    Start-Sleep -Milliseconds 130
}
function Chord([byte]$modifier,[byte]$scan,[byte]$key,[byte]$keyScan) {
    Event $modifier $scan $false
    try { Start-Sleep -Milliseconds 110; Tap $key $keyScan } finally { Event $modifier $scan $true }
    Start-Sleep -Milliseconds 250
}
function TypeRoman {
    foreach($letter in 'HANGUK'.ToCharArray()) { Tap ([byte]$letter) }
    Start-Sleep -Milliseconds 1250
}
function Capture([string]$name,[IntPtr]$panel=[IntPtr]::Zero) {
    $x=0;$y=0;$w=[UI]::GetSystemMetrics(0);$h=[UI]::GetSystemMetrics(1)
    if($panel -ne [IntPtr]::Zero){
       $r=New-Object 'UI+Rect'
       if(![UI]::GetWindowRect($panel,[ref]$r)){return}
       $x=$r.Left;$y=$r.Top;$w=$r.Right-$x;$h=$r.Bottom-$y
       if($w -lt 1 -or $h -lt 1 -or $x -lt 0 -or $y -lt 0){return}
    }
    $b=[Drawing.Bitmap]::new($w,$h)
    $g=[Drawing.Graphics]::FromImage($b)
    try{$g.CopyFromScreen($x,$y,0,0,$b.Size);$b.Save((Join-Path $root $name),[Drawing.Imaging.ImageFormat]::Png)}
    finally{$g.Dispose();$b.Dispose()}
}
function State {
    $win=[UI]::GetForegroundWindow()
    $proc=Get-Process -Id ([UI]::WindowPid($win)) -ErrorAction SilentlyContinue
    $el=[Windows.Automation.AutomationElement]::FocusedElement
    $c=if($el){$el.Current}else{$null}
    [PSCustomObject]@{process=$proc.ProcessName;title=[UI]::Title($win);layout=([UI]::Layout($win)-band 0xffff);element=$el;name=$c.Name;id=$c.AutomationId;control=$c.ControlType.ProgrammaticName}
}
function Value($s) {
    try { $p=$s.element.GetCurrentPattern([Windows.Automation.ValuePattern]::Pattern); return $p.Current.Value } catch {}
    try { $p=$s.element.GetCurrentPattern([Windows.Automation.TextPattern]::Pattern); return $p.DocumentRange.GetText(120) } catch {}
    return $null
}
function Focus {
    $s=State
    $note= "$($s.process); $($s.title); LCID=$($s.layout); $($s.name) / $($s.id) / $($s.control)"
    Write-Host $note
    $proof.focusDescription=$note
    if($Surface -eq 'chrome' -and ($s.process -ne 'chrome' -or ($s.name+' '+$s.id) -notmatch '(?i)address|omnibox')){throw 'Chrome omnibox focus unverified'}
    if($Surface -eq 'search' -and ($s.process -notmatch '^(SearchApp|SearchHost|SearchUI|explorer)$' -or ($s.name+' '+$s.id+' '+$s.title) -notmatch '(?i)search|type here')){throw 'Windows Search focus unverified'}
    if($Surface -eq 'explorer' -and ($s.process -ne 'explorer' -or $s.control -notmatch 'Edit' -or (Value $s) -notmatch 'stage-ime-rename')){throw 'Explorer F2 editor focus unverified'}
    $proof.focus=$true
}
function ReadClipboard {
    [Windows.Clipboard]::SetText('QA sentinel')
    Chord 0x11 0x1d 0x41 0x1e
    Chord 0x11 0x1d 0x43 0x2e
    if([Windows.Clipboard]::ContainsText()){return [Windows.Clipboard]::GetText()}
    return $null
}
function ReadField {
    $v=Value (State)
    if($null -ne $v -and $v.Length -gt 0){return $v.Trim([char]0x0d,[char]0x0a)}
    [Windows.Clipboard]::SetText('QA sentinel')
    Chord 0x11 0x1d 0x41 0x1e
    Chord 0x11 0x1d 0x43 0x2e
    if([Windows.Clipboard]::ContainsText()){return [Windows.Clipboard]::GetText()}
    return $v
}
try {
    $enabled=[UI]::InstallLayoutOrTip('0412:{F0303CA7-DA96-4EB2-AAE9-9AAD5B668009}{171D3698-0EB7-4A4E-BD62-CA665106AC94}',0)
    $null=[UI]::LoadKeyboardLayout('00000412',1)
    $hr=[UI]::Activate()
    Write-Host ('Enable {0}; ActivateProfile 0x{1:X8}' -f $enabled,$hr)
    if($hr -ne 0){throw 'TSF profile activation failed'}
    if($Surface -eq 'chrome'){
        $bits86=[Environment]::GetEnvironmentVariable('ProgramFiles(x86)')
        $executable=@("$env:ProgramFiles\Google\Chrome\Application\chrome.exe","$bits86\Google\Chrome\Application\chrome.exe")|Where-Object{Test-Path $_}|Select-Object -First 1
        if(!$executable){throw 'Google Chrome binary not found'}
        $profile=Join-Path $env:RUNNER_TEMP 'kroman-test-chrome-userdata'
        $prefDir=New-Item -ItemType Directory -Force (Join-Path $profile 'Default')
        [IO.File]::WriteAllText((Join-Path $prefDir.FullName 'Preferences'),'{"search":{"suggest_enabled":false}}')
        $proof.chromeSuggestionsSetting='disabled only in this disposable browser profile'
        Start-Process -FilePath $executable -ArgumentList "--user-data-dir=""$profile"" --no-first-run --no-default-browser-check --disable-search-engine-choice-screen --start-maximized about:blank"
        for($i=0;$i -lt 25;$i++){
            Start-Sleep -Milliseconds 500
            $window=Get-Process chrome -ErrorAction SilentlyContinue|Where-Object{$_.MainWindowHandle -ne 0}|Select-Object -First 1
            if($window){break}
        }
        if(!$window){throw 'Chrome window not available'}
        $null=[UI]::SetForegroundWindow($window.MainWindowHandle)
        Chord 0x11 0x1d 0x4c 0x26
    } elseif($Surface -eq 'search'){
        Chord 0x5b 0x5b 0x53 0x1f
        Start-Sleep -Milliseconds 1700
    } else {
        $folder=(New-Item -ItemType Directory -Force (Join-Path $env:RUNNER_TEMP 'kroman-synthetic-explorer')).FullName
        $file=Join-Path $folder 'stage-ime-rename.txt'
        $original='Synthetic IME test'
        Set-Content -LiteralPath $file -Value $original -Encoding UTF8
        Start-Process explorer.exe -ArgumentList "/select,""$file"""
        for($i=0;$i -lt 48;$i++){
            Start-Sleep -Milliseconds 350
            $stage=State
            if($stage.process -eq 'explorer' -and $stage.title -match 'kroman-synthetic-explorer' -and $stage.name -match 'stage-ime-rename'){break}
        }
        Capture '00a-explorer-list-selection.png'
        if($stage.process -ne 'explorer' -or $stage.title -notmatch 'kroman-synthetic-explorer' -or $stage.name -notmatch 'stage-ime-rename'){throw 'Synthetic Explorer list selection never acquired focus'}
        Tap 0x71 0x3c
        for($i=0;$i -lt 20;$i++){
            Start-Sleep -Milliseconds 220
            $stage=State
            if($stage.process -eq 'explorer' -and $stage.control -match 'Edit' -and (Value $stage) -match 'stage-ime-rename'){break}
        }
        if($stage.control -notmatch 'Edit'){
            $item=$stage.element
            if($stage.name -match 'stage-ime-rename' -and $item){
                $point=$item.Current.BoundingRectangle
                $null=[UI]::SetCursorPos([int](($point.Left+$point.Right)/2),[int](($point.Top+$point.Bottom)/2))
                [UI]::mouse_event(2,0,0,0,[UIntPtr]::Zero);[UI]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
                Start-Sleep -Milliseconds 450
                Tap 0x71 0x3c
                Start-Sleep -Milliseconds 700
            }
        }
    }
    Capture '00-focused.png'
    Focus
    if((State).layout -ne 0x0412){$r=[UI]::Activate();Write-Host ('Retry profile 0x{0:X8}' -f $r);Start-Sleep -Milliseconds 850;Focus}
    $proof.layout=(State).layout
    if($proof.layout -ne 0x0412){throw 'Korean input profile not active in host'}
    if($Surface -eq 'chrome'){
        foreach($letter in 'HANGUK'.ToCharArray()){
            Tap ([byte]$letter)
            Capture ('typing-'+$letter+'.png')
            $vis=[UI]::Candidate()
            $proof[('nativePopupAfter'+$letter)]=($vis -ne [IntPtr]::Zero)
        }
        Start-Sleep -Milliseconds 1250
    }else{TypeRoman}
    Capture '01-before-selection.png'
    $panel=[UI]::Candidate()
    $proof.candidateHwnd=($panel -ne [IntPtr]::Zero)
    if($proof.candidateHwnd){Capture '01-candidate-crop.png' $panel}
    $proof.beforeValue=Value (State)
    Tap 0x32 0x03
    Start-Sleep -Milliseconds 750
    Capture '02-after-selection.png'
    if($Surface -eq 'explorer'){
        $proof.renameEditorValue=Value (State)
        Tap 0x0d 0x1c
        Start-Sleep -Milliseconds 750
        Capture '03-file-renamed.png'
        $end=Join-Path $folder ($expected+'.txt')
        $proof.actualNames=@(Get-ChildItem -LiteralPath $folder|Select-Object -ExpandProperty Name)
        $proof.commit=((Test-Path -LiteralPath $end -PathType Leaf) -and !(Test-Path -LiteralPath $file) -and ((Get-Content -Raw -LiteralPath $end).Trim() -ceq $original))
        if($proof.commit){
            Tap 0x71 0x3c
            TypeRoman
            Capture '04-escape-before.png'
            Tap 0x1b 1
            Capture '05-escape-after.png'
            $proof.escape=if((Test-Path -LiteralPath $end -PathType Leaf) -and [UI]::Candidate() -eq [IntPtr]::Zero){'original renamed file preserved; app candidate HWND closed'}else{'not verified'}
        }
    } else {
        $proof.committedValue=ReadField
        $proof.commit=($proof.committedValue -ceq $expected)
        if($Surface -eq 'search'){
            $proof.numericUIA=$proof.committedValue
            $proof.numericClipboard=ReadClipboard
            Capture '02b-after-numeric-readback.png'
            if($proof.numericClipboard -ceq $expected){$proof.commit=$true;$proof.committedValue=$proof.numericClipboard}
            if(!$proof.commit){
                Chord 0x11 0x1d 0x41 0x1e
                Tap 0x08 0x0e
                Start-Sleep -Milliseconds 350
                Focus
                TypeRoman
                Capture '06-search-click-trial-before.png'
                $panel=[UI]::Candidate()
                $r=New-Object 'UI+Rect'
                if($panel -ne [IntPtr]::Zero -and [UI]::GetWindowRect($panel,[ref]$r) -and $r.Bottom-$r.Top -ge 45){
                    Capture '06-search-click-crop.png' $panel
                    $clickX=$r.Left+45
                    $clickY=[int](($r.Top+$r.Bottom)/2)
                    $proof.mouseCoordinates=@($clickX,$clickY)
                    $null=[UI]::SetCursorPos($clickX,$clickY)
                    Start-Sleep -Milliseconds 220
                    [UI]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
                    [UI]::mouse_event(4,0,0,0,[UIntPtr]::Zero)
                    Start-Sleep -Milliseconds 700
                    Capture '07-search-click-trial-after.png'
                    $proof.mouseUIA=Value (State)
                    $proof.mouseClipboard=ReadClipboard
                    $proof.commit=($proof.mouseUIA -ceq $expected -or $proof.mouseClipboard -ceq $expected)
                    if($proof.commit){$proof.committedValue=$expected;$proof.selection='candidate 2 clicked in retry; numeric outcome recorded separately'}
                }
            }
        }
        if($proof.commit){
            Tap 0x23 0x4f
            TypeRoman
            Capture '03-escape-before.png'
            Tap 0x1b 1
            Capture '04-escape-after.png'
            $proof.escapedValue=Value (State)
            $proof.escape=if($proof.escapedValue -ceq $expected -and [UI]::Candidate() -eq [IntPtr]::Zero){'committed text preserved; app candidate HWND closed'}else{'not verified; see actual screenshot'}
        }
    }
    if(!$proof.commit -and $Surface -eq 'search'){
        Chord 0x11 0x1d 0x41 0x1e
        Tap 0x08 0x0e
        Start-Sleep -Milliseconds 350
        Focus
        TypeRoman
        Capture '08-escape-before-failed-commit-surface.png'
        $proof.escapePanelBefore=([UI]::Candidate() -ne [IntPtr]::Zero)
        $proof.escapeTextBefore=Value (State)
        Tap 0x1b 1
        Start-Sleep -Milliseconds 700
        Capture '09-escape-after-failed-commit-surface.png'
        $after=State
        $proof.escapePanelAfter=([UI]::Candidate() -ne [IntPtr]::Zero)
        $proof.escapeForegroundAfter=$after.process
        $proof.escapeTextAfter=Value $after
        $proof.escape='separate trial; before/after popup and focus logged'
    } elseif (!$proof.commit -and $Surface -eq 'explorer') {
        $preNames=(@(Get-ChildItem -LiteralPath $folder|Select-Object -ExpandProperty Name) -join '|')
        Tap 0x71 0x3c
        Start-Sleep -Milliseconds 500
        $rename=State
        if($rename.process -eq 'explorer' -and $rename.control -match 'Edit'){
            TypeRoman
            Capture '08-escape-before-failed-commit-surface.png'
            $proof.escapeEditBefore=Value (State)
            Tap 0x1b 1
            Start-Sleep -Milliseconds 700
            Capture '09-escape-after-failed-commit-surface.png'
            $postNames=(@(Get-ChildItem -LiteralPath $folder|Select-Object -ExpandProperty Name) -join '|')
            $proof.escape=if($preNames -ceq $postNames -and (State).control -notmatch 'Edit'){'ordinary Explorer F2 rename canceled; disk name preserved (no Korean composition visible)'}else{'not verified'}
        }
    }
    if(!$proof.commit){throw 'Exact non-first Korean commit not verified'}
    if(!$proof.candidateHwnd){throw 'Exact commit verified but no visible app-owned candidate HWND; inspect desktop screenshot for host popup'}
} catch{
    $proof.error=$_.Exception.Message
    Capture '99-final-observation.png'
    throw
} finally {
    $proof|ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $root 'result.json') -Encoding UTF8
    $proof|ConvertTo-Json -Depth 6 | Write-Host
}
