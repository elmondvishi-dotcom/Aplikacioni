@echo off
cd /d "%~dp0"
title Task Service
java -cp battle.jar task.TaskServiceMain %*
