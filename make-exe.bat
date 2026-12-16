@echo off
call build.bat
if errorlevel 1 exit /b 1

set JDK=C:\Program Files\Java\jdk-24\bin

if exist build\runtime rmdir /s /q build\runtime
"%JDK%\jlink.exe" --add-modules java.base,java.desktop,jdk.management,jdk.compiler,jdk.unsupported,java.logging --output build\runtime
if errorlevel 1 goto :fail

if exist dist\FastLoaderDemo rmdir /s /q dist\FastLoaderDemo
"%JDK%\jpackage.exe" --type app-image --input build --main-jar app.jar --runtime-image build\runtime --name FastLoaderDemo --dest dist
if errorlevel 1 goto :fail

echo EXE_OK
exit /b 0

:fail
echo EXE_FAILED
exit /b 1
