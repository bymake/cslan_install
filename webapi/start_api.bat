@echo off
rem 启动可选 WebAPI（默认 0.0.0.0:8090，配置见 config.json）
cd /d "%~dp0"
python server.py
pause