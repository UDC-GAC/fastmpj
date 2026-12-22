@echo off
setlocal
call "%~dp0fmpj-env.bat"
if errorlevel 1 exit /b %errorlevel%

rem The daemon is created through WMI (see fmpjd.vbs) instead of with start /b: sshd runs each session in
rem a job object that kills every process started from it when the session ends, which would stop the
rem daemon as soon as the ssh command that boots it returns. WMI creates the process outside that job.
cscript //nologo "%~dp0fmpjd.vbs" "/Class:es.udc.gac.fastmpj.runtime.FMPJ daemon %*"
exit /b %errorlevel%
