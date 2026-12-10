@echo off
REM Compiles all services into out\ and packs them into battle.jar (copy that jar to every laptop).
cd /d "%~dp0"
if exist out rmdir /s /q out
mkdir out
javac --release 17 -encoding UTF-8 -d out -sourcepath src ^
  src\coordinator\CoordinatorMain.java ^
  src\task\TaskServiceMain.java ^
  src\solver\SolverMain.java ^
  src\solver\SolverGui.java ^
  src\score\ScoreServiceMain.java
if errorlevel 1 (
  echo BUILD FAILED
  exit /b 1
)
jar cf battle.jar -C out .
echo Build OK: battle.jar
