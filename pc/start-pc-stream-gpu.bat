@echo off
setlocal EnableExtensions
title Loomis Stream - PC screen stream (GPU)

rem ============================================================
rem  Loomis Stream PC screen sender, GPU version (Windows + ffmpeg)
rem
rem  Screen capture, scaling and H.264 encoding all happen on the
rem  graphics card: nothing is copied through system RAM and the
rem  CPU stays mostly free. Same H.264 stream and port as
rem  start-pc-stream.bat, so the phone app is unchanged.
rem
rem  Needs an AMD graphics card with the AMF runtime (RX 500 and
rem  newer). On other PCs use start-pc-stream.bat instead.
rem
rem  1. Run this file on the PC. It waits for the phone.
rem  2. On the phone: Loomis start screen -> "PC screen" card ->
rem     type the address printed below -> press Done on the keyboard.
rem  3. In VR: tap the monitor icon in the left tab bar ->
rem     "Open PC screen".
rem  Keep this window open while sharing. Closing it stops sharing.
rem ============================================================

rem ---- Settings: lower FPS / MAXW / MAXH / BITRATE if VR feels slow or choppy ----
set "PORT=47777"
set "FPS=60"
set "MAXW=1280"
set "MAXH=720"
set "BITRATE=8M"
rem How much video may arrive in a short burst. Smaller = steadier over Wi-Fi.
set "BUFSIZE=2M"
rem 1 = smooth refresh without keyframe pauses (lowest delay). Set to 0 only if the picture shows blocks.
set "INTRA=1"
rem Monitor to capture (0 = main display).
set "MONITOR=0"

rem ---- Find ffmpeg: next to this file first, then PATH, then WinGet's links folder ----
set "FFMPEG=ffmpeg"
if exist "%~dp0ffmpeg.exe" set "FFMPEG=%~dp0ffmpeg.exe"
if not "%FFMPEG%"=="ffmpeg" goto ffmpegcheck
if exist "%LOCALAPPDATA%\Microsoft\WinGet\Links\ffmpeg.exe" set "FFMPEG=%LOCALAPPDATA%\Microsoft\WinGet\Links\ffmpeg.exe"
:ffmpegcheck
"%FFMPEG%" -hide_banner -version >nul 2>nul
if not errorlevel 1 goto ffmpegok
echo.
echo  ffmpeg was not found on this PC. Loomis Stream needs it to capture and encode the screen.
echo.
where winget >nul 2>nul
if errorlevel 1 goto ffmpeginstallhelp
echo  You can install it now with winget ^(free, one time, takes about a minute^).
echo.
choice /c YN /n /m "Install ffmpeg now? [Y/N] "
if errorlevel 2 goto ffmpeginstallhelp
echo.
winget install --id Gyan.FFmpeg -e --accept-source-agreements --accept-package-agreements
if exist "%LOCALAPPDATA%\Microsoft\WinGet\Links\ffmpeg.exe" set "FFMPEG=%LOCALAPPDATA%\Microsoft\WinGet\Links\ffmpeg.exe"
"%FFMPEG%" -hide_banner -version >nul 2>nul
if not errorlevel 1 goto ffmpegok
:ffmpeginstallhelp
echo.
echo  Install ffmpeg once, then run this file again:
echo    - winget install Gyan.FFmpeg      ^(in a new terminal^), or
echo    - download a build from https://ffmpeg.org/download.html and put
echo      ffmpeg.exe next to this file ^(or add it to PATH^).
echo.
pause
exit /b 1
:ffmpegok

rem ---- Check that this ffmpeg and graphics card can do the GPU path ----
"%FFMPEG%" -hide_banner -filters 2>&1 | findstr /c:"vsrc_amf" >nul
if errorlevel 1 goto nogpu
"%FFMPEG%" -hide_banner -encoders 2>&1 | findstr /c:"h264_amf" >nul
if errorlevel 1 goto nogpu
goto gpuok
:nogpu
echo.
echo  This ffmpeg has no AMD GPU capture/encoder support, or the PC has no AMD graphics card.
echo  Use start-pc-stream.bat next to this file instead (works on every PC).
echo.
pause
exit /b 1
:gpuok

rem ---- Work out the output size and the intra-refresh rate from the desktop size ----
set "OW="
for /f "tokens=1,2,3" %%a in ('powershell -NoProfile -Command "Add-Type -AssemblyName System.Windows.Forms; $b=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $s=[Math]::Min([Math]::Min(%MAXW%/$b.Width, %MAXH%/$b.Height), 1); $ow=2*[Math]::Floor($b.Width*$s/2); $oh=2*[Math]::Floor($b.Height*$s/2); $ir=[Math]::Ceiling([Math]::Ceiling($ow/16)*[Math]::Ceiling($oh/16)/%FPS%); Write-Output ($ow.ToString() + ' ' + $oh + ' ' + $ir)"') do (set "OW=%%a" & set "OH=%%b" & set "IR=%%c")
if "%OW%"=="" set "OW=1280"
if "%OH%"=="" set "OH=720"
if "%IR%"=="" set "IR=60"

rem ---- Helper script that waits for the phone and then runs ffmpeg ----
if not exist "%~dp0pc-stream-gpu.ps1" (
    echo.
    echo  pc-stream-gpu.ps1 is missing. Keep it next to this file.
    echo.
    pause
    exit /b 1
)

rem ---- Refuse to start if the port is already taken ----
powershell -NoProfile -Command "if (Get-NetTCPConnection -LocalPort %PORT% -State Listen -ErrorAction SilentlyContinue) { exit 1 } else { exit 0 }"
if errorlevel 1 (
    echo.
    echo  Port %PORT% is already in use. Close the other Loomis Stream window
    echo  ^(or whatever is using the port^) and run this file again.
    echo.
    pause
    exit /b 1
)

echo ============================================================
echo  Loomis Stream PC screen stream (GPU)
echo ============================================================
echo.
echo  STEP 1 - On the phone, open Loomis and scroll to the
echo           "PC screen (same Wi-Fi)" card.
echo  STEP 2 - Type this address on the phone (phone and PC must be
echo           on the same Wi-Fi/router):
echo.
powershell -NoProfile -Command "$cfg = Get-NetIPConfiguration -ErrorAction SilentlyContinue | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' }; $seen = @(); foreach ($c in $cfg) { $ip = $c.IPv4Address.IPAddress | Where-Object { $_ -notlike '169.254.*' } | Select-Object -First 1; if ($ip) { $seen += $ip; Write-Output ('    ' + $ip + '   USE THIS ONE  (' + $c.InterfaceAlias + ')') } }; $others = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue | Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' -and $seen -notcontains $_.IPAddress }; if ($others) { Write-Output ''; Write-Output '    Other adapters (do not use these unless the one above fails):'; $others | ForEach-Object { Write-Output ('    ' + $_.IPAddress + '   (' + $_.InterfaceAlias + ')') } }; if (-not $seen -and -not $others) { Write-Output '    (no network address found - is Wi-Fi connected?)' }"
echo.
echo  Type the address exactly as printed above. The port %PORT% is added
echo  automatically; if you want to type it too, use: ADDRESS:%PORT%
echo.
echo  STEP 3 - Tap Done on the phone keyboard. The card should say
echo           "Saved. The PC stream window should show ...".
echo  STEP 4 - Start VR, tap the monitor icon (2nd from the top in
echo           the left tab bar), then tap "Open PC screen".
echo.
echo  Stream: %OW%x%OH% (desktop %MAXW%x%MAXH% max), %FPS% fps, up to %BITRATE% per second.
echo  Capture and encoding run on the graphics card (AMD AMF).
echo  Phone and PC must be on the same network (a 5 GHz Wi-Fi is best).
echo  If the phone says "No PC sharing" or "not reachable":
echo    - allow ffmpeg through Windows Firewall: right-click
echo      allow-in-firewall.bat next to this file, "Run as administrator"
echo    - set the Wi-Fi network to "Private" in Windows network settings
echo    - make sure the phone is on the same Wi-Fi (not mobile data / guest Wi-Fi)
echo.
echo  Keep this window open while sharing. Press Ctrl+C or close it to stop.
echo ------------------------------------------------------------

rem With INTRA=1 (helper option -Intra 1) the picture is refreshed piece by piece every second
rem instead of sending a big keyframe, so there is no pause or data spike once per second.
rem INTRA=0 sends a normal keyframe.
:loop
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0pc-stream-gpu.ps1" -Ffmpeg "%FFMPEG%" -Port %PORT% -Monitor %MONITOR% -Fps %FPS% -Width %OW% -Height %OH% -Bitrate %BITRATE% -Bufsize %BUFSIZE% -Intra %INTRA% -Ir %IR%
if errorlevel 1 (
    echo.
    echo  The GPU stream helper stopped unexpectedly. Starting it again in 3 seconds...
    echo  If this repeats, close this window and run start-pc-stream.bat instead.
    ping -n 4 127.0.0.1 >nul
    goto loop
)
