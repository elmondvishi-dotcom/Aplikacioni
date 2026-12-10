#!/bin/sh
# Compiles all services into out/ and packs them into battle.jar (copy that jar to every laptop).
set -e
cd "$(dirname "$0")"
rm -rf out
mkdir out
javac --release 17 -encoding UTF-8 -d out -sourcepath src \
  src/coordinator/CoordinatorMain.java \
  src/task/TaskServiceMain.java \
  src/solver/SolverMain.java \
  src/solver/SolverGui.java \
  src/score/ScoreServiceMain.java
jar cf battle.jar -C out .
echo "Build OK: battle.jar"
