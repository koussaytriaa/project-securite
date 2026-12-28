@echo off
rem Usage : checker.cmd                       (data\journal.log et data\history.log)
rem         checker.cmd journal.log history.log
setlocal
cd /d "%~dp0"
call "%~dp0env.cmd" || exit /b 1
java -cp out\classes Checker %*
exit /b %ERRORLEVEL%
