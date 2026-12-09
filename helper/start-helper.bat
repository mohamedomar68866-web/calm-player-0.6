@echo off
title Calm Player - download helper
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0helper.ps1"
pause
