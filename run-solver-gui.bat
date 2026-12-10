@echo off
REM Graphical Solver. Example: run-solver-gui.bat player=alice
REM The console window stays open and shows the same logs as the GUI's activity panel.
cd /d "%~dp0"
title Solver GUI
java -cp battle.jar solver.SolverGui %*
