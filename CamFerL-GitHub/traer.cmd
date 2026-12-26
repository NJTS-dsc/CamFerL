@echo off
rem doble clic: trae los videos nuevos por USB
rem "traer.cmd --watch" se queda copiando solo cada video que grabes
setlocal
cd /d "%~dp0"
set "BASH=%ProgramFiles%\Git\bin\bash.exe"
if not exist "%BASH%" set "BASH=bash"
"%BASH%" -lc "./traer.sh %*"
echo.
pause
