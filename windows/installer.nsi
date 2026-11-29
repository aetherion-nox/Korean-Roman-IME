Unicode true
!include LogicLib.nsh
!include x64.nsh
!include MUI2.nsh

!ifndef STAGE
  !error "Set STAGE to the absolute payload directory"
!endif
!ifndef OUTPUT
  !error "Set OUTPUT to the installer path"
!endif
!ifndef VERSION
  !define VERSION "0.1.0"
!endif

Name "Korean Roman IME"
OutFile "${OUTPUT}"
InstallDir "$PROGRAMFILES64\Korean Roman IME"
InstallDirRegKey HKLM "Software\KoreanRomanIME" "InstallDir"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
VIProductVersion "${VERSION}.0"
VIAddVersionKey "FileDescription" "Korean Roman IME x64 installer"
VIAddVersionKey "ProductName" "Korean Roman IME"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" "Korean Roman IME contributors"

!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "This installer needs 64-bit Windows."
    Abort
  ${EndIf}
  SetRegView 64
  SetShellVarContext all
FunctionEnd

Section "Korean Roman IME"
  SetOutPath "$INSTDIR"
  IfFileExists "$INSTDIR\KoreanRomanSettings.exe" 0 +2
  ExecWait '"$INSTDIR\KoreanRomanSettings.exe" --stop'
  SetOverwrite on
  File /r "${STAGE}\*.*"
  ${DisableX64FSRedirection}
  ExecWait '"$SYSDIR\regsvr32.exe" /s "$INSTDIR\KoreanRomanTIP.dll"' $0
  ${EnableX64FSRedirection}
  ${If} $0 != 0
    SetErrorLevel $0
    Abort "Windows failed to register the input method (regsvr32 returned $0)."
  ${EndIf}
  WriteRegStr HKLM "Software\KoreanRomanIME" "InstallDir" "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "DisplayName" "Korean Roman IME"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "NoModify" 1
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "NoRepair" 1
  CreateShortCut "$SMPROGRAMS\Korean Roman IME Settings.lnk" "$INSTDIR\KoreanRomanSettings.exe"
SectionEnd

Section "Uninstall"
  SetRegView 64
  SetShellVarContext all
  ExecWait '"$INSTDIR\KoreanRomanSettings.exe" --stop'
  ${DisableX64FSRedirection}
  ExecWait '"$SYSDIR\regsvr32.exe" /u /s "$INSTDIR\KoreanRomanTIP.dll"'
  ${EnableX64FSRedirection}
  Delete "$SMPROGRAMS\Korean Roman IME Settings.lnk"
  DeleteRegKey HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME"
  DeleteRegKey HKLM "Software\KoreanRomanIME"
  Delete /REBOOTOK "$INSTDIR\KoreanRomanTIP.dll"
  Delete /REBOOTOK "$INSTDIR\KoreanRomanSettings.exe"
  Delete /REBOOTOK "$INSTDIR\Uninstall.exe"
  RMDir /r /REBOOTOK "$INSTDIR\assets"
  RMDir /r /REBOOTOK "$INSTDIR\engine"
  RMDir /r /REBOOTOK "$INSTDIR\runtime"
  RMDir /REBOOTOK "$INSTDIR"
SectionEnd
