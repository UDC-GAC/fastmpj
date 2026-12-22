@echo off
setlocal
call "%~dp0fmpj-env.bat"
if errorlevel 1 exit /b %errorlevel%

"%JAVAC_CMD%" -cp "%FMPJ_HOME%\lib\mpj.jar" %*
exit /b %errorlevel%
