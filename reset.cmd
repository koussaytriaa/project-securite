@echo off
rem Efface le journal et l'historique pour recommencer une demonstration. Le serveur doit etre arrete.
setlocal
cd /d "%~dp0"
netstat -an -p TCP | findstr /r /c:"127\.0\.0\.1:6200 .*LISTENING" >nul && (
  echo [ERREUR] Le serveur tourne encore : l'arreter avec Ctrl+C.
  exit /b 1
)
if exist data\journal.log del data\journal.log
if exist data\history.log del data\history.log
echo Journal et historique effaces.
