@echo off
rem Rejoue automatiquement les quatre tests du sujet. Le port 6200 doit etre libre.
call "%~dp0test.cmd" Demo
exit /b %ERRORLEVEL%
