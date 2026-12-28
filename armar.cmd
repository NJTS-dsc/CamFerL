@echo off
rem doble clic: compila CamFerL y deja CamFerL.apk en esta carpeta
rem "armar.cmd --instalar" tambien lo instala en el movil por USB
rem "armar.cmd --debug" compila la version debug
setlocal
cd /d "%~dp0"
set "BASH=%ProgramFiles%\Git\bin\bash.exe"
if not exist "%BASH%" set "BASH=bash"
"%BASH%" -lc "./armar.sh %*"
echo.
pause
