@echo off
setlocal
cd /d "%~dp0"

rem Compile src to bin (Java 8 compatible, as in .classpath) and copy resources.

if not exist bin mkdir bin
if exist "%TEMP%\csv5963_sources.txt" del "%TEMP%\csv5963_sources.txt"
rem javac argument files treat backslashes as escapes, so convert them to slashes.
setlocal enabledelayedexpansion
for /r src %%f in (*.java) do (
    set "p=%%f"
    echo "!p:\=/!">> "%TEMP%\csv5963_sources.txt"
)
endlocal

javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options -d bin @"%TEMP%\csv5963_sources.txt"
if errorlevel 1 (
    echo Build failed.
    del "%TEMP%\csv5963_sources.txt"
    exit /b 1
)
del "%TEMP%\csv5963_sources.txt"

robocopy src bin /E /XF *.java *.class /NFL /NDL /NJH /NJS /NP
if errorlevel 8 (
    echo Resource copy failed.
    exit /b 1
)

echo Build succeeded: bin
exit /b 0
