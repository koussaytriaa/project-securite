@echo off
rem Usage : server.cmd            (A=100 B=50 si le journal est vide)
rem         server.cmd A=500 B=0 C=20
rem         server.cmd --crash=after-save:r1     (ou before-save)
rem         server.cmd --pause=before-save:r2    (ou after-save)
setlocal
cd /d "%~dp0"
call "%~dp0env.cmd" || exit /b 1
java -cp out\classes ServerV0 %*
exit /b %ERRORLEVEL%
