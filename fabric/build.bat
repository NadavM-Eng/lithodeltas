@echo off
rem ================================================================
rem  Build the Fabric mod jar: dist\lithodeltas-<version>.jar
rem  Windows version of fabric\build.sh, same steps:
rem    1. compile core\src + fabric\src (javac --release 25)
rem    2. copy resources and the default settings files
rem    3. pack the jar
rem  Libraries come from fabric\libraries.txt (read-only copies in the
rem  Modrinth App folder). Override the folders with these variables:
rem    MODRINTH_DIR  (default D:\Games\Modrinth App)
rem    MODS_DIR      (default the "River Delta V2 TEST" profile's mods)
rem    JDK_DIR       (default %USERPROFILE%\.jdks\openjdk-26)
rem  Run it with no arguments; add "nopause" to skip the final pause.
rem ================================================================
setlocal enabledelayedexpansion
cd /d "%~dp0.."

if not defined MODRINTH_DIR set "MODRINTH_DIR=D:\Games\Modrinth App"
if not defined MODS_DIR set "MODS_DIR=%MODRINTH_DIR%\profiles\River Delta V2 TEST\mods"
if not defined JDK_DIR set "JDK_DIR=%USERPROFILE%\.jdks\openjdk-26"

set "JAVAC=%JDK_DIR%\bin\javac.exe"
set "JARTOOL=%JDK_DIR%\bin\jar.exe"
if not exist "%JAVAC%" (
    echo No JDK found at %JDK_DIR%. Set JDK_DIR to a JDK 25 or newer.
    goto :fail
)

rem ---- version from fabric.mod.json ----
set "VERSION="
for /f "tokens=2 delims=:" %%V in ('findstr /c:"\"version\"" fabric\resources\fabric.mod.json') do (
    if not defined VERSION set "VERSION=%%V"
)
set "VERSION=!VERSION:"=!"
set "VERSION=!VERSION:,=!"
set "VERSION=!VERSION: =!"
if not defined VERSION (
    echo Could not read the version from fabric\resources\fabric.mod.json.
    goto :fail
)

rem ---- classpath from libraries.txt ----
set "CP="
for /f "usebackq eol=# tokens=1* delims=:" %%A in ("fabric\libraries.txt") do (
    if "%%A" == "meta" set "LIB=%MODRINTH_DIR%\meta\%%B"
    if "%%A" == "mods" set "LIB=%MODS_DIR%\%%B"
    if not exist "!LIB!" (
        echo Missing library: !LIB!
        goto :fail
    )
    if defined CP (set "CP=!CP!;!LIB!") else (set "CP=!LIB!")
)

rem ---- clean output ----
set "OUT=build\fabric\classes"
if exist build\fabric rmdir /s /q build\fabric
mkdir "%OUT%\lithodeltas\defaults\presets"
if not exist dist mkdir dist

rem ---- 1. compile ----
echo Compiling lithodeltas %VERSION% ...
rem Paths are quoted with forward slashes: the project folder has spaces.
> build\fabric\sources.txt (
    for /r core\src %%F in (*.java) do (
        set "SRC=%%F"
        echo "!SRC:\=/!"
    )
    for /r fabric\src %%F in (*.java) do (
        set "SRC=%%F"
        echo "!SRC:\=/!"
    )
)
> build\fabric\javac-args.txt echo -cp "!CP:\=/!"
"%JAVAC%" --release 25 -encoding UTF-8 -d "%OUT%" @build\fabric\javac-args.txt @build\fabric\sources.txt || goto :fail

rem ---- 2. resources and default settings ----
copy /y fabric\resources\*.json "%OUT%\" >nul || goto :fail
xcopy /e /i /q /y fabric\resources\data "%OUT%\data" >nul || goto :fail
xcopy /e /i /q /y fabric\resources\assets "%OUT%\assets" >nul || goto :fail
copy /y config\delta-lab.properties "%OUT%\lithodeltas\defaults\delta-lab.properties" >nul || goto :fail
copy /y config\mouths.properties "%OUT%\lithodeltas\defaults\world.properties" >nul || goto :fail
copy /y config\menu.properties "%OUT%\lithodeltas\defaults\menu.properties" >nul || goto :fail
copy /y config\presets\*.properties "%OUT%\lithodeltas\defaults\presets\" >nul || goto :fail

rem ---- 3. jar ----
"%JARTOOL%" cf "dist\lithodeltas-%VERSION%.jar" -C "%OUT%" . || goto :fail

echo Built dist\lithodeltas-%VERSION%.jar
if /i not "%~1" == "nopause" pause
exit /b 0

:fail
echo Build failed.
if /i not "%~1" == "nopause" pause
exit /b 1
