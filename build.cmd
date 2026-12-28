@echo off
rem Compile tout le projet dans out\classes.
setlocal
cd /d "%~dp0"
call "%~dp0env.cmd" || exit /b 1
if not exist out\classes mkdir out\classes
javac --release 17 -encoding UTF-8 -Xlint:all,-try -d out\classes src\*.java test\*.java
exit /b %ERRORLEVEL%
