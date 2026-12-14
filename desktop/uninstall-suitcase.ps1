# Uninstall-time cleanup for the My Briefcase desktop shortcut.
# Removes the shortcut only if it is ours (owner marker in its Description,
# see briefcase/suitcase.js); a user's own shortcut with the same name stays.
# The My Briefcase folder and its contents are never touched.
$d = [Environment]::GetFolderPath("Desktop")
$w = New-Object -ComObject WScript.Shell
foreach ($n in @("My Briefcase.lnk", "My Briefcase (Win95).lnk", "My Suitcase.lnk", "My Suitcase (Win95).lnk")) {
  $p = Join-Path $d $n
  if (Test-Path -LiteralPath $p) {
    try {
      $s = $w.CreateShortcut($p)
      if ($s.Description -like "*win95-bridge-suitcase-owner-v1*") {
        Remove-Item -LiteralPath $p -Force
      }
    } catch { }
  }
}
