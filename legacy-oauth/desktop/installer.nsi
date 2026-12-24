; Gmailpisu Desktop v0.1.0 installer (NSIS)
; Per-user install: no admin, %LOCALAPPDATA%\Programs\Gmailpisu
; User data lives in %LOCALAPPDATA%\GmailpisuDesktop and is never touched.
; Build: makensis installer.nsi   (setelah dotnet publish -o publish)
Unicode True
!include "MUI2.nsh"
!include "LogicLib.nsh"

Name "Gmailpisu Desktop"
OutFile "Gmailpisu-Desktop-v0.1.0-Setup.exe"
InstallDir "$LOCALAPPDATA\Programs\Gmailpisu"
InstallDirRegKey HKCU "Software\GmailpisuDesktop" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma
BrandingText "Gmailpisu Desktop v0.1.0"

!define MUI_ICON "gmailpisu.ico"
!define MUI_UNICON "gmailpisu.ico"
!define MUI_ABORTWARNING

VIProductVersion "0.1.0.0"
VIAddVersionKey "ProductName" "Gmailpisu Desktop"
VIAddVersionKey "FileDescription" "Gmailpisu Desktop v0.1.0 Setup"
VIAddVersionKey "FileVersion" "0.1.0.0"
VIAddVersionKey "ProductVersion" "0.1.0.0"
VIAddVersionKey "CompanyName" "Gmailpisu"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\Gmailpisu.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Jalankan Gmailpisu Desktop sekarang"
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "Indonesian"
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ; Bila Gmailpisu sedang berjalan, file terkunci saat update.
  nsExec::ExecToStack 'tasklist /FI "IMAGENAME eq Gmailpisu.exe" /NH'
  Pop $1
  Pop $2
  StrCpy $0 0
  ${If} $2 != ""
    Push $2
    Push "Gmailpisu.exe"
    Call StrStr
    Pop $3
    ${If} $3 != ""
      StrCpy $0 1
    ${EndIf}
  ${EndIf}
  ${If} $0 == 1
    MessageBox MB_OKCANCEL|MB_ICONEXCLAMATION "Gmailpisu Desktop sedang berjalan.$\r$\n$\r$\nKlik OK untuk menutupnya otomatis lalu lanjut install. Akun dan backupmu aman, tidak ikut terhapus." IDOK close_it
    Abort "Instalasi dibatalkan. Tutup Gmailpisu Desktop dulu, lalu jalankan installer lagi."
    close_it:
    nsExec::Exec 'taskkill /IM Gmailpisu.exe'
    Pop $1
    Sleep 1500
  ${EndIf}
FunctionEnd

Function StrStr
  Exch $R1
  Exch
  Exch $R2
  Push $R3
  Push $R4
  Push $R5
  StrLen $R3 $R1
  StrCpy $R4 0
  loop:
    StrCpy $R5 $R2 $R3 $R4
    StrCmp $R5 $R1 done
    StrCmp $R5 "" done
    IntOp $R4 $R4 + 1
    Goto loop
  done:
  StrCpy $R1 $R2 "" $R4
  Pop $R5
  Pop $R4
  Pop $R3
  Pop $R2
  Exch $R1
FunctionEnd

Section "Install"
  SetOutPath "$INSTDIR"
  File /r "publish\*.*"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\GmailpisuDesktop" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GmailpisuDesktop" "DisplayName" "Gmailpisu Desktop"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GmailpisuDesktop" "DisplayVersion" "0.1.0"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GmailpisuDesktop" "UninstallString" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GmailpisuDesktop" "DisplayIcon" "$INSTDIR\Gmailpisu.exe"
  CreateShortcut "$DESKTOP\Gmailpisu Desktop.lnk" "$INSTDIR\Gmailpisu.exe"
  CreateDirectory "$SMPROGRAMS\Gmailpisu"
  CreateShortcut "$SMPROGRAMS\Gmailpisu\Gmailpisu Desktop.lnk" "$INSTDIR\Gmailpisu.exe"
SectionEnd

Section "Uninstall"
  ; Data pengguna di %LOCALAPPDATA%\GmailpisuDesktop TIDAK dihapus.
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\Gmailpisu Desktop.lnk"
  RMDir /r "$SMPROGRAMS\Gmailpisu"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\GmailpisuDesktop"
  DeleteRegKey HKCU "Software\GmailpisuDesktop"
SectionEnd
