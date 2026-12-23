# Migrating from FastMPJ 1.0_7 to 2.0.0

FastMPJ 2.0.0 is the first public release. Most programs and scripts of 1.0_7 keep working, but a few
things changed in ways that stop a build or a job, and one of them (the daemons) changes how a cluster has to
be set up. This page lists them by what they do to you. The [CHANGELOG](../CHANGELOG.md) has every change, with
more detail. (The version 1.0_7 is `1.0.7` in the [Semantic Versioning](https://semver.org) numbers that
2.0.0 starts to use.)

## What you have to do

| If you... | Then |
|---|---|
| run jobs with `fmpjrun` on one node | Install Java 11 or later and use the new distribution; your command lines work as they are. |
| run jobs on several nodes | Stop the old daemons, start the new ones, and give them the shared secret: [daemons](#daemons-and-security). |
| use `-dev iodev` | Use `-dev niodev`: `iodev` and its `JFS.jar` have been removed. |
| use `ibvdev`, `mpidev` or the legacy devices | Build the native libraries: the distribution has no `.so` files ([installing](#installing)). |
| have programs that use the `mpi` package | Compile them again; [six things](#programs) may not compile. |
| use the classes `xxdev.*` or `examples.*` directly | Their packages are now `es.udc.gac.fastmpj.xxdev` and `es.udc.gac.fastmpj.examples`. |
| have scripts around `fmpjrun`, `fmpjdboot`... | Check the [exit codes](#commands-and-scripts) and the host file. |
| have your own `collectives.properties` | It is checked now: [configuration](#configuration). |

## What keeps working

- **The commands and their options**, including the short and double-dash forms that 1.0_7 accepted: `-n`,
  `--np`, `-dp`, `-p`, `-wd`, `--wdir`, `-to`, `-rr`, `-fu`, `-dmap`, `-dbind`, `-v` and `-V` are all still
  accepted. `fmpjrun -np 4 -dev niodev -cp app.jar -class my.App` is the same command.
- **The device names** `niodev`, `smdev`, `mpidev`, `ibvdev`, and the other legacy ones (`mxdev`, `mxmdev`,
  `psmdev`, `ugnidev`) that are kept in the source.
- **The configuration files** `runtime.properties`, `niodev.properties` and `collectives.properties`: every key
  of 1.0_7 is still a valid key, and the files only need the keys that you change.
- **The API of the `mpi` package** (mpiJava 1.2), except the points below. [api-coverage.md](api-coverage.md)
  says what is and is not implemented.

## Installing

- **Java 11 or later.**
- **No native binaries.** 1.0_7 shipped `libibvdev.so`, `libmpidev.so`, `libmxmdev-*.so`... 2.0.0 does not: you
  build the ones that you need with CMake on your system, see [native-build.md](native-build.md). Without
  them, `-dev ibvdev` fails with `UnsatisfiedLinkError: no ibvx in java.library.path`. `niodev` and `smdev`
  need nothing.
- **`FMPJ_HOME` is no longer required.** The scripts find the installation from their own location, also
  through symbolic links. Set it if you want another installation than the one of the script.
- **jhwloc** (CPU binding) is optional now, version 1.1.1, and needs hwloc 2.0 or later. Without `-cpu-bind`
  and `-display-binding` it is not used. Without jhwloc, a job with `-cpu-bind core` does not start, and
  `-display-binding` alone only prints a warning.
- **The build is Maven** (it was Ant): `mvn -B clean verify`, see the [README](../README.md).
- `fmpjrun` and `fmpjexec` no longer add `mpj-test.jar` to the class path. `mpj-examples.jar` is still always
  there, and its classes are in `es.udc.gac.fastmpj.examples` (`-class examples.HelloWorld` of old guides
  becomes `-class es.udc.gac.fastmpj.examples.HelloWorld`).
- Removed: the `iodev` device and `JFS.jar`, `bin/wmiconf.bat` (it changed the firewall, DCOM and UAC settings
  of the machine and deleted the WMI repository; [launchers.md](launchers.md#windows-wmi-and-ssh) says what to
  configure instead), and `conf/runtime_win.properties` (`runtime.properties` is read on every system).

## Programs

These 1.0_7 constructions do not compile with 2.0.0. The first four are points where 1.0_7 differed from
mpiJava 1.2, which 2.0.0 follows, so a program written for mpiJava needs fewer changes than one written for
1.0_7. The last two are the renamed packages.

| 1.0_7 | 2.0.0 | Error that you get |
|---|---|---|
| `extends User_Function` | `extends User_function` | `cannot find symbol` |
| `comm.Get_attr(MPI.TAG_UB)` | `comm.Attr_get(MPI.TAG_UB)` (`TAG_UB`, `HOST`, `IO` and `WTIME_IS_GLOBAL` are `int` constants now) | `int cannot be converted to Keyval` |
| `Comm.Errorhandler_set(h)`, `Comm.Errorhandler_get()` (static) | `comm.Errorhandler_set(h)`, `comm.Errorhandler_get()` (instance methods) | `non-static method ... cannot be referenced from a static context` |
| `comm.Barrier()`, `comm.Bcast(...)`, and every collective, on a variable of type `Comm` | declare the variable as `Intracomm` (`MPI.COMM_WORLD` already is one, and so are `Cartcomm` and `Graphcomm`) | `cannot find symbol` |
| `import xxdev.*;` | `import es.udc.gac.fastmpj.xxdev.*;` | `package xxdev does not exist` |
| `examples.HelloWorld` | `es.udc.gac.fastmpj.examples.HelloWorld` | `package examples does not exist` |

These compile and behave differently:

- **`Create_cart` and `Create_graph`** return the null communicator to the processes that are not in the grid,
  as mpiJava 1.2 says, and not a Java `null`: `if(grid == null)` is never true, use `grid.Is_null()`.
- **`MPI.Buffer_attach`** throws an `MPIErrBuffer` if a buffer is attached already, or if the buffer is `null`:
  detach the first one before. `MPI.Buffer_detach()` returns the array that was attached.
- **`Comm.Abort(code)`** ends the whole job at once, without `MPI.Finalize`, with `code` as the exit status of
  `fmpjrun`. Before, it waited for the other processes.
- **`MPI.ERRORS_ARE_FATAL` and `MPI.ERRORS_RETURN`** are never `null`, not even before `MPI.Init`.
- **`Request.Testsome`** returns `null` when no request of the array is active, as `Waitsome` does; it
  returned an array of length zero, which it still returns when some are active and none has completed. A loop
  such as `while(Request.Testsome(r).length == 0)` has to check for `null` first.
- **After `MPI.Finalize`**, `MPI.Initialized()` still returns `true`, and `MPI.Init` throws an `MPIErrOther`
  instead of starting the library again.
- **The attribute `MPI.IO`** is `MPI.ANY_SOURCE`, because every process can do I/O; it was the rank of the
  calling process.
- Datatypes, user-defined reductions on derived datatypes, `MPI.LB` and `Pack_size` follow mpiJava 1.2 and
  MPI-1.3 more closely; the [CHANGELOG](../CHANGELOG.md) has the details.

If you used the device layer directly (`xxdev`): the package is renamed, `Device.peek()` and `Device.ipeek()`
are gone (nothing used them), and `Device` has the new `createContext` and `freeContext`.

## Commands and scripts

- **Exit status.** The commands end with 0 if all went well, 1 if the operation failed, 2 if the command line
  is wrong, and 3 if the installation or `runtime.properties` cannot be used (the scripts give 127 if there
  is no `java`). `-h` and `-v` give 0 (they gave 255). **`fmpjrun` and `fmpjexec` end with the exit code of the
  first rank that fails**, as `mpirun` does; they gave 0 whatever the ranks did, so a script that ignored the
  status now sees failures. The runtime prints one line such as `Job aborted: rank 1 on host n1 exited with
  code 3; terminating the remaining 3 processes` and stops the other ranks.
- **Unknown options are an error** in every command, with status 2. The two exceptions are `fmpjrun` and
  `fmpjexec`: what they do not recognize before `-class` or `-jar` goes to the JVM, so a typo comes back as the
  JVM's `Unrecognized option: -zzz` and status 1.
- **The host file.** No command reads a file called `machines` unless you name it with `-hostfile`.
  `fmpjdboot`, `fmpjdallexit`, `fmpjdtrace` and `fmpjdkilljobs` used it by default and now exit with status 2
  without `-hostfile` (under a job scheduler the nodes come from the allocation). `fmpjrun` and `fmpjexec`
  without `-hostfile` run on this machine only, as before; their help said otherwise.
  See [launchers.md](launchers.md#the-host-file).
- **The help** of every command has been rewritten and is generated from the definition of the options, so a
  script that reads its text will break.
- **`bin/fmpj-env` is now `bin/fmpj-env.sh`**, and it is sourced, not executed. A script of yours that sourced
  the old name has to change.
- **`fmpjd` ignores `SIGHUP`**, so a daemon started from a terminal or an ssh session survives it (it used to
  stop with the session, and kill its jobs).
- **`fmpjrun-ext` is a bash script** that `mpirun` can run directly.
- The default port of the daemons is 11030 everywhere (it was 10000 where the property was missing), and the
  JVM options of the daemons and the commands default to `-Xms64M -Xmx512M`.

## Daemons and security

**The protocol of the daemons has been replaced, and the old and the new do not talk to each other.** The
2.0.0 commands recognize a 1.0_7 daemon that is still running on a node and say so: `fmpjdscan` ends with
status 3 and `fmpjd on port N refused this client: what answered is a daemon of FastMPJ 1.0_7 ...`, `fmpjexec`
says `The daemon at machine <M> and port <N> cannot be used: ...`, and `fmpjdboot` says `Starting fmpjd in port
N...is not possible! (what answered is a daemon of FastMPJ 1.0_7 ...)`. A 1.0_7 daemon stops itself when it
gets a connection that it does not understand, so the first command that finds it stops it, and the next one
(run `fmpjdboot` again) starts the daemon of this version. You can also stop the old daemons yourself first,
with the 1.0_7 `fmpjdexit` on every node.

The reason is security: a 1.0_7 daemon listened on every interface with no authentication, read Java
serialized objects, and ran whatever command line it was sent, so anyone who could reach its port could run
programs as its user. In 2.0.0:

- **A daemon only serves clients that know a shared secret**, a file of the user (`~/.fastmpj/secret`). With a
  home directory shared between the nodes there is nothing to do, and ssh on Linux sends it by itself. For SLURM,
  Grid Engine, PBS/TORQUE, WMI, ssh on Windows and manual daemons, **every node needs a copy of the same
  file**: [launchers.md](launchers.md#the-secret).
- A daemon serves its user only, can be bound to one address (`fmpjDaemonBind`), and limits connections.
  [security.md](security.md) says what that protects and what it does not.
- A job belongs to the connection that started it, and a lost client or node is detected by heartbeats.
- A daemon refuses `smdev` jobs (`smdev` always runs on the node of the command).
- The daemons use their own `JAVA_HOME` and `FMPJ_HOME` to start the ranks, so the nodes do not have to
  have the same installation paths as the node that launches.

## Configuration

- **`runtime.properties`**: new keys `fmpjLogLevel`, `fmpjLogDir`, `fmpjSecretFile`, `fmpjDaemonBind`,
  `fmpjDaemonTimeout`, `fmpjDaemonMaxConnections`, `fmpjMaxParallel` and `fmpjHeartbeatInterval`
  ([launchers.md](launchers.md#settings-of-the-daemons)). `fmpjDebug=true` is still accepted and means
  `fmpjLogLevel=debug`. A value that is not valid is an error that names the key, the value and the file.
- **The defaults are inside the jars**: a file in `$FMPJ_HOME/conf` only needs the keys that you change, and
  the core no longer needs `FMPJ_HOME` to read `collectives.properties`, `niodev.properties` or
  `mxdev.properties`.
- **`collectives.properties` is checked when `MPI.Init` runs**: a key that is not one of an operation, a value
  that is not an integer and an algorithm that the operation does not have were silently ignored or replaced,
  and are errors now ([collectives-tuning.md](collectives-tuning.md#changing-them)). The files of 1.0_7 are
  valid.
- **`niodev.properties`**: `debug` is gone, with the 120 lines that it printed on the standard output of every
  rank; an old file that has it still works, and the key is ignored. Use `fmpjLogLevel=debug` (start-up) or
  `trace` (every message). `SO_SNDBUF` and `SO_RCVBUF` stay.
- **Logging.** `mpi` and `xxdev` log through `System.Logger` with the level of the runtime, and each rank writes
  its own file next to the logs of the commands. The log is `off` unless you ask for it.

## Devices

| Device | In 2.0.0 |
|---|---|
| `niodev`, `smdev` | supported; pure Java. The header of a `niodev` message is 4 bytes longer. |
| `mpidev`, `ibvdev` | supported; native library built with CMake. |
| `mxdev`, `mxmdev`, `psmdev`, `ugnidev` and the Cray ALPS launcher | legacy: kept and built on request, not maintained. |
| `iodev` | removed: use `niodev`. |

## Messages that you may meet

| Message | What it means |
|---|---|
| `iodev: device not found (.../lib/iodev.jar does not exist); the devices of this installation are ibvdev, ..., niodev, smdev` (status 2) | the device is not in the installation: `iodev` is removed, or the name is wrong. Use one of the names of [devices.md](devices.md). |
| `UnsatisfiedLinkError: no ibvx in java.library.path` (or `mpidev`...) | the native library of the device has not been built or is not in `$FMPJ_HOME/lib`: [native-build.md](native-build.md). |
| `what answered is a daemon of FastMPJ 1.0_7 ...` | a 1.0_7 daemon is on that port; it has stopped itself, so run the command again: [daemons](#daemons-and-security). |
| `the daemon did not prove that it knows the secret` | the secret file differs between the nodes: [launchers.md](launchers.md#the-secret). |
| `collectives.properties is not valid` | a mistake in your `collectives.properties`: [collectives-tuning.md](collectives-tuning.md#changing-them). |
| `Job aborted: rank N on host H exited with code C` | a rank failed; `fmpjrun` ends with `C`. |
