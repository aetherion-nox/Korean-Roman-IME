Unicode true
!include LogicLib.nsh
!include x64.nsh
!include MUI2.nsh

!ifndef STAGE
  !error "Set STAGE to the complete preview payload"
!endif
!ifndef OUTPUT
  !error "Set OUTPUT to the installer file"
!endif

!define PRODUCT "Korean Roman IME 2.0 Preview"
!define PRODUCT_KEY "Software\KoreanRomanIMEWeasel"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\KoreanRomanIMEWeasel"
Name "${PRODUCT}"
OutFile "${OUTPUT}"
Icon "${STAGE}\ime.ico"
UninstallIcon "${STAGE}\ime.ico"
InstallDir "$PROGRAMFILES64\Korean Roman IME 2.0 Preview"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
VIProductVersion "2.0.0.0"
VIAddVersionKey "ProductName" "${PRODUCT}"
VIAddVersionKey "FileDescription" "Korean Roman IME 2.0 Preview setup"
VIAddVersionKey "FileVersion" "2.0.0-beta.2"
VIAddVersionKey "LegalCopyright" "Korean Roman IME and Weasel contributors"
Var Payload
Var OldPayload
Var Counter

!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ${IfNot} ${IsNativeAMD64}
    MessageBox MB_ICONSTOP "This preview requires an x64 Windows system."
    SetErrorLevel 1
    Abort
  ${EndIf}
  SetRegView 64
  SetShellVarContext all
FunctionEnd

Section "${PRODUCT}"
  ReadRegStr $OldPayload HKLM "${PRODUCT_KEY}" "PayloadDir"
  StrCpy $Payload "$INSTDIR\versions\2.0.0-beta.2"
  StrCpy $Counter 0
  ${While} ${FileExists} "$Payload\*.*"
    IntOp $Counter $Counter + 1
    StrCpy $Payload "$INSTDIR\versions\2.0.0-beta.2-$Counter"
  ${EndWhile}
  SetOutPath "$Payload"
  ClearErrors
  File /r "${STAGE}\*.*"
  ${If} ${Errors}
    SetErrorLevel 1
    Abort "The preview payload could not be extracted."
  ${EndIf}
  ${DisableX64FSRedirection}
  ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s "$Payload\x86\KoreanRomanWeaselTIP.dll"' $0
  ${If} $0 == 0
    ExecWait '"$SYSDIR\regsvr32.exe" /s "$Payload\KoreanRomanWeaselTIP.dll"' $0
  ${EndIf}
  ${If} $0 != 0
    ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s /u "$Payload\x86\KoreanRomanWeaselTIP.dll"'
    ExecWait '"$SYSDIR\regsvr32.exe" /s /u "$Payload\KoreanRomanWeaselTIP.dll"'
    ${If} ${FileExists} "$OldPayload\x86\KoreanRomanWeaselTIP.dll"
      ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s "$OldPayload\x86\KoreanRomanWeaselTIP.dll"'
    ${EndIf}
    ${If} ${FileExists} "$OldPayload\KoreanRomanWeaselTIP.dll"
      ExecWait '"$SYSDIR\regsvr32.exe" /s "$OldPayload\KoreanRomanWeaselTIP.dll"'
    ${EndIf}
  ${EndIf}
  ${EnableX64FSRedirection}
  ${If} $0 != 0
    SetErrorLevel $0
    Abort "Windows failed to register the preview input method."
  ${EndIf}

  ; Stop only a previous isolated preview broker, never the legacy shared one.
  ReadRegDWORD $1 HKLM "${PRODUCT_KEY}" "IsolatedBroker"
  ${If} $1 == 1
  ${AndIf} ${FileExists} "$OldPayload\KoreanRomanSettings.exe"
    ExecWait '"$OldPayload\KoreanRomanSettings.exe" --stop'
  ${EndIf}
  ; The stable Korean IME and stock Weasel use neither of these keys.
  WriteRegStr HKLM "${PRODUCT_KEY}" "PayloadDir" "$Payload"
  WriteRegDWORD HKLM "${PRODUCT_KEY}" "IsolatedBroker" 1
  WriteRegStr HKLM "${PRODUCT_KEY}" "WeaselRoot" "$Payload"
  SetRegView 32
  WriteRegStr HKLM "${PRODUCT_KEY}" "WeaselRoot" "$Payload"
  SetRegView 64
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayName" "${PRODUCT}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayIcon" '"$Payload\KoreanRomanSettings.exe",0'
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayVersion" "2.0.0-beta.2"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoRepair" 1
  CreateShortCut "$SMPROGRAMS\Korean Roman IME 2.0 Preview Settings.lnk" "$Payload\KoreanRomanSettings.exe" "" "$Payload\ime.ico" 0
  CreateShortCut "$SMSTARTUP\Korean Roman IME 2.0 Preview.lnk" "$Payload\KoreanRomanWeaselServer.exe" "" "$Payload\ime.ico" 0
  ; The helper invokes Explorer so the IME server runs in the user's session,
  ; without inheriting this setup program's elevated token.
  ExecWait '"$Payload\KoreanRomanWeaselStart.exe"' $1
  ${If} $1 != 0
    DetailPrint "Could not start preview in this session; the Startup shortcut is installed."
  ${EndIf}
SectionEnd

Section "Uninstall"
  SetRegView 64
  SetShellVarContext all
  ReadRegStr $Payload HKLM "${PRODUCT_KEY}" "PayloadDir"
  ReadRegDWORD $0 HKLM "${PRODUCT_KEY}" "IsolatedBroker"
  ${If} $0 == 1
  ${AndIf} ${FileExists} "$Payload\KoreanRomanSettings.exe"
    ExecWait '"$Payload\KoreanRomanSettings.exe" --stop'
  ${EndIf}
  ${If} ${FileExists} "$Payload\KoreanRomanWeaselServer.exe"
    ExecWait '"$Payload\KoreanRomanWeaselServer.exe" /q'
  ${EndIf}
  ${DisableX64FSRedirection}
  ${If} ${FileExists} "$Payload\KoreanRomanWeaselTIP.dll"
    ExecWait '"$SYSDIR\regsvr32.exe" /s /u "$Payload\KoreanRomanWeaselTIP.dll"'
    ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" /s /u "$Payload\x86\KoreanRomanWeaselTIP.dll"'
  ${EndIf}
  ${EnableX64FSRedirection}
  Delete "$SMPROGRAMS\Korean Roman IME 2.0 Preview Settings.lnk"
  Delete "$SMSTARTUP\Korean Roman IME 2.0 Preview.lnk"
  DeleteRegKey HKLM "${UNINSTALL_KEY}"
  DeleteRegKey HKLM "${PRODUCT_KEY}"
  SetRegView 32
  DeleteRegKey HKLM "${PRODUCT_KEY}"
  SetOutPath "$TEMP"
  ; Only program files from this preview; the shared dictionary and settings
  ; stay in LocalAppData and are not reset or removed.
  RMDir /r /REBOOTOK "$INSTDIR\versions"
  Delete /REBOOTOK "$INSTDIR\Uninstall.exe"
  RMDir /REBOOTOK "$INSTDIR"
SectionEnd
