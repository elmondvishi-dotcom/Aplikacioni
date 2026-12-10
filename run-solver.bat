@echo off
REM Example: run-solver.bat player=alice
cd /d "%~dp0"
title Solver Service
java -cp battle.jar solver.SolverMain %*
