@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start-postman-demo.ps1" -OpenPostman
pause
