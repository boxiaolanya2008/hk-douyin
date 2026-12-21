@echo off
rem Windows wrapper for douyin_capture.py
setlocal
set PY=C:\Users\31702\AppData\Local\Python\bin\python.exe
if not exist "%PY%" set PY=python
"%PY%" "%~dp0douyin_capture.py" %*
endlocal
