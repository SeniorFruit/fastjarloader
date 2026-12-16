@echo off
set JDK=C:\Program Files\Java\jdk-24\bin

if not exist out mkdir out
if not exist build mkdir build
if not exist results mkdir results
if not exist dist mkdir dist

"%JDK%\javac.exe" --release 8 -encoding UTF-8 -Xlint:-options -d out src\loader\*.java src\bench\*.java src\ui\*.java
if errorlevel 1 goto :fail

"%JDK%\jar.exe" cfe build\app.jar ui.MainFrame -C out .
if errorlevel 1 goto :fail

echo BUILD_OK
exit /b 0

:fail
echo BUILD_FAILED
exit /b 1
