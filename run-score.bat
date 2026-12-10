@echo off
cd /d "%~dp0"
title Score Service
java -cp battle.jar score.ScoreServiceMain %*
