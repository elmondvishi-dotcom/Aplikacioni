@echo off
cd /d "%~dp0"
title Coordinator
java -cp battle.jar coordinator.CoordinatorMain %*
