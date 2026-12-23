@echo off
where pyw >nul 2>nul && (start "" pyw -3 "%~dp0launcher.py" %*) || (start "" pythonw "%~dp0launcher.py" %*)
