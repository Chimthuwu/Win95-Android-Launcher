; Win95 Launcher Bridge installer hooks.
; My Briefcase shortcut (briefcase/suitcase.js) cleanup on uninstall: remove only our own
; desktop shortcut (identified by the owner marker in its Description), never
; the synchronised folder. The check itself lives in uninstall-suitcase.ps1,
; shipped as an app resource next to this installer script's app.
!macro customUninstall
  ExecWait 'powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "$INSTDIR\resources\uninstall-suitcase.ps1"' $0
!macroend
