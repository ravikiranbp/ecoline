@echo off
rem Windows launcher: runs start.sh with Git Bash (PowerShell and cmd cannot run .sh files directly).
setlocal
set "BASH="
for %%P in (
  "%ProgramFiles%\Git\bin\bash.exe"
  "%ProgramFiles(x86)%\Git\bin\bash.exe"
  "%LocalAppData%\Programs\Git\bin\bash.exe"
) do if not defined BASH if exist %%P set "BASH=%%~P"
if not defined BASH (
  for /f "delims=" %%G in ('where git 2^>nul') do if not defined BASH if exist "%%~dpG..\bin\bash.exe" set "BASH=%%~dpG..\bin\bash.exe"
)
if not defined BASH (
  echo Git Bash was not found. Install Git for Windows from https://git-scm.com/download/win and try again.
  exit /b 1
)
cd /d "%~dp0"
"%BASH%" ./start.sh %*
set "CODE=%ERRORLEVEL%"
if not "%CODE%"=="0" (
  echo.
  echo EuroLine stopped with an error ^(exit code %CODE%^). Logs are in the .run folder.
  pause
)
exit /b %CODE%
