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
  !error "Set VERSION from windows/VERSION"
!endif

!ifndef DISPLAY_VERSION
  !define DISPLAY_VERSION "${VERSION}"
!endif

Name "Korean Roman IME"
OutFile "${OUTPUT}"
InstallDir "$PROGRAMFILES64\Korean Roman IME"
InstallDirRegKey HKLM "Software\KoreanRomanIME" "InstallDir"
Var Payload
Var Previous
Var PreviousRoot
Var PreviousProfile
RequestExecutionLevel admin
SetCompressor /SOLID lzma
VIProductVersion "${VERSION}.0"
VIAddVersionKey "FileDescription" "Korean Roman IME x64 installer"
VIAddVersionKey "ProductName" "Korean Roman IME"
VIAddVersionKey "FileVersion" "${DISPLAY_VERSION}"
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
  ReadRegStr $PreviousRoot HKLM "Software\KoreanRomanIME" "InstallDir"
  ${If} $PreviousRoot != ""
    StrCpy $INSTDIR $PreviousRoot
  ${EndIf}
FunctionEnd

Section "Korean Roman IME"
  ReadRegStr $Previous HKLM "Software\KoreanRomanIME" "PayloadDir"
  ReadRegStr $PreviousProfile HKLM "Software\KoreanRomanIME" "ProfileGeneration"
  ${If} $Previous == ""
    StrCpy $Previous $PreviousRoot
  ${EndIf}
  StrCpy $Payload "$INSTDIR\versions\${VERSION}"
  StrCpy $1 0
  ${While} ${FileExists} "$Payload\*.*"
    IntOp $1 $1 + 1
    StrCpy $Payload "$INSTDIR\versions\${VERSION}-$1"
  ${EndWhile}
  SetOutPath "$Payload"
  SetOverwrite on
  ClearErrors
  File /r "${STAGE}\*.*"
  IfErrors 0 +3
    SetErrorLevel 1
    Abort "The input method files could not be extracted."
  ${If} $Previous != ""
  ${AndIf} ${FileExists} "$Previous\KoreanRomanSettings.exe"
    ExecWait '"$Previous\KoreanRomanSettings.exe" --stop'
  ${EndIf}
  ${DisableX64FSRedirection}
  ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s "$Payload\x86\KoreanRomanTIP.dll"' $0
  ${If} $0 == 0
    ExecWait '"$SYSDIR\regsvr32.exe" /s "$Payload\KoreanRomanTIP.dll"' $0
  ${EndIf}
  ${If} $0 != 0
    ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /u /s "$Payload\x86\KoreanRomanTIP.dll"'
    ${If} ${FileExists} "$Previous\x86\KoreanRomanTIP.dll"
      ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s "$Previous\x86\KoreanRomanTIP.dll"'
    ${EndIf}
  ${EndIf}
  ${If} $0 != 0
  ${AndIf} $Previous != ""
  ${AndIf} ${FileExists} "$Previous\KoreanRomanTIP.dll"
    ExecWait '"$SYSDIR\regsvr32.exe" /s "$Previous\KoreanRomanTIP.dll"'
  ${EndIf}
  ${If} $0 == 0
  ${AndIf} $PreviousProfile != "2"
  ${AndIf} $Previous != ""
  ${AndIf} ${FileExists} "$Previous\KoreanRomanTIP.dll"
    ExecWait '"$SYSDIR\regsvr32.exe" /u /s "$Previous\KoreanRomanTIP.dll"'
  ${EndIf}
  ${EnableX64FSRedirection}
  ${If} $0 != 0
    SetErrorLevel $0
    Abort "Windows failed to register the input method (regsvr32 returned $0)."
  ${EndIf}
  WriteRegStr HKLM "Software\KoreanRomanIME" "InstallDir" "$INSTDIR"
  WriteRegStr HKLM "Software\KoreanRomanIME" "PayloadDir" "$Payload"
  WriteRegStr HKLM "Software\KoreanRomanIME" "ProfileGeneration" "2"
  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "DisplayName" "Korean Roman IME"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "DisplayVersion" "${DISPLAY_VERSION}"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "NoModify" 1
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME" "NoRepair" 1
  CreateShortCut "$SMPROGRAMS\Korean Roman IME Settings.lnk" "$Payload\KoreanRomanSettings.exe"
  CreateShortCut "$SMSTARTUP\Korean Roman IME Search Broker.lnk" "$Payload\KoreanRomanSearchBroker.exe"
  ExecWait '"$Payload\KoreanRomanSearchBroker.exe" --stop' $0
  ExecWait '"$Payload\KoreanRomanSearchBroker.exe" --start-for-user' $0
  ${If} $Previous == "$INSTDIR"
    Delete /REBOOTOK "$INSTDIR\KoreanRomanTIP.dll"
    Delete /REBOOTOK "$INSTDIR\KoreanRomanSettings.exe"
    RMDir /r /REBOOTOK "$INSTDIR\assets"
    RMDir /r /REBOOTOK "$INSTDIR\engine"
    RMDir /r /REBOOTOK "$INSTDIR\runtime"
  ${ElseIf} $Previous != ""
  ${AndIf} $Previous != $PreviousRoot
  ${AndIf} $Previous != $Payload
    RMDir /r /REBOOTOK "$Previous"
  ${EndIf}
SectionEnd

Section "Uninstall"
  SetRegView 64
  SetShellVarContext all
  ReadRegStr $Payload HKLM "Software\KoreanRomanIME" "PayloadDir"
  ${If} $Payload == ""
    StrCpy $Payload $INSTDIR
  ${EndIf}
  ExecWait '"$Payload\KoreanRomanSettings.exe" --stop'
  ${If} ${FileExists} "$Payload\KoreanRomanSearchBroker.exe"
    ExecWait '"$Payload\KoreanRomanSearchBroker.exe" --stop'
  ${EndIf}
  ${DisableX64FSRedirection}
  ExecWait '"$SYSDIR\regsvr32.exe" /u /s "$Payload\KoreanRomanTIP.dll"'
  ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /u /s "$Payload\x86\KoreanRomanTIP.dll"'
  ${EnableX64FSRedirection}
  Delete "$SMPROGRAMS\Korean Roman IME Settings.lnk"
  Delete "$SMSTARTUP\Korean Roman IME Search Broker.lnk"
  DeleteRegKey HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIME"
  DeleteRegKey HKLM "Software\KoreanRomanIME"
  Delete /REBOOTOK "$INSTDIR\KoreanRomanTIP.dll"
  Delete /REBOOTOK "$INSTDIR\KoreanRomanSettings.exe"
  Delete /REBOOTOK "$INSTDIR\Uninstall.exe"
  RMDir /r /REBOOTOK "$INSTDIR\assets"
  RMDir /r /REBOOTOK "$INSTDIR\engine"
  RMDir /r /REBOOTOK "$INSTDIR\runtime"
  RMDir /r /REBOOTOK "$INSTDIR\versions"
  RMDir /REBOOTOK "$INSTDIR"
SectionEnd
