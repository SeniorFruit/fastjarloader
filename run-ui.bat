@echo off
set JAVAEXE=C:\Program Files\Java\jdk-24\bin\java.exe

if not exist out\ui\MainFrame.class (
  echo Run build.bat first
  exit /b 1
)

"%JAVAEXE%" -cp out ui.MainFrame
