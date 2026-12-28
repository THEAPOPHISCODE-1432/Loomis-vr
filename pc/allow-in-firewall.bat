@echo off
setlocal EnableExtensions
title Loomis Stream - allow PC screen stream through Windows Firewall

rem Adds one inbound rule for TCP port 47777 so the phone on the same network
rem can reach the Loomis stream. Needs administrator rights; run it once.

fltmc >nul 2>&1
if errorlevel 1 (
    echo Asking for administrator rights...
    powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
    exit /b
)

set "PORT=47777"
echo ============================================================
echo  Loomis Stream PC screen: Windows Firewall rule
echo ============================================================
echo.
netsh advfirewall firewall delete rule name="Loomis Stream PC screen stream" >nul 2>&1
netsh advfirewall firewall add rule name="Loomis Stream PC screen stream" dir=in action=allow protocol=TCP localport=%PORT% profile=any >nul
if errorlevel 1 (
    echo  Could not add the rule. Open Windows Defender Firewall -^> Advanced settings
    echo  and add an inbound rule for TCP port %PORT% yourself.
) else (
    echo  Done: incoming TCP port %PORT% is now allowed on private, domain and
    echo  public networks. This only opens the port the stream listens on.
    echo  Start the stream with start-pc-stream.bat.
    echo.
    echo  To remove the rule later, open Command Prompt as administrator and run:
    echo    netsh advfirewall firewall delete rule name="Loomis Stream PC screen stream"
)
echo.
pause
