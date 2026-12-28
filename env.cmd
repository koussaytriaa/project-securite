@echo off
rem Selectionne un JDK 17+ pour cette fenetre uniquement (ne modifie pas Windows).
rem Pour imposer un autre JDK : set P3_JDK=C:\chemin\du\jdk
if defined P3_JDK goto use
if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\javac.exe" set "P3_JDK=%ProgramFiles%\Android\Android Studio\jbr"
if defined P3_JDK goto use
if defined JAVA_HOME set "P3_JDK=%JAVA_HOME%"
if defined P3_JDK goto use
where javac >nul 2>nul && exit /b 0
echo [ERREUR] Aucun JDK trouve. Installer un JDK 17+ ou definir P3_JDK.
exit /b 1
:use
if not exist "%P3_JDK%\bin\javac.exe" (
  echo [ERREUR] javac introuvable dans "%P3_JDK%"
  exit /b 1
)
set "JAVA_HOME=%P3_JDK%"
set "PATH=%P3_JDK%\bin;%PATH%"
exit /b 0
