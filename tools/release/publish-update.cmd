@echo off
rem Double-click to build and publish the release (notes come from notes.txt next to this file).
rem Extra options are passed on, e.g.: publish-update.cmd --dry-run
setlocal
chcp 65001 >nul
rem Plain "bash" on Windows is usually WSL, so look for Git Bash explicitly.
set "GITBASH=%ProgramFiles%\Git\bin\bash.exe"
if not exist "%GITBASH%" set "GITBASH=%LocalAppData%\Programs\Git\bin\bash.exe"
if not exist "%GITBASH%" (
    echo Git Bash tidak ditemukan. Pasang Git for Windows dulu.
    pause
    exit /b 1
)
cd /d "%~dp0..\.."
"%GITBASH%" tools/release/publish-update.sh --notes-file tools/release/notes.txt %*
set "RESULT=%ERRORLEVEL%"
echo.
if "%RESULT%"=="0" (echo SELESAI.) else (echo GAGAL, kode %RESULT%. Lihat baris ERROR di atas. Log: app\build\update-release\publish.log)
pause
exit /b %RESULT%
