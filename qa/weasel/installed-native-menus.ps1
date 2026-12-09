param([Parameter(Mandatory)][string]$Payload)
$ErrorActionPreference = 'Stop'
if (-not ('InstalledKoreanMenuProbe' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Text;

public static class InstalledKoreanMenuProbe {
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, ExactSpelling=true, SetLastError=true)]
    static extern IntPtr LoadLibraryExW(string path, IntPtr file, uint flags);
    [DllImport("kernel32.dll")]
    static extern bool FreeLibrary(IntPtr module);
    [DllImport("user32.dll", ExactSpelling=true, SetLastError=true)]
    static extern IntPtr LoadMenuW(IntPtr module, IntPtr id);
    [DllImport("user32.dll")]
    static extern bool DestroyMenu(IntPtr menu);
    [DllImport("user32.dll")]
    static extern IntPtr GetSubMenu(IntPtr menu, int position);
    [DllImport("user32.dll")]
    static extern int GetMenuItemCount(IntPtr menu);
    [DllImport("user32.dll")]
    static extern uint GetMenuItemID(IntPtr menu, int position);
    [DllImport("user32.dll", CharSet=CharSet.Unicode, ExactSpelling=true)]
    static extern int GetMenuStringW(IntPtr menu, uint item, StringBuilder text, int length, uint flags);

    public static string Check(string modulePath, int id) {
        const uint imageResource = 0x20, dataFileExclusive = 0x40, byPosition = 0x400;
        IntPtr module = LoadLibraryExW(modulePath, IntPtr.Zero, imageResource | dataFileExclusive);
        if (module == IntPtr.Zero)
            throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error(), modulePath);
        try {
            IntPtr menu = LoadMenuW(module, new IntPtr(id));
            if (menu == IntPtr.Zero)
                throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error(), modulePath + " menu " + id);
            try {
                IntPtr popup = GetSubMenu(menu, 0);
                if (GetMenuItemCount(menu) != 1 || popup == IntPtr.Zero ||
                    GetMenuItemCount(popup) != 1 || GetMenuItemID(popup, 0) != 40008)
                    throw new InvalidOperationException(modulePath + " menu " + id + " is not Settings-only");
                var caption = new StringBuilder(512);
                if (GetMenuStringW(popup, 0, caption, caption.Capacity, byPosition) < 1)
                    throw new InvalidOperationException(modulePath + " menu " + id + " has no Settings caption");
                return caption.ToString();
            } finally { DestroyMenu(menu); }
        } finally { FreeLibrary(module); }
    }
}
'@
}
foreach ($entry in @(
    @{ Path='KoreanRomanWeaselTIP.dll'; Ids=@(105, 108, 109) },
    @{ Path='x86\KoreanRomanWeaselTIP.dll'; Ids=@(105, 108, 109) },
    @{ Path='KoreanRomanWeaselServer.exe'; Ids=@(105) }
)) {
    $fullPath = (Resolve-Path -LiteralPath (Join-Path $Payload $entry.Path)).Path
    foreach ($id in $entry.Ids) {
        $caption = [InstalledKoreanMenuProbe]::Check($fullPath, $id)
        Write-Host "$($entry.Path) menu $id : $caption (the only command)"
    }
}
