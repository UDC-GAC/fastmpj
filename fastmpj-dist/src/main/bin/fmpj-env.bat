@echo off
rem Common environment of the FastMPJ Java utilities. It is meant to be called from the scripts in this
rem directory, not run on its own. It is the Windows counterpart of fmpj-env.sh.
rem
rem It sets FMPJ_HOME if it is not defined (the Java runtime reads it from the environment), and these
rem variables, which the calling script should keep local with setlocal:
rem   JAVA_CMD, JAVAC_CMD   the java and javac commands, not quoted
rem   FMPJ_CLASSPATH        class path of the FastMPJ utilities
rem   FMPJ_LIBRARY_PATH     directory with the native libraries
rem   FMPJ_JVM_OPTS         JVM options of "fmpjDaemonJvmOpts" (conf\runtime.properties)
rem It exits with 127 and a message in the standard error if the installation or java cannot be found.
rem
rem Blocks in parentheses are avoided on purpose: one that expands a path such as
rem "C:\Program Files (x86)" would be closed by the parenthesis of the path.

if defined FMPJ_HOME goto have_home
for %%i in ("%~dp0..") do set "FMPJ_HOME=%%~fi"
:have_home

if exist "%FMPJ_HOME%\lib\" goto have_lib
echo FMPJ_HOME (%FMPJ_HOME%) is not a FastMPJ installation: the lib directory was not found 1>&2
exit /b 127
:have_lib

set "JAVA_CMD=java"
set "JAVAC_CMD=javac"
if not defined JAVA_HOME goto have_java_cmd
set "JAVA_CMD=%JAVA_HOME%\bin\java"
set "JAVAC_CMD=%JAVA_HOME%\bin\javac"
:have_java_cmd

if defined JAVA_HOME if not exist "%JAVA_CMD%.exe" goto no_java
if not defined JAVA_HOME for %%i in (java.exe) do if "%%~$PATH:i"=="" goto no_java
goto have_java
:no_java
echo java not found (%JAVA_CMD%): set JAVA_HOME or add java to the PATH 1>&2
exit /b 127
:have_java

rem jhwloc is only needed for CPU binding, so a missing jar is not an error.
set "FMPJ_CLASSPATH=%FMPJ_HOME%\lib\mpj.jar;%FMPJ_HOME%\lib\runtime.jar"
if exist "%FMPJ_HOME%\lib\jhwloc.jar" set "FMPJ_CLASSPATH=%FMPJ_CLASSPATH%;%FMPJ_HOME%\lib\jhwloc.jar"
set "FMPJ_LIBRARY_PATH=%FMPJ_HOME%\lib"

rem Only the text after the first '=' or ':' is the value (the rest of the line is not split), and the
rem last definition wins, as in a Java properties file. Without the key the default of the Java runtime
rem applies (FMPJ_DAEMON_JVM_OPTS), but a key with no value means no options.
set "FMPJ_JVM_OPTS=-Xms64M -Xmx512M"
if exist "%FMPJ_HOME%\conf\runtime.properties" for /f "usebackq eol=# tokens=1* delims==: " %%a in ("%FMPJ_HOME%\conf\runtime.properties") do if "%%a"=="fmpjDaemonJvmOpts" set "FMPJ_JVM_OPTS=%%b"

rem From Java 24 on, a JVM that loads a native library (the binding of the cores, the launchers of PBS/Torque and of MPI) warns unless
rem --enable-native-access is given, and a JVM that does not know the option does not start. So the version is read from the file "release" of
rem the JDK that JAVA_CMD belongs to (running java -version would take longer than the command), as the ranks do (JavaVersion), and if it cannot
rem be known the option is not given. FMPJ_NATIVE_ACCESS_OPT is the option, or empty. The option of the user in fmpjDaemonJvmOpts is not repeated.
set "FMPJ_NATIVE_ACCESS_OPT="
set "FMPJ_JAVA_RELEASE="
if defined JAVA_HOME if exist "%JAVA_HOME%\release" set "FMPJ_JAVA_RELEASE=%JAVA_HOME%\release"
if not defined JAVA_HOME for %%i in (java.exe) do if not "%%~$PATH:i"=="" if exist "%%~dp$PATH:i..\release" set "FMPJ_JAVA_RELEASE=%%~dp$PATH:i..\release"
if not defined FMPJ_JAVA_RELEASE goto native_access_done
set "FMPJ_JAVA_VERSION="
for /f "usebackq tokens=2 delims==" %%v in (`findstr /b /c:"JAVA_VERSION=" "%FMPJ_JAVA_RELEASE%"`) do set "FMPJ_JAVA_VERSION=%%~v"
if not defined FMPJ_JAVA_VERSION goto native_access_done
set "FMPJ_JAVA_MAJOR="
for /f "tokens=1 delims=.-+_ " %%m in ("%FMPJ_JAVA_VERSION%") do set "FMPJ_JAVA_MAJOR=%%m"
set /a FMPJ_JAVA_MAJOR_N=0
set /a "FMPJ_JAVA_MAJOR_N=%FMPJ_JAVA_MAJOR%" 2>nul
if %FMPJ_JAVA_MAJOR_N% GEQ 24 set "FMPJ_NATIVE_ACCESS_OPT=--enable-native-access=ALL-UNNAMED"
:native_access_done

if not defined FMPJ_NATIVE_ACCESS_OPT goto native_access_opts_done
if defined FMPJ_JVM_OPTS goto native_access_have_opts
set "FMPJ_JVM_OPTS=%FMPJ_NATIVE_ACCESS_OPT%"
goto native_access_opts_done
:native_access_have_opts
set "FMPJ_JVM_OPTS_NO_NATIVE_ACCESS=%FMPJ_JVM_OPTS:--enable-native-access=%"
if not "%FMPJ_JVM_OPTS_NO_NATIVE_ACCESS%"=="%FMPJ_JVM_OPTS%" goto native_access_opts_done
set "FMPJ_JVM_OPTS=%FMPJ_JVM_OPTS% %FMPJ_NATIVE_ACCESS_OPT%"
:native_access_opts_done

exit /b 0
