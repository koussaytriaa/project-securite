@echo off
setlocal
cd /d "%~dp0"
call "%~dp0env.cmd" || exit /b 1
javac -version || exit /b 1
if not exist out\tools mkdir out\tools
javac --release 17 -encoding UTF-8 -Xlint:all -d out\tools tools\EnvCheck.java || exit /b 1
java -cp out\tools EnvCheck
exit /b %ERRORLEVEL%
