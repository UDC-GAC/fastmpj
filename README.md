# FastMPJ

[![Latest release](https://img.shields.io/github/v/release/UDC-GAC/fastmpj)](https://github.com/UDC-GAC/fastmpj/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)
[![Build](https://github.com/UDC-GAC/fastmpj/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/UDC-GAC/fastmpj/actions/workflows/build.yml?query=branch%3Amain)
[![Native](https://github.com/UDC-GAC/fastmpj/actions/workflows/native.yml/badge.svg?branch=main)](https://github.com/UDC-GAC/fastmpj/actions/workflows/native.yml?query=branch%3Amain)
[![Quality](https://github.com/UDC-GAC/fastmpj/actions/workflows/quality.yml/badge.svg?branch=main)](https://github.com/UDC-GAC/fastmpj/actions/workflows/quality.yml?query=branch%3Amain)
[![CodeQL](https://github.com/UDC-GAC/fastmpj/actions/workflows/codeql.yml/badge.svg?branch=main)](https://github.com/UDC-GAC/fastmpj/actions/workflows/codeql.yml?query=branch%3Amain)

FastMPJ is a Java implementation of the Message-Passing Interface (MPI) for High Performance Computing
(HPC) systems. Applications are written against the mpiJava 1.2 API (package `mpi`) and run on
shared-memory machines, Ethernet clusters and InfiniBand clusters, with a communication device for each
of them.

## Features

- **MPI-1.3 through the mpiJava 1.2 binding**: point-to-point and collective operations, communicators,
  groups, derived datatypes and virtual topologies. [docs/api-coverage.md](docs/api-coverage.md) lists
  exactly what is covered and what is not.
- **Pluggable communication devices**: sockets, shared memory, native MPI and InfiniBand verbs; several
  devices can be combined in one run.
- **Its own runtime**: `fmpjrun` places the processes, starts the daemons it needs and stops them
  afterwards. It boots remote daemons through ssh, SLURM, Grid Engine, PBS/TORQUE or WMI, or you can start
  them by hand.
- **Tunable collectives**: the algorithm of each collective can be chosen by message size and number of
  processes (`conf/collectives.properties`).
- **CPU binding** of the processes, through [jhwloc](https://github.com/UDC-GAC/jhwloc) (optional).
- Linux and Windows (`bin/*.bat`).

## Devices

| Device | Communication | Native code |
|---|---|---|
| `niodev` | TCP sockets (Java NIO) | no |
| `smdev` | shared memory, processes in one node | no |
| `mpidev` | a native MPI library (e.g. Open MPI), through JNI | yes |
| `ibvdev` | InfiniBand, through RDMA verbs (`ibvx` library) | yes |
| `mxdev`, `mxmdev`, `psmdev`, `ugnidev` | Myrinet Express, Mellanox MXM, PSM, Cray uGNI | yes, **legacy** |

The legacy devices and the Cray ALPS launcher are kept in the source tree and built on request, but they
are not maintained. See [docs/native-build.md](docs/native-build.md) for how to build the native
components and [docs/ibvx.md](docs/ibvx.md) for `ibvdev`.

## Requirements

- Java 11 or later (the binary distribution runs on 11, 17, 21 and 25).
- To build from source: Maven 3.6.3 or later. To build the native code: a C compiler and CMake 3.16 or later.
- Optional: jhwloc and hwloc 2.0 or later for CPU binding.

## Quick start

Download `fastmpj-2.0.0-bin.tar.gz` (or the `.zip`) from the
[Releases](https://github.com/UDC-GAC/fastmpj/releases) page, extract it and set `FMPJ_HOME`:

```
tar xzf fastmpj-2.0.0-bin.tar.gz
export FMPJ_HOME=$PWD/fastmpj-2.0.0
export PATH=$FMPJ_HOME/bin:$PATH
```

Run an example with two processes on this machine:

```
fmpjrun -np 2 -dev niodev -cp $FMPJ_HOME/lib/mpj-examples.jar -class es.udc.gac.fastmpj.examples.HelloWorld
```

Compile your own program against `$FMPJ_HOME/lib/mpj.jar` (or use `fmpjc`, which adds it to the class
path) and run it the same way:

```
fmpjc HelloWorld.java
fmpjrun -np 4 -dev smdev -cp . -class HelloWorld
```

`fmpjrun -h` lists every option. If a process fails, `fmpjrun` prints the reason and exits with 1.

## Running on a cluster

Give `fmpjrun` the nodes in a host file (`-hostfile`) and the device to use; without `-hostfile` the job
runs on this machine only:

```
fmpjrun -np 64 -npernode 8 -hostfile machines -dev niodev -cp app.jar -class my.App
```

The runtime boots one daemon on each node. By default (`fmpjBootstrap=auto` in `conf/runtime.properties`)
it uses the job scheduler it finds (Grid Engine, PBS/TORQUE, SLURM), then WMI on Windows, then ssh, and
falls back to daemons that you start with `fmpjd` on each node. Under a scheduler, run `fmpjrun` in the
job script. To keep the daemons between jobs, start them with `fmpjdboot` and use `fmpjexec`.
See [docs/launchers.md](docs/launchers.md) for the host file, each bootstrap method and the daemon secret.

The daemons run processes on behalf of whoever holds their shared secret (`~/.fastmpj/secret`); keep it
readable only by you and do not expose the daemon port to untrusted networks. See [docs/security.md](docs/security.md).

`mpidev` runs under the launcher of the MPI library instead:

```
mpirun -np 4 fmpjrun-ext -spawner mpi -dev mpidev -cp app.jar -class my.App
```

## Building from source

The build needs jhwloc 1.1.1 in your local Maven repository, even if you do not use CPU binding at run
time (see [docs/native-build.md](docs/native-build.md) for how to install it). Then:

```
mvn -B clean verify
```

This builds every module, runs the unit and integration tests (about 10 minutes) and leaves the binary
distribution in `fastmpj-dist/target/` (`fastmpj-<version>-bin.tar.gz` and `.zip`). `-DskipITs` skips the
integration tests. Always use `clean`.

The native libraries are built separately with CMake, and are never part of the distribution:

```
cmake -S native -B build-native -DCMAKE_INSTALL_PREFIX=$FMPJ_HOME
cmake --build build-native
cmake --install build-native
```

## Documentation

- [API reference (Javadoc)](https://udc-gac.github.io/fastmpj/) of the `mpi` package, and [Releases](https://github.com/UDC-GAC/fastmpj/releases) with the binary distributions
- [Communication devices](docs/devices.md)
- [Starting jobs on several nodes](docs/launchers.md)
- [Security model of the daemons](docs/security.md)
- [Tuning the collective operations](docs/collectives-tuning.md)
- [Migrating from FastMPJ 1.0_7](docs/migration-from-1.0_7.md)
- [API conformance and coverage](docs/api-coverage.md)
- [Building the native code](docs/native-build.md)
- [IBVX and the ibvdev device](docs/ibvx.md)
- [Changelog](CHANGELOG.md) and [third-party software](THIRD_PARTY.md)
- [Contributing](CONTRIBUTING.md), [code of conduct](CODE_OF_CONDUCT.md) and [security policy](SECURITY.md)

## Citing FastMPJ

If you use FastMPJ in your research, please cite the works listed in `CITATION.cff`.

## License

FastMPJ is free software, licensed under the GNU General Public License v3.0 or later
([LICENSE](LICENSE)). Copyright (C) 2010-2026 Universidade da Coruña (UDC).
