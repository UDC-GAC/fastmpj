# Common environment of the FastMPJ Java utilities. It is meant to be sourced (". fmpj-env.sh") from
# the scripts in this directory, not executed. It is the Unix counterpart of fmpj-env.bat.
#
# It sets and exports FMPJ_HOME (the Java runtime reads it from the environment) and defines:
#   fmpj_java  [ARGS]   runs the JVM with the FastMPJ class path, library path and the JVM options of
#                       "fmpjDaemonJvmOpts" (conf/runtime.properties), followed by ARGS
#   fmpj_javac [ARGS]   runs javac with the FastMPJ API in the class path, followed by ARGS
# Both replace the shell (exec), so nothing after them runs. A shell left waiting for the JVM would keep
# its standard streams open, which is not acceptable for a daemon that closes them on purpose (see fmpjd).
# The pieces are also available as JAVA_CMD, JAVAC_CMD, FMPJ_CLASSPATH, FMPJ_LIBRARY_PATH and
# FMPJ_JVM_OPTS, and FMPJ_NATIVE_ACCESS_OPT (--enable-native-access=ALL-UNNAMED if the JVM prints a warning without it, else empty).

if [ -z "$FMPJ_HOME" ]; then
	# $0 is the script that sourced this file, which may be reached through a symbolic link.
	FMPJ_HOME=$(cd "$(dirname "$(readlink -f "$0")")/.." && pwd) || exit 127
fi
export FMPJ_HOME

if [ ! -d "$FMPJ_HOME/lib" ]; then
	echo "FMPJ_HOME ($FMPJ_HOME) is not a FastMPJ installation: the lib directory was not found" >&2
	exit 127
fi

if [ -n "$JAVA_HOME" ]; then
	JAVA_CMD="$JAVA_HOME/bin/java"
	JAVAC_CMD="$JAVA_HOME/bin/javac"
else
	JAVA_CMD="java"
	JAVAC_CMD="javac"
fi

if ! command -v "$JAVA_CMD" >/dev/null 2>&1; then
	echo "java not found ($JAVA_CMD): set JAVA_HOME or add java to the PATH" >&2
	exit 127
fi

# jhwloc is only needed for CPU binding, so a missing jar is not an error.
FMPJ_CLASSPATH="$FMPJ_HOME/lib/mpj.jar:$FMPJ_HOME/lib/runtime.jar"
if [ -f "$FMPJ_HOME/lib/jhwloc.jar" ]; then
	FMPJ_CLASSPATH="$FMPJ_CLASSPATH:$FMPJ_HOME/lib/jhwloc.jar"
fi
FMPJ_LIBRARY_PATH="$FMPJ_HOME/lib"

# Only the part after the first '=' is the value, and the last definition wins, as in a Java properties
# file. Trailing blanks (and the CR of a file with DOS line ends) are removed. Without the key the
# default of the Java runtime applies (FMPJ_DAEMON_JVM_OPTS), but a key with no value means no options.
FMPJ_JVM_OPTS="-Xms64M -Xmx512M"
if grep -q '^[[:space:]]*fmpjDaemonJvmOpts[[:space:]]*[=:]' "$FMPJ_HOME/conf/runtime.properties" 2>/dev/null; then
	FMPJ_JVM_OPTS=$(sed -n 's/^[[:space:]]*fmpjDaemonJvmOpts[[:space:]]*[=:][[:space:]]*//p' \
		"$FMPJ_HOME/conf/runtime.properties" | tail -n 1 | sed 's/[[:space:]]*$//')
fi

# From Java 24 on, a JVM that loads a native library (the binding of the cores, the launchers of PBS/Torque and of MPI) warns unless
# --enable-native-access is given, and a JVM that does not know the option does not start. So the version is read from the file "release" of the JDK
# that JAVA_CMD belongs to (running java -version would take longer than the command), as the ranks do (JavaVersion), and if it cannot be known the
# option is not given. FMPJ_NATIVE_ACCESS_OPT is the option, or empty.
fmpj_java_major()
{
	_fmpj_java=$(command -v "$JAVA_CMD") || return 1
	_fmpj_java=$(readlink -f "$_fmpj_java") || return 1
	_fmpj_release="$(dirname "$(dirname "$_fmpj_java")")/release"
	[ -f "$_fmpj_release" ] || return 1
	_fmpj_version=$(sed -n 's/^JAVA_VERSION="\([^"]*\)".*/\1/p' "$_fmpj_release" | head -n 1)
	# 1.8.0_302 is 8, as Java numbered its versions until 9; 24-ea and 21.0.2 are 24 and 21
	case $_fmpj_version in
		1.*) _fmpj_version=${_fmpj_version#1.} ;;
	esac
	_fmpj_version=${_fmpj_version%%[!0-9]*}
	[ -n "$_fmpj_version" ] || return 1
	printf '%s\n' "$_fmpj_version"
}

FMPJ_NATIVE_ACCESS_OPT=
if _fmpj_major=$(fmpj_java_major) && [ "$_fmpj_major" -ge 24 ]; then
	FMPJ_NATIVE_ACCESS_OPT=--enable-native-access=ALL-UNNAMED
fi

# The option of the user wins: it is not repeated.
case " $FMPJ_JVM_OPTS " in
	*" --enable-native-access"*) ;;
	*)
		if [ -n "$FMPJ_NATIVE_ACCESS_OPT" ]; then
			FMPJ_JVM_OPTS="${FMPJ_JVM_OPTS:+$FMPJ_JVM_OPTS }$FMPJ_NATIVE_ACCESS_OPT"
		fi
		;;
esac

# POSIX sh has no arrays: the options of fmpjDaemonJvmOpts are split by the shell, but globbing is
# disabled so that an option such as -Xlog:gc* is not expanded.
fmpj_java()
{
	set -f
	# shellcheck disable=SC2086
	exec "$JAVA_CMD" $FMPJ_JVM_OPTS -cp "$FMPJ_CLASSPATH" "-Djava.library.path=$FMPJ_LIBRARY_PATH" "$@"
}

fmpj_javac()
{
	exec "$JAVAC_CMD" -cp "$FMPJ_HOME/lib/mpj.jar" "$@"
}
