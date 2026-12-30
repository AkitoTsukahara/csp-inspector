@echo off
setlocal EnableExtensions

if not defined JAVA_HOME (
  echo Set JAVA_HOME to JDK 21.
  exit /b 2
)
where cl.exe >nul 2>&1 || (
  echo Run the bridge probe in an x64 Microsoft developer command environment.
  exit /b 2
)

set "CSP_NATIVE_DESTINATION="
set "CARGO_BRIDGE_FEATURES=--features probe"
set "C_BRIDGE_FLAGS="
if "%~1"=="--emit-runtime" (
  if "%~2"=="" exit /b 2
  if not exist "%~f2\." exit /b 2
  if exist "%~f2\csp_probe.dll" exit /b 2
  set "CSP_NATIVE_DESTINATION=%~f2"
  set "CARGO_BRIDGE_FEATURES="
  set "C_BRIDGE_FLAGS=/DCSP_BRIDGE_RUNTIME_ONLY"
)

set "PROBE_DIR=%~dp0"
for %%D in ("%PROBE_DIR%..\..") do set "REPO_DIR=%%~fD"
set "BUILD_DIR=%TEMP%\csp-bridge-%RANDOM%-%RANDOM%"
mkdir "%BUILD_DIR%" || exit /b 2
set "BUILD_RESULT=1"

cargo rustc --manifest-path "%REPO_DIR%\Cargo.toml" --release --locked --offline --target-dir "%BUILD_DIR%" -p csp-jni %CARGO_BRIDGE_FEATURES% --lib -- --print native-static-libs 2>"%BUILD_DIR%\linker-libraries.txt"
if errorlevel 1 (
  type "%BUILD_DIR%\linker-libraries.txt"
  goto clean
)
if not defined CSP_NATIVE_DESTINATION cargo build --manifest-path "%REPO_DIR%\Cargo.toml" --release --locked --offline --target-dir "%BUILD_DIR%" -p csp-jni --features probe --bin csp-jni-probe-worker || goto clean
for /f "tokens=1,2,*" %%A in ('findstr /c:"native-static-libs:" "%BUILD_DIR%\linker-libraries.txt"') do set "RUST_SYSTEM_LIBS=%%C"
if not defined RUST_SYSTEM_LIBS (
  type "%BUILD_DIR%\linker-libraries.txt"
  goto clean
)

cl.exe /nologo /O2 /LD %C_BRIDGE_FLAGS% /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" /Fo"%BUILD_DIR%\probe_jni.obj" "%PROBE_DIR%probe_jni.c" "%BUILD_DIR%\release\csp_jni.lib" /Fe"%BUILD_DIR%\csp_probe.dll" /link %RUST_SYSTEM_LIBS% || goto clean
"%JAVA_HOME%\bin\javac.exe" -d "%BUILD_DIR%" "%PROBE_DIR%BridgeProbe.java" "%REPO_DIR%\src\main\java\dev\cspinspector\adapter\nativecore\RustBindings.java" || goto clean
if defined CSP_NATIVE_DESTINATION goto runtime
"%JAVA_HOME%\bin\java.exe" -cp "%BUILD_DIR%" BridgeProbe "%BUILD_DIR%\csp_probe.dll" "%BUILD_DIR%\release\csp-jni-probe-worker.exe" "%REPO_DIR%\fixtures\core\string-compilation.tsv" || goto clean
set "BUILD_RESULT=0"
goto clean

:runtime
"%JAVA_HOME%\bin\java.exe" -cp "%BUILD_DIR%" BridgeProbe "%BUILD_DIR%\csp_probe.dll" "%REPO_DIR%\fixtures\core\string-compilation.tsv" || goto clean
dumpbin /exports "%BUILD_DIR%\csp_probe.dll" > "%BUILD_DIR%\exports.txt" || goto clean
findstr /c:"Java_BridgeProbe_" /c:"csp_bridge_probe" "%BUILD_DIR%\exports.txt" >nul
if not errorlevel 1 goto clean
copy /b "%BUILD_DIR%\csp_probe.dll" "%CSP_NATIVE_DESTINATION%\csp_probe.dll" >nul || goto clean
set "BUILD_RESULT=0"

:clean
rmdir /s /q "%BUILD_DIR%"
exit /b %BUILD_RESULT%
