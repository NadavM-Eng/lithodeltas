@echo off
rem ================================================================
rem  Delta Lab - double-click to start. Opens your browser.
rem  Close this window to stop the lab.
rem ================================================================
setlocal enabledelayedexpansion
cd /d "%~dp0"

set "JAR=%~dp0dist\delta-lab.jar"

rem If an update arrived while the lab was running, swap it in now
if exist "%~dp0dist\delta-lab.jar.new" (
    move /y "%~dp0dist\delta-lab.jar.new" "%JAR%" >nul
)
set "ROOT=%~dp0..\.."
set "JAVA="

rem 1) Java on PATH, if it is 17 or newer
where java >nul 2>nul
if !errorlevel! == 0 (
    java -cp "%JAR%" net.lithodeltas.lab.JavaCheck >nul 2>nul
    if !errorlevel! == 0 set "JAVA=java"
)

rem 2) JDKs downloaded by IntelliJ / CLion (%USERPROFILE%\.jdks)
if not defined JAVA (
    for /d %%D in ("%USERPROFILE%\.jdks\*") do (
        if not defined JAVA if exist "%%D\bin\java.exe" (
            "%%D\bin\java.exe" -cp "%JAR%" net.lithodeltas.lab.JavaCheck >nul 2>nul
            if !errorlevel! == 0 set "JAVA=%%D\bin\java.exe"
        )
    )
)

rem 3) Java runtimes downloaded by the Modrinth App
if not defined JAVA (
    for /d %%D in ("%APPDATA%\ModrinthApp\meta\java_versions\*") do (
        if not defined JAVA if exist "%%D\bin\java.exe" (
            "%%D\bin\java.exe" -cp "%JAR%" net.lithodeltas.lab.JavaCheck >nul 2>nul
            if !errorlevel! == 0 set "JAVA=%%D\bin\java.exe"
        )
    )
)

if not defined JAVA (
    echo Could not find Java 17 or newer.
    echo Install a JDK ^(for example from https://adoptium.net^) and run this again.
    pause
    exit /b 1
)

echo Using Java: !JAVA!
"!JAVA!" -jar "%JAR%" --root "%ROOT%"
pause
