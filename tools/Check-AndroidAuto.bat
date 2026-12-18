@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Avg Speed - Android Auto check

set "ADB=platform-tools\adb.exe"
set "PKG=com.imran.avgspeed"
set "AA=com.google.android.projection.gearhead"

if not exist "%ADB%" goto :noadb

echo.
echo  Connect the phone by USB [USB debugging ON]. Waiting for the phone...
%ADB% wait-for-device

echo  Restarting Android Auto so it reloads its app list...
%ADB% shell am force-stop %AA%
%ADB% logcat -c

echo.
echo  ===================================================================
echo   NOW, on the phone: open Android Auto settings, then open
echo   Customize launcher. Wait 5 seconds, then come back here.
echo  ===================================================================
echo.
pause

call :report > aa-check.txt 2>&1
type aa-check.txt
echo.
echo  ===================================================================
echo   Report saved as aa-check.txt in this folder.
echo   Copy all the text above, or send the aa-check.txt file, to Claude.
echo  ===================================================================
echo.
pause
exit /b 0

:report
echo === Phone model and Android version
%ADB% shell getprop ro.product.model
%ADB% shell getprop ro.build.version.release
echo.
echo === Android Auto version
%ADB% shell "dumpsys package %AA% | grep -m1 versionName"
echo.
echo === App install source
%ADB% shell pm list packages -i %PKG%
%ADB% shell "dumpsys package %PKG% | grep -iE 'installer|initiating|originating|versionName|pkgFlags'"
echo.
echo === Car app services Android can see
%ADB% shell cmd package query-services --brief -a androidx.car.app.CarAppService
echo.
echo === Android Auto log lines about Avg Speed
%ADB% shell "logcat -d | grep -iE 'avgspeed|unknown.?source|untrusted|not.?trusted|allowlist|whitelist' | tail -n 150"
exit /b 0

:noadb
echo  adb not found. Put this file in the same folder as
echo  Install-to-AndroidAuto.bat and run that one first.
echo.
pause
exit /b 1
