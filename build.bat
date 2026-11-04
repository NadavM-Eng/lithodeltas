@echo off
rem ================================================================
rem  Rebuild dist\delta-lab.jar from the Java sources (needs a JDK 17+).
rem  Only needed after changing .java or web files. Same steps as build.sh.
rem ================================================================
setlocal enabledelayedexpansion
cd /d "%~dp0"

set "JDK_BIN="
where javac >nul 2>nul
if !errorlevel! == 0 set "JDK_BIN=."

if not defined JDK_BIN (
    for /d %%D in ("%USERPROFILE%\.jdks\*") do (
        if not defined JDK_BIN if exist "%%D\bin\javac.exe" set "JDK_BIN=%%D\bin"
    )
)

if not defined JDK_BIN (
    echo No JDK found. Install one or add javac to PATH.
    pause
    exit /b 1
)

if "!JDK_BIN!" == "." (
    set "JAVAC=javac"
    set "JARTOOL=jar"
) else (
    set "JAVAC=!JDK_BIN!\javac.exe"
    set "JARTOOL=!JDK_BIN!\jar.exe"
)

if exist build rmdir /s /q build
mkdir build\classes
if not exist dist mkdir dist

dir /s /b core\src\*.java lab\src\*.java > build\sources.txt
"!JAVAC!" --release 17 -encoding UTF-8 -d build\classes @build\sources.txt || (pause & exit /b 1)

mkdir build\classes\web
copy /y lab\web\* build\classes\web\ >nul
echo Main-Class: net.lithodeltas.lab.DeltaLab> build\manifest.txt
"!JARTOOL!" cfm dist\delta-lab.jar build\manifest.txt -C build\classes . || (pause & exit /b 1)

echo Built dist\delta-lab.jar
pause
