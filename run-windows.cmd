@echo off
setlocal
echo Starting Kwanwoo APP from source with Gradle...
call "%~dp0gradlew.bat" -p "%~dp0." :windowsApp:run --console=plain
if errorlevel 1 (
    echo The Windows development build failed. Check the Gradle output above.
    pause
    exit /b 1
)
