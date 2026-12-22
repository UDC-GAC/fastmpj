@echo off
setlocal
call "%~dp0fmpj-env.bat"
if errorlevel 1 exit /b %errorlevel%

"%JAVA_CMD%" %FMPJ_JVM_OPTS% -cp "%FMPJ_CLASSPATH%" "-Djava.library.path=%FMPJ_LIBRARY_PATH%" es.udc.gac.fastmpj.runtime.FMPJ killjobs %*
exit /b %errorlevel%
