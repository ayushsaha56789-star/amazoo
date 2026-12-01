@echo off
rem Double-click to start the whole shop on this computer. Ctrl+C or closing the window stops it.
cd /d "%~dp0"
where node >nul 2>nul || (
  echo Node.js is missing. Get it from https://nodejs.org and start again.
  pause
  exit /b 1
)
node infra\local\start.mjs %*
if errorlevel 1 pause
