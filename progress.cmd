@echo off
rem Double-click to see how much of the shop is built.
cd /d "%~dp0"
node docs\progress.mjs
pause
