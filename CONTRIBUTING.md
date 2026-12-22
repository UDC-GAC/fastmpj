# Contributing to FastMPJ

Thank you for your interest in FastMPJ. Bug reports, fixes, new tests, documentation and new devices are all
welcome. Please read the [Code of Conduct](CODE_OF_CONDUCT.md) first.

To report a security problem, do not open an issue: see [SECURITY.md](SECURITY.md).

## Reporting a problem

Open an issue and say which FastMPJ version you use (`fmpjrun -v`), the Java version, the operating system, the
device and the network (`-dev`), how the daemons were started (the bootstrap method) and the exact command line.
If you can, set `fmpjLogLevel=debug` in `conf/runtime.properties` and attach the log of the run (see
[launchers.md](docs/launchers.md#settings-of-the-daemons)). A program that fails, as small as you can make it, is
the most useful thing.

## Building

You need JDK 11 or later, Maven 3.6.3 or later, and jhwloc 1.1.1 in your local Maven repository (see
[docs/native-build.md](docs/native-build.md)). Always use `clean`: stale `target` directories end up inside jars.

```
mvn -B clean verify                      # everything, with the integration tests (about 10 minutes)
mvn -B clean verify -DskipITs            # without the integration tests
mvn -B clean verify -Dit.test='DaemonIT' -Dsurefire.failIfNoSpecifiedTests=false -pl fastmpj-it -am   # one integration test
```

The compiler runs with `-Xlint:all`. `-Dfastmpj.failOnWarning=true` makes any warning fail the build (the JDK 11 job
of the CI does it). The integration tests of `fastmpj-it` extract the distribution that `fastmpj-dist` builds and run
the real commands, so they exercise what users get. `ibvdev` needs RDMA hardware (or soft-RoCE) and `mpidev` an MPI
library, so they only run if you enable them (`-Dfastmpj.it.devices=niodev,smdev,ibvdev,mpidev`, with
`-Dfastmpj.it.native.dir=<directory with the native libraries>`; for `ibvdev` it is the `lib` of an installation of
`cmake -S native -DFMPJ_DEVICES="ibv;mpi;mpi_spawner;jhwloc"`, and its `etc/ibvx.conf` has to be next to it). The build
says which library or file is missing for an enabled device.

## Code

- **Java 11.** The main code and the tests have to compile and run on Java 11: no records, no
  `Stream.toList()`, no `HexFormat`.
- **Formatting** is checked by Spotless (4 spaces, LF, ordered imports) and needs JDK 17 or later:
  `mvn -B spotless:apply` fixes it, and the CI fails if it is not applied.
- **Comments** are in English, and only where they help: the reason for a decision that is not obvious, an invariant,
  a workaround, a complicated piece of logic. Do not repeat what the code says. When you touch code that has a
  comment in another language, translate it in the same change.
- **Log messages** are written as log messages: English, what happened and with which data
  (`Event: key=value, ...`), at the level that matches (ERROR a failed operation, WARNING something recovered,
  INFO what happens in a run, DEBUG decisions and details for a bug report, TRACE the chatty rest), with the
  `Supplier` overload so that nothing is built while the level is off, and no secrets (the values of `-env` are
  logged by name only). The runtime gets its loggers from `FMPJLogging.getLogger`; `mpi` and `xxdev` use `System.getLogger`.
- **Shell scripts** of `bin/` are POSIX `sh` (they have to run with dash), except `fmpjrun-ext`, which is bash.
  Check them with `sh -n`, `dash -n` and ShellCheck, and keep the `.bat` files in step with them.
- **No per-file license headers**: the license and the copyright are in `LICENSE` and `REUSE.toml`.
- **Do not commit binaries** (`.jar`, `.so`, `.class`...): FastMPJ does not distribute any, and the CI checks it.

## Tests

Every fix and every feature comes with its test, and the test comes first: write it, see it fail for the right
reason, then make it pass.

- Tests use JUnit 5 (the version is `junit.version` in the root `pom.xml`).
- A test of something that is known to be broken is marked `@KnownFailure("<what>")` (or `knownFailure` in
  `@MpiProgram`): it is reported as skipped until it passes, and then the build fails to ask you to remove the mark.
- The MPI programs of the integration suite are in `fastmpj-it/src/main/java/es/udc/gac/fastmpj/it/mpi`, one package
  for each area of the standard, annotated with `@MpiProgram`; the harness runs each one with every enabled device
  and every algorithm of a collective that it asks for. They are written from the MPI-1.3 standard and the mpiJava 1.2
  specification, which fix the behaviour of the API, not from what the code does.
- A test that opens ports takes them below 32768 (`Ports` of the harness does it), where Linux starts to give the
  ports of outgoing connections.
- A rule that matters is worth a mutation check: break the code on purpose and see that a test fails. A mutant that
  survives is a hole in the tests, or an equivalent mutant (say which).
- `mvn -B clean verify -Pcoverage` measures coverage with JaCoCo.

## Documentation

The documentation is in `docs/` and in the README, in English. State only what you have checked: run the command,
compile the snippet. A change of behaviour that a user can see goes in the [CHANGELOG](CHANGELOG.md) (section
`[Unreleased]`) and in the page that describes it.

## Adding a device

A device implements `es.udc.gac.fastmpj.xxdev.Device` and is found at run time through a `DeviceProvider` that its
jar declares in `META-INF/services/es.udc.gac.fastmpj.xxdev.DeviceProvider`. The simplest model to copy is `niodev`.

1. Make a module `devices/<name>` (parent `fastmpj-devices`), and list it in `devices/pom.xml`.
2. Add its version to `dependencyManagement` in the root `pom.xml`, and the dependency and the jar (renamed to
   `<name>.jar`, which is what `-dev <name>` looks for) to `fastmpj-dist/pom.xml` and
   `fastmpj-dist/src/main/assembly/bin.xml`.
3. If it needs native code, put it in `native/<name>` and its component in `native/CMakeLists.txt`
   ([docs/native-build.md](docs/native-build.md)). Do not commit the compiled library.
4. Add it to the `Device` enum of `MpiProgram` in `fastmpj-it`, so that the whole suite can run on it. A device that
   cannot run in the CI is still tested by hand, and its documentation says so.
5. Document it in [docs/devices.md](docs/devices.md) and in the table of the README, with its requirements and limits.

## Changes

Keep each change to one purpose and each commit to one logical step; say why in the message, not only what. Before
you open a pull request:

- `mvn -B clean verify` passes (or say which tests you could not run, and why);
- there is a test for what changed, and the CHANGELOG and the documentation say it;
- Spotless is applied.

By contributing you agree that your contribution is licensed under the terms of the project, the
[GNU General Public License v3.0 or later](LICENSE).
