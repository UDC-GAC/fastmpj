# Building the native code

FastMPJ is mostly Java. Some devices and launchers need small native (JNI) libraries, and CPU binding
needs the native part of [jhwloc](https://github.com/UDC-GAC/jhwloc). The native sources are in the
`native` directory and are built with CMake. FastMPJ does not distribute any native binary: you build
the components you need on your system.

`niodev` and `smdev` are pure Java and need no native code.

## Requirements

* A C compiler and CMake 3.16 or later.
* A JDK 11 or later (the JNI headers). `JAVA_HOME` should point to it.
* jhwloc 1.1.1 installed in your local Maven repository (`~/.m2`), because the Java modules are compiled
  against it even though it is optional at run time. jhwloc is not published in Maven Central, so install
  it from its repository (it needs Maven, a C compiler and hwloc 2.0 or later with its development files).
  Its makefile always asks for `JAVA_HOME` and `HWLOC_HOME`, even when hwloc comes from your distribution:
  set `HWLOC_HOME` to the prefix of hwloc (`/usr` for the distribution packages):

  ```
  git clone --branch v1.1.1 https://github.com/UDC-GAC/jhwloc.git
  cd jhwloc
  HWLOC_HOME=/usr mvn install
  ```

  Keep the clone: it also gives you the sources for `libjhwloc.so` (`JHWLOC_DIR`, see below) and the jar
  that CPU binding needs at run time (`lib/jhwloc-1.1.1.jar`, which must be copied to `$FMPJ_HOME/lib` as
  `jhwloc.jar`).
* The Java modules built first, because the JNI headers are generated from the Java classes:

  ```
  mvn -B package
  ```

  The headers are written to `fastmpj-core/target/native/include` and
  `fastmpj-runtime/target/native/include`.

## Quick start

```
cmake -S native -B build-native -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME
cmake --build build-native
cmake --install build-native
```

The libraries are installed in `$FMPJ_HOME/lib`, which is the `java.library.path` of the FastMPJ
runtime. By default (`-DFMPJ_DEVICES=auto`) CMake builds the supported components whose dependencies
it finds, and prints what it skipped and what it built:

```
-- Skipping 'jhwloc': it cannot be downloaded (set JHWLOC_DIR to a clone of the repository)
-- FastMPJ native components: ibv;mpi;mpi_spawner
```

## Components

`-DFMPJ_DEVICES` takes a semicolon separated list of components, or `auto` (the default) or `all`.
With an explicit list a missing dependency is an error.

| Component | Library | Needs | Supported |
|---|---|---|---|
| `ibv` | `libibvdev.so`, `libibvx.so` | `libibverbs` and `librdmacm` (development files) | yes, built by `auto` |
| `mpi` | `libmpidev.so` | an MPI implementation with a C compiler wrapper (e.g. Open MPI) | yes, built by `auto` |
| `mpi_spawner` | `libmpi_spawner.so` | the same MPI | yes, built by `auto` |
| `jhwloc` | `libjhwloc.so` | hwloc 2.0 or later (development files) and the sources of jhwloc | yes, built by `auto` |
| `tm` | `libtm.so` | the TM library of TORQUE (`tm.h`, `libtorque`) or of OpenPBS (`tm.h`, `libpbs`), `TM_HOME` | legacy, on request |
| `mx` | `libmxdev.so` | Myrinet Express (`myriexpress.h`), `MX_HOME` | legacy, on request |
| `mxm` | `libmxmdev.so` | Mellanox MXM (`mxm/api/mxm_api.h`), `MXM_HOME` | legacy, on request |
| `psm` | `libpsmdev.so` | PSM (`psm.h`, `libpsm_infinipath`), `PSM_HOME` | legacy, on request |
| `ugni` | `libugnidev.so` | Cray uGNI (`libugni`), `UGNI_HOME` or the Cray compiler wrapper | legacy, on request |
| `alps_spawner` | `bin/alps-spawner` | the Cray PMI header (`pmi.h`) | legacy, on request |

The legacy components are not tested any more (see [THIRD_PARTY.md](../THIRD_PARTY.md) for their
dependencies). `mxmdev` is built against the MXM version that is installed: one library for that version.

## Options

| Variable | Meaning |
|---|---|
| `FMPJ_DEVICES` | Components to build (see above). |
| `FMPJ_JNI_HEADERS_DIRS` | Directories with the generated JNI headers. By default the ones of the Maven modules. |
| `JHWLOC_DIR` | A clone of the jhwloc repository. If it is not set the tag `JHWLOC_TAG` (`v1.1.1`) is downloaded from `JHWLOC_GIT_URL`, unless `-DFMPJ_FETCH_JHWLOC=OFF`. With `auto`, jhwloc is only downloaded if the repository can be reached. |
| `HWLOC_HOME` | Installation prefix of hwloc, if it is not in a standard location. |
| `TM_HOME`, `MX_HOME`, `MXM_HOME`, `PSM_HOME`, `UGNI_HOME` | Installation prefix of the vendor libraries (CMake variable or environment variable). |
| `CMAKE_INSTALL_PREFIX` | Where `cmake --install` puts `lib/`, `bin/` and `etc/`. Use `$FMPJ_HOME`. |

Examples:

```
# Only the InfiniBand device and the MPI one
cmake -S native -B build-native -DFMPJ_DEVICES="ibv;mpi" -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME

# CPU binding, with the clone of jhwloc that was used for 'mvn install'
cmake -S native -B build-native -DFMPJ_DEVICES=jhwloc -DJHWLOC_DIR=$HOME/jhwloc -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME

# The PBS launcher with TORQUE (it was run with TORQUE 6.1.3) or with OpenPBS (23.06.06): the TM functions are in libtorque in the first
# one and in libpbs in the second, and both are found. libtm.so needs that library when the JVM loads it (LD_LIBRARY_PATH or the rpath of the system)
cmake -S native -B build-native -DFMPJ_DEVICES=tm -DTM_HOME=/opt/torque -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME
cmake -S native -B build-native -DFMPJ_DEVICES=tm -DTM_HOME=/opt/pbs -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME
```

## Notes on each component

**jhwloc and CPU binding.** CPU binding (`-cpu-bind`, `-display-binding`) needs both
`lib/jhwloc.jar` and `lib/libjhwloc.so`. The jar is the artifact `es.udc.gac:jhwloc:1.1.1`, which is the
one that FastMPJ is built against; it must be named `jhwloc.jar` in `lib`. They are optional: without
them FastMPJ works, but a job that asks for a binding with `-cpu-bind core` does not start, and
`-display-binding` alone only prints a warning.
`libjhwloc.so` itself needs `libhwloc.so.15` (hwloc 2.0 or later), and the process that starts the ranks has
to find it: on one node that process is `fmpjrun`, so the environment of your shell is enough; on several
nodes it is the daemon (`fmpjd`) of each node, which has the environment of the bootstrap method that started
it (see [Environment of the daemons](launchers.md#environment-of-the-daemons)). If the daemon cannot load
jhwloc, the job fails with `-cpu-bind core was requested but the hwloc topology could not be obtained (are
jhwloc and libhwloc available on <node> ...`. A rank that cannot bind itself also fails, in `MPI.Init`. To check that the binding is done, add `-display-binding`: every rank prints
`Rank N bound to ...`.

The RUNPATH of `libjhwloc.so` is `$ORIGIN` followed, when the hwloc that it is built against is not in the system
directories (e.g. `HWLOC_HOME` or a module), by the directory of that `libhwloc.so`. So the daemons find it
without any variable if the directory has the same path on every node. Otherwise, a copy or a link of
`libhwloc.so.15` in `$FMPJ_HOME/lib` works with every bootstrap method. `LD_LIBRARY_PATH`, where a process has
it, takes precedence over the RUNPATH.

**IBVX.** `ibv` also builds and installs IBVX (`libibvx.so`, its test programs in `bin` and
`etc/ibvx.conf`). IBVX reads `$IBVX_HOME/etc/ibvx.conf`, and FastMPJ sets `IBVX_HOME` to `FMPJ_HOME` when
it is not defined, so installing in `$FMPJ_HOME` is enough. See `native/ibvx/README.md`.

**mpidev.** It has been tested with Open MPI 5. It is launched through an external launcher:

```
mpirun -np 4 $FMPJ_HOME/bin/fmpjrun-ext -spawner mpi -dev mpidev -class es.udc.gac.fastmpj.examples.HelloWorld
```

(`fmpjrun-ext` needs bash.) Make sure that `libmpidev.so` and `libmpi_spawner.so` are in `$FMPJ_HOME/lib`.

Open MPI over UCX installs a handler for `SIGSEGV` when the process calls `MPI_Init`, and the JVM uses that signal for its
own purposes (an implicit null check that finds a null, for instance, which it handles by itself). The handler then kills
the JVM at random, and with JDK 17 and 21 every time that a program loads classes after the code has been compiled
(measured with Open MPI 5.0.7: a program that makes 1100 communicators failed in 12 of 12 runs with each of them, and in 2 of 12
with JDK 25; none failed with the handler off). `fmpjrun-ext` therefore sets `UCX_ERROR_SIGNALS=` (empty) in the environment
of the rank unless the variable is already defined, and the JVM still reports a real crash (`hs_err_pid*.log`) and the job
still ends. If you start the JVM of a rank by other means, set it yourself:

```
mpirun -x UCX_ERROR_SIGNALS= -np 4 ...
```

**Buffers of the non-blocking operations (mpidev, mxdev, mxmdev, psmdev).** The transport of these devices
reads or writes the memory of a non-blocking operation after the call has returned, and the array of Java can be moved by
the garbage collector in the meantime, so the device copies the data of a send when it is posted and gives a receive a buffer
of its own (the data goes to the array when the request completes). Those buffers come from a pool that keeps the ones that
were released, so a large message does not cost an `mmap` and fresh pages every time. The pool is limited, and it is
configured with environment variables that the ranks read when they first use it (a size is a number with an optional `K`, `M` or `G`):

| Variable | Default | Meaning |
|---|---|---|
| `FMPJ_COPY_POOL` | on | `0` disables the pool: every buffer is allocated and freed |
| `FMPJ_COPY_POOL_MAX_BYTES` | `128M` | total size of the idle buffers; one that does not fit is freed |
| `FMPJ_COPY_POOL_MAX_BUFFER` | `64M` | the largest buffer that is kept; a larger one is always freed |

An invalid value is reported once on the standard error and the default is used. With `fmpjrun` pass them to the ranks
with `-env`, and with `mpirun` with `-x`. `ibvdev` and `ugnidev` have their own pools, because their buffers must be
registered with the network card.

## What can be tested without the hardware

| Component | Build | Run |
|---|---|---|
| `mpi`, `mpi_spawner` | any machine with an MPI | any machine |
| `jhwloc` | any machine with hwloc 2 | any machine |
| `ibv` | a machine with `libibverbs-dev` and `librdmacm-dev` | needs an RDMA device; without one `ibvdev` reports `Not found any RDMA device(s)` |
| legacy components | only with the vendor libraries | only with the vendor hardware |
| pool of buffers (`native/common`) | any machine | `ctest` runs `copy_pool_test` with four configurations of the environment |
