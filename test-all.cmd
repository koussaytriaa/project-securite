@echo off
rem Compile puis lance tous les tests. Le port 6200 doit etre libre.
setlocal
cd /d "%~dp0"
call "%~dp0build.cmd" || exit /b 1
call "%~dp0env.cmd" || exit /b 1
set FAILED=
for %%T in (ProtocolTest LedgerTest JournalTest ServerTest SecurityTest CheckerTest Demo CrashStressTest) do (
  java -cp out\classes %%T > out\%%T.txt 2>&1 && (echo [OK]    %%T) || (echo [ECHEC] %%T : voir out\%%T.txt & set FAILED=1)
)
if defined FAILED exit /b 1
echo TOUS LES TESTS PASSENT
