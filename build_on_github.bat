@echo off
chcp 65001 >nul
echo ===================================================================
echo   Mouse Link Android - GitHub Actions APK Builder
echo ===================================================================
echo.
where git >nul 2>nul
if %ERRORLEVEL% neq 0 (
    echo [!] Git is not in PATH. Install Git or use GitHub Desktop to push this folder.
    pause
    exit /b 1
)

cd /d "%~dp0"
if not exist ".git" (
    git init
    git branch -M main
)
git add .
git commit -m "feat: Mouse Link Android v2.0 companion app" 2>nul
set /p REPO_URL="Enter your GitHub repository URL (e.g. https://github.com/user/MouseLinkAndroid.git): "
if "%REPO_URL%"=="" (
    echo Aborted: No repository URL provided.
    pause
    exit /b 1
)
git remote remove origin 2>nul
git remote add origin %REPO_URL%
git push -u origin main
echo.
echo Check Actions / Releases tab in your GitHub repository for MouseLink-Android-v2.0-debug.apk!
pause
