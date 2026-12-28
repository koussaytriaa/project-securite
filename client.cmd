@echo off
rem Usage : client.cmd BAL A
rem         client.cmd TX r1 A B 30
rem         client.cmd --retry TX r1 A B 30
rem         client.cmd TX r1 A B 30 + TX r2 A B 20
setlocal
cd /d "%~dp0"
call "%~dp0env.cmd" || exit /b 1
java -cp out\classes Client %*
exit /b %ERRORLEVEL%
