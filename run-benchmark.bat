@echo off
set JAVAEXE=C:\Program Files\Java\jdk-24\bin\java.exe

if not exist test-module\generated.jar (
  "%JAVAEXE%" -cp out bench.ModuleGenerator 200 test-module
)

"%JAVAEXE%" -cp out bench.BenchmarkMain test-module\generated.jar 30
