@echo off
chcp 65001 >nul
setlocal EnableExtensions
cd /d "%~dp0"
if /i "%~1"=="--check-java" goto check_java_only

where adb >nul 2>nul
if errorlevel 1 if defined ANDROID_SDK_ROOT call :add_adb "%ANDROID_SDK_ROOT%"
where adb >nul 2>nul
if errorlevel 1 if defined ANDROID_HOME call :add_adb "%ANDROID_HOME%"
where adb >nul 2>nul
if errorlevel 1 call :add_adb "%LOCALAPPDATA%\Android\Sdk"
where adb >nul 2>nul
if errorlevel 1 call :add_adb "D:\Android\sdk"
where adb >nul 2>nul
if errorlevel 1 (
  echo [ERROR] adb not found. Install Android SDK Platform Tools.
  exit /b 1
)

set "JAVA_OK="
if defined JAVA_HOME call :check_java "%JAVA_HOME%"
if not defined JAVA_OK call :check_java "%ProgramFiles%\Android\Android Studio\jbr"
if not defined JAVA_OK call :check_java "%LOCALAPPDATA%\Programs\Android Studio\jbr"
if not defined JAVA_OK call :find_java "%ProgramFiles%\Java\jdk-*"
if not defined JAVA_OK call :find_java "%ProgramFiles%\Eclipse Adoptium\jdk-*"
if not defined JAVA_OK call :find_java "%ProgramFiles%\Microsoft\jdk-*"
if not defined JAVA_OK (
  echo [ERROR] Java 21 or newer not found. Install Android Studio or JDK 21+.
  exit /b 1
)

if not exist "node_modules\" (
  call npm install
  if errorlevel 1 exit /b 1
)
call npm run build
if errorlevel 1 exit /b 1
call npx cap sync android
if errorlevel 1 exit /b 1

adb start-server >nul
if errorlevel 1 exit /b 1
set "DEVICE="
for /f "skip=1 tokens=1,2" %%A in ('adb devices') do if "%%B"=="device" set "DEVICE=%%A"
if not defined DEVICE (
  echo [ERROR] No authorized Android device found. Enable USB debugging and accept the phone prompt.
  exit /b 1
)

pushd "android"
call gradlew.bat installDebug
if errorlevel 1 (
  popd
  exit /b 1
)
popd

adb -s "%DEVICE%" shell monkey -p tw.gis.natureapp -c android.intent.category.LAUNCHER 1 >nul
if errorlevel 1 exit /b 1
echo [OK] 物種辨識 is running on %DEVICE%.
exit /b 0

:check_java_only
set "JAVA_OK="
call :find_java "%~2"
if defined JAVA_OK goto java_found
echo [ERROR] Java 21 or newer not found in %~2.
exit /b 1

:java_found
echo [OK] Java %JAVA_VERSION% at %JAVA_HOME%.
exit /b 0

:add_adb
if exist "%~1\platform-tools\adb.exe" (
  set "ANDROID_SDK_ROOT=%~1"
  set "ANDROID_HOME=%~1"
  set "PATH=%~1\platform-tools;%PATH%"
)
exit /b 0

:check_java
if not exist "%~1\bin\java.exe" exit /b 0
if not exist "%~1\release" exit /b 0
set "JAVA_VERSION="
for /f "tokens=2 delims==" %%V in ('findstr /b "JAVA_VERSION=" "%~1\release"') do if not defined JAVA_VERSION set "JAVA_VERSION=%%~V"
if not defined JAVA_VERSION exit /b 0
for /f "tokens=1,2 delims=." %%A in ("%JAVA_VERSION%") do (
  set "JAVA_MAJOR=%%A"
  if "%%A"=="1" set "JAVA_MAJOR=%%B"
)
set /a JAVA_MAJOR=JAVA_MAJOR 2>nul
if %JAVA_MAJOR% GEQ 21 (
  set "JAVA_HOME=%~1"
  set "JAVA_OK=1"
)
exit /b 0

:find_java
for /f "delims=" %%J in ('dir /b /ad "%~1" 2^>nul') do if not defined JAVA_OK call :check_java "%~dp1%%J"
exit /b 0
