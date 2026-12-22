# FastMPJ integration tests

Tests that run the commands of the binary distribution (`fmpjrun`, `fmpjexec`, `fmpjd`, `fmpjdboot`, ...)
with real processes: the distribution is built, extracted and exercised as a user would.

```
mvn -B clean verify                      # everything, tests included (JDK 11 or later)
mvn -B clean verify -DskipITs            # without them
mvn -B verify -Dit.test='DaemonIT#jobsRunThroughTheDaemon' -pl fastmpj-it -am     # one test
mvn -B verify -Dfastmpj.it.java.home=/usr/lib/jvm/java-11-openjdk-amd64          # commands under test run with that JDK
```

The tests use JUnit 5 and are compiled for Java 11 (no records, `Stream.toList()`, `HexFormat`...), so the module
builds and runs with any JDK from 11 on. `JAVA_HOME` of the commands under test is independent of the one that
runs Maven (`-Dfastmpj.it.java.home`).

## Layout

| | |
|---|---|
| `src/main/java/.../apps` | MPJ applications that the tests run (`Probe` has a behavior per argument: sleep, fail, long lines...) |
| `src/test/java/.../harness` | Running commands with a timeout, a copy of the distribution per test class (with a secret of its own), finding and killing processes, free ports; `WireClient` (a client of the protocol written from its specification, independent of the runtime), `FakeServer`, `Signals` (SIGSTOP/SIGCONT), `Secrets` |
| `LocalRunIT` | `fmpjrun` on one machine |
| `DaemonIT` | daemons started by hand (`fmpjd`), `fmpjexec` and the `fmpjd*` commands |
| `SshBootstrapIT` | daemons started with ssh; skipped unless `ssh localhost` works without a password |
| `DaemonProtocolIT` | the protocol of the daemons byte by byte (handshake, versions, frames, limits, timeouts, heartbeats) with `WireClient`, and the commands against servers that are not daemons (`FakeServer`) |
| `DaemonAuthIT` | the shared secret: who creates it, who refuses it, a daemon that cannot prove that it knows it, `--secret-stdin` |
| `DaemonLossIT` | a job whose client or daemon is lost (killed, or stopped with SIGSTOP so that nothing tells the other end) |
| `DaemonJobsIT` | job ids, `fmpjdtrace`, `fmpjdkilljobs -job`, and jobs on two daemons (127.0.0.1 and 127.0.0.2, each bound to its address) |
| `MpiProgramsIT` | every MPI program of the suite (`src/main/java/.../it/mpi/<area>`), for each number of processes and device of its manifest |
| `MpiHarnessIT` | the rules of the harness and of `Check` with real jobs: a failed check, a wrong number of processes, a program that leaves quietly, `Abort` with a code |

## MPI programs

The programs that check MPI itself live in `src/main/java/es/udc/gac/fastmpj/it/mpi/<area>/`. They are ordinary MPJ
programs (one JVM per rank) that the tests start with `fmpjrun`:

```java
@MpiProgram(np = {2, 4})
public class SendrecvReplace
{
	public static void main(String[] args) throws Exception
	{
		MPI.Init(args);
		Check.equal(expected, actual, "what was checked");   // a failure ends the rank with exit code 1
		Check.done();                                        // barrier, then rank 0 prints "PASSED <class>"
		MPI.Finalize();
	}
}
```

- `@MpiProgram` is the manifest: `np` (one run per number; a program that needs exactly 4 says `{4}`), `timeoutSeconds`
  (60), `devices` (all of them) and `exitCode` (0; for a program that ends the job with `Abort`).
  The build fails if a class with a `main` under `it.mpi` has none.
- A run is good only if the job ends with the declared exit code **and**, for 0, `PASSED <class>` was printed exactly
  once: a program that leaves quietly (for example with the wrong number of processes) is a failure, and
  `Check.processes(...)` makes it say so.
- `-Dfastmpj.it.devices=niodev,smdev` (the default) selects the devices that run. A device that a program lists
  and that is not enabled (`ibvdev`, `mpidev`) is left out and the report says which; a mistyped name is an error.
  `ibvdev` and `mpidev` need `-Dfastmpj.it.native.dir=<lib>`: the `lib` of an installation of the native code (`libibvdev.so`,
  `libibvx.so`, `libibvx.so.1`, `libmpidev.so`, `libmpi_spawner.so`), with `etc/ibvx.conf` next to it for `ibvdev`. The test
  copies them, and the settings, into the copy of the distribution that it runs; one that is missing is an error that
  names it, and not a device that fails every run.
- `@MpiProgram(knownFailure = "<task>: <what is wrong>")` is `@KnownFailure` for a program: the run is reported as
  skipped with that reason while it fails, and the build fails when it passes, to remove the mark.

## Coverage

```
mvn -B clean verify -Pcoverage          # report in fastmpj-it/target/site/jacoco-aggregate (index.html, jacoco.xml, jacoco.csv)
```

The profile measures `fastmpj-core` (`mpi` and `xxdev`), the devices that have tests (`fastmpj-niodev`, `fastmpj-smdev-shared`, `fastmpj-smdev-unshared`, `fastmpj-ibvdev`, `fastmpj-mpidev`, not the legacy ones) and the runtime with what `MpiProgramsIT` runs:
the ranks are JVMs started by `fmpjrun`, so the JaCoCo agent is given to `fmpjrun` as a JVM argument and every rank
appends to `target/jacoco.exec`. There is no threshold. Without the profile nothing is measured and nothing changes.

## `@KnownFailure`

A test that checks the right behavior of something that is known to be broken is marked with
`@KnownFailure("<task that fixes it>: <what is wrong>")`. While the problem exists, the test is reported as
skipped with that reason; as soon as it passes, the build fails to ask for the annotation to be removed, so
fixed problems cannot go unnoticed. Only a failed assertion counts as the known problem: any other error is a
real error.

## Writing tests

- Every command is run with a timeout and everything it started is killed afterwards (`FastMpjHome.close()`).
- Pick ports with `Ports` (below 32768: see why in its documentation) and never use the default ones.
- Wait for conditions with `Wait.until` instead of sleeping, and do not assume that a process has ended just
  because it has printed its last line.
