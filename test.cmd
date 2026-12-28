@echo off
rem Usage : test.cmd ProtocolTest
setlocal
if "%~1"=="" (
  echo Usage : test.cmd NomDuTest
  exit /b 1
)
call "%~dp0build.cmd" || exit /b 1
call "%~dp0env.cmd" || exit /b 1
cd /d "%~dp0"
java -cp "%~dp0out\classes" %1
exit /b %ERRORLEVEL%
