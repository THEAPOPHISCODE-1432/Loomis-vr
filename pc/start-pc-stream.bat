@echo off
setlocal EnableExtensions
title Loomis Stream - PC screen stream

rem ============================================================
rem  Loomis Stream PC screen sender (Windows + ffmpeg)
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
rem Burst limit: how much video may arrive in a short burst. Smaller = steadier, smoother over Wi-Fi.
set "BUFSIZE=2M"
rem 1 = smooth refresh without keyframe pauses (lowest delay). Set to 0 only if the picture shows blocks.
set "INTRA=1"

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

rem ---- Encoder options ----
rem With INTRA=1 the picture is refreshed piece by piece every second instead of sending a big
rem keyframe, so there is no pause or data spike once per second. INTRA=0 sends a normal keyframe.
set "X264=repeat-headers=1:sliced-threads=1:sync-lookahead=0:rc-lookahead=0:vbv-init=0.5"
if not "%INTRA%"=="1" goto keyframes
set "X264=%X264%:intra-refresh=1:keyint=%FPS%"
set "GOP="
goto gopready
:keyframes
set "GOP=-g %FPS% -keyint_min %FPS%"
:gopready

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
echo  Loomis Stream PC screen stream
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
echo  Stream: %MAXW%x%MAXH% max, %FPS% fps, up to %BITRATE% per second.
echo  Phone and PC must be on the same network (a 5 GHz Wi-Fi is best).
echo  If the phone says "No PC sharing" or "not reachable":
echo    - allow ffmpeg through Windows Firewall: right-click
echo      allow-in-firewall.bat next to this file, "Run as administrator"
echo    - set the Wi-Fi network to "Private" in Windows network settings
echo    - make sure the phone is on the same Wi-Fi (not mobile data / guest Wi-Fi)
echo.
echo  Keep this window open while sharing. Press Ctrl+C or close it to stop.
echo ------------------------------------------------------------

:loop
echo.
echo Waiting for the phone to connect on port %PORT% ...
echo Press Ctrl+C or close this window to stop.
echo.
"%FFMPEG%" -hide_banner -loglevel warning -nostdin ^
  -fflags nobuffer -flags low_delay ^
  -f gdigrab -framerate %FPS% -draw_mouse 1 -i desktop ^
  -vf "scale=w='min(iw,%MAXW%)':h='min(ih,%MAXH%)':force_original_aspect_ratio=decrease:flags=fast_bilinear,scale=trunc(iw/2)*2:trunc(ih/2)*2" ^
  -c:v libx264 -preset ultrafast -tune zerolatency -profile:v baseline -pix_fmt yuv420p ^
  -b:v %BITRATE% -maxrate %BITRATE% -bufsize %BUFSIZE% %GOP% -bf 0 ^
  -x264-params "%X264%" ^
  -flush_packets 1 -f h264 "tcp://0.0.0.0:%PORT%?listen=1&tcp_nodelay=1"
if errorlevel 1 (
    echo.
    echo Phone disconnected or stream stopped. Waiting for the next connection...
) else (
    echo Phone disconnected. Waiting for the next connection...
)
rem Small pause so a quick reconnect does not spin the CPU.
ping -n 3 127.0.0.1 >nul
goto loop
