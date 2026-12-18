@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Avg Speed - Android Auto installer

echo.
echo  Avg Speed - Android Auto installer
echo  ---------------------------------------
echo.

set "PKG=com.imran.avgspeed"
set "ADB=platform-tools\adb.exe"

rem ---- 1. Find the APK in this folder -----------------------------------
set "APK="
for %%F in ("AvgSpeedAA*.apk" "app-debug*.apk") do if not defined APK set "APK=%%~F"
if not defined APK goto :noapk
echo  APK found: %APK%
echo.

rem ---- 2. Get adb (Google platform-tools) if not already here -----------
if exist "%ADB%" goto :haveadb
set "PTURL=https://dl.google.com/android/repository/platform-tools-latest-windows.zip"
echo  Downloading Android platform-tools [adb] from Google...
curl.exe -s -L --fail -o platform-tools.zip "%PTURL%"
if not errorlevel 1 goto :unzip
rem Some networks block Windows' certificate revocation check. Skip only that check.
echo  Retrying without the certificate revocation check...
curl.exe -s -L --fail --ssl-no-revoke -o platform-tools.zip "%PTURL%"
if not errorlevel 1 goto :unzip
echo  Retrying with PowerShell...
powershell -NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol='Tls12'; Invoke-WebRequest -UseBasicParsing -Uri '%PTURL%' -OutFile 'platform-tools.zip'"
if errorlevel 1 goto :dlfail

:unzip
powershell -NoProfile -ExecutionPolicy Bypass -Command "Expand-Archive -Force -LiteralPath 'platform-tools.zip' -DestinationPath '.'"
if errorlevel 1 goto :dlfail
del platform-tools.zip >nul 2>&1
if not exist "%ADB%" goto :dlfail
echo  Done.
echo.

:haveadb
rem ---- 3. Wait for the phone ---------------------------------------------
echo  1. Connect the phone to this PC with a USB cable.
echo  2. USB debugging must be ON in the phone's Developer options.
echo  3. When the phone asks "Allow USB debugging?", tick Always allow and tap Allow.
echo.
%ADB% start-server >nul 2>&1

:waitdev
set "STATE="
for /f "delims=" %%S in ('%ADB% get-state 2^>nul') do set "STATE=%%S"
if /i "%STATE%"=="device" goto :connected
if not defined STATE set "STATE=not detected"
echo  Waiting for the phone... status: %STATE%
timeout /t 3 /nobreak >nul
goto :waitdev

:connected
echo  Phone connected.
echo.

rem ---- 4. Install with Google Play recorded as the installer ------------
rem Update in place first, so journey logs and settings kept in the app survive.
echo  Installing. Watch the phone: vivo may ask you to confirm the install.
%ADB% install -r -i com.android.vending "%APK%"
if not errorlevel 1 goto :installed
echo.
echo  Updating in place did not work [usually a different signing key].
echo  Journey files already saved in Downloads\AvgSpeed are not affected,
echo  but logs kept only inside the app will be removed if you continue.
choice /c YN /m " Remove the old copy and install fresh"
if errorlevel 2 goto :fail
%ADB% uninstall %PKG% >nul 2>&1
%ADB% install -i com.android.vending "%APK%"
if errorlevel 1 goto :fail

:installed

echo.
echo  Installer check [should say installer=com.android.vending]:
%ADB% shell pm list packages -i %PKG%

echo.
echo  ===================================================================
echo   DONE. Now on the phone:
echo    a. Settings, search "Android Auto", open it.
echo    b. Tap "Version and permission info" 10 times, then OK.
echo    c. Tap the 3-dot menu, Developer settings, tick "Unknown sources".
echo    d. Back in Android Auto settings, open Customize launcher and
echo       make sure Avg Speed is ticked, if it is listed.
echo    e. Connect to the car and open Avg Speed on the car screen.
echo.
echo   For a new version later: put the new APK in this folder and run
echo   this file again. Do NOT install updates by tapping the APK.
echo  ===================================================================
echo.
pause
exit /b 0

:noapk
echo  Could not find the APK in this folder:
echo  %~dp0
echo  Put AvgSpeedAA-debug.apk next to this file and run it again.
goto :endfail

:dlfail
echo  Could not download adb automatically. Do it by hand:
echo   1. Open this link in your browser:
echo      https://dl.google.com/android/repository/platform-tools-latest-windows.zip
echo   2. Extract it into this folder, so a "platform-tools" folder sits
echo      next to this file:
echo      %~dp0
echo   3. Run this file again.
goto :endfail

:fail
echo.
echo  The install did not finish. Copy the text in this window and send it to Claude.

:endfail
echo.
pause
exit /b 1
