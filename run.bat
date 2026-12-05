@echo off
cd /d "%~dp0"
if not exist out mkdir out
javac -d out src\com\ecotrack\*.java && java -cp out com.ecotrack.App %1
